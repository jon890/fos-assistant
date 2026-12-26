#!/usr/bin/env node
// 마이그레이션을 실제 MySQL 에서 검사한다. 로컬과 CI 가 이 스크립트를 함께 쓴다.
//
// 일회용 MySQL 컨테이너를 띄우고 backend 의 mysqlMigrationTest 를 돌린 뒤 컨테이너를 지운다.
// 그 태스크는 마이그레이션 검사와 함께 모든 저장소 쿼리를 한 번씩 실행하는 검사(RepositoryQueryMysqlTest)도 돌린다.
// Docker 가 있어야 한다.
//
// 서버의 기본 정렬 규칙을 utf8mb4_unicode_ci 로 준다. 운영 서버가 그렇게 떠 있다.
// 이 값이 MySQL 8.4 의 기본값(utf8mb4_0900_ai_ci)과 달라, 정렬 규칙을 적지 않은 새 표가 생기면 그 표만
// utf8mb4_unicode_ci 가 되고 MysqlMigrationTest 가 잡는다. 까닭과 규칙은 backend/docs/data-schema.md 의 「마이그레이션 작성 규칙」 에 있다.
//
// 사용법: node scripts/checks/migrations/check-mysql-migration.ts [gradle 인자 ...]
//   인자는 mysqlMigrationTest 뒤에 그대로 넘긴다(예: --tests '*PurgeCoverageMysqlTest').
// 종료 코드는 gradle 의 종료 코드다. 컨테이너가 2분 안에 준비되지 않으면 1 이다.
import { spawnSync } from "node:child_process";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  type GradleInvocation,
  gradleInvocation,
  JavaNotFoundError,
} from "../../lib/gradle-java.ts";

const ROOT = fileURLToPath(new URL("../../..", import.meta.url));
const IMAGE = "mysql:8.4";
const NAME = `mysql-migration-check-${process.pid}`;
// 일회용 컨테이너에만 쓰는 값이다. 컨테이너는 이 머신의 loopback 에만 열린다.
const ROOT_PASSWORD = "migration-check";
// 검사가 끝나면 지우는 DB 라 장애 뒤 복구에 쓰는 기록을 남기지 않는다. 데이터 디렉터리를 메모리에 두고,
// commit 마다 디스크에 동기화하지 않으며, binlog 를 끈다. 정렬 규칙과 SQL 동작은 바꾸지 않는다.
// performance_schema 는 켜 둔다. 잠금 대기를 확인하는 검사(AttachmentDeletionBarrierTest 등)가 data_lock_waits 를 읽는다.
const DISPOSABLE_CONTAINER = ["--tmpfs", "/var/lib/mysql:rw"];
const DISPOSABLE_SERVER = [
  "--skip-log-bin",
  "--innodb-flush-log-at-trx-commit=0",
  "--innodb-doublewrite=OFF",
  "--sync-binlog=0",
];

class Exit extends Error {
  readonly code: number;
  constructor(code: number) {
    super(`종료 코드 ${code}`);
    this.code = code;
  }
}

function cleanup(): void {
  spawnSync("docker", ["rm", "-f", NAME], { stdio: "ignore" });
}

/** 명령을 돌리고 실패하면 그 종료 코드로 끝낸다(셸의 set -e). */
function must(
  command: string,
  args: string[],
  stdout: "inherit" | "ignore" | "pipe" = "inherit",
): string {
  const result = spawnSync(command, args, {
    encoding: "utf8",
    stdio: ["inherit", stdout, "inherit"],
  });
  if (result.error) {
    console.error(`${command}: ${result.error.message}`);
    throw new Exit(127);
  }
  if (result.status !== 0) throw new Exit(result.status ?? 1);
  return result.stdout ?? "";
}

function sleep(seconds: number): void {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, seconds * 1000);
}

function main(args: string[]): number {
  // 저장소의 Java 가 없으면 컨테이너를 띄우기 전에 멈춘다.
  let call: GradleInvocation;
  try {
    call = gradleInvocation(ROOT, ["mysqlMigrationTest", ...args]);
  } catch (error) {
    if (!(error instanceof JavaNotFoundError)) throw error;
    console.error(error.message);
    return 1;
  }
  // 표식은 비정상 종료로 정리하지 못해 남은 컨테이너를 머지 뒤 정리(orch cleanup sweep)가 찾는 데 쓴다.
  must(
    "docker",
    [
      "run",
      "-d",
      "--name",
      NAME,
      "--label",
      "fos-assistant.temp=mysql-migration-check",
      "-e",
      `MYSQL_ROOT_PASSWORD=${ROOT_PASSWORD}`,
      "-p",
      "127.0.0.1::3306",
      "--health-cmd",
      `mysqladmin ping --protocol=tcp -h 127.0.0.1 -uroot -p${ROOT_PASSWORD} --silent`,
      "--health-interval",
      "2s",
      "--health-retries",
      "60",
      ...DISPOSABLE_CONTAINER,
      IMAGE,
      "--character-set-server=utf8mb4",
      "--collation-server=utf8mb4_unicode_ci",
      ...DISPOSABLE_SERVER,
    ],
    "ignore",
  );

  const hostPort = must("docker", ["port", NAME, "3306/tcp"], "pipe")
    .split("\n")[0]
    .replace(/.*:/, "");

  // 이미지는 초기화하는 동안 소켓으로만 받는 임시 서버를 띄웠다가 내린다. TCP 로 붙어야 준비된 것이다.
  // 그 판정은 컨테이너의 health check 가 하고 여기서는 상태만 읽는다.
  let ready = false;
  for (let attempt = 0; attempt < 60; attempt++) {
    const health = spawnSync(
      "docker",
      ["inspect", "--format", "{{.State.Health.Status}}", NAME],
      { encoding: "utf8", stdio: ["ignore", "pipe", "inherit"] },
    );
    if ((health.stdout ?? "").trim() === "healthy") {
      ready = true;
      break;
    }
    sleep(2);
  }
  if (!ready) {
    console.error("MySQL 이 2분 안에 준비되지 않았다.");
    const logs = spawnSync("docker", ["logs", NAME], { encoding: "utf8" });
    const lines = `${logs.stdout ?? ""}${logs.stderr ?? ""}`
      .replace(/\n$/, "")
      .split("\n");
    console.error(lines.slice(-20).join("\n"));
    return 1;
  }

  const gradle = spawnSync(call.command, call.args, {
    cwd: join(ROOT, "backend"),
    stdio: "inherit",
    env: {
      ...call.env,
      MIGRATION_MYSQL_URL: `jdbc:mysql://127.0.0.1:${hostPort}/`,
      MIGRATION_MYSQL_USERNAME: "root",
      MIGRATION_MYSQL_PASSWORD: ROOT_PASSWORD,
    },
  });
  return gradle.error ? 127 : (gradle.status ?? 1);
}

if (import.meta.main) {
  // 신호로 멈춰도 컨테이너를 지운다. 신호 번호는 셸처럼 128 을 더한 값으로 끝낸다.
  for (const [signal, number] of [
    ["SIGINT", 2],
    ["SIGTERM", 15],
    ["SIGHUP", 1],
  ] as const) {
    process.on(signal, () => {
      cleanup();
      process.exit(128 + number);
    });
  }
  try {
    process.exitCode = main(process.argv.slice(2));
  } catch (error) {
    if (!(error instanceof Exit)) throw error;
    process.exitCode = error.code;
  } finally {
    cleanup();
  }
}
