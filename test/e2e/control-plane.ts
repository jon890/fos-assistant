/** 검사할 Control Plane 을 띄우고 내린다. 띄우는 데 쓰는 폴더와 key, 환경 변수를 갖는다. */
import { execFileSync, spawn, type ChildProcess } from "node:child_process";
import { createWriteStream } from "node:fs";
import { chmod, mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

import { ScenarioFailure } from "./harness.ts";
import { FAKE_DASHBOARD_TOKEN } from "./fake-hermes.ts";
import { E2E_STREAM_HEARTBEAT } from "./scenarios/stream-heartbeat.ts";
import { E2E_QUALITY_FEATURE_TIMEOUT } from "./scenarios/deploy-check.ts";
import { E2E_QUALITY_EVAL_TIMEOUT } from "./scenarios/eval-run.ts";
import { smokeBundleCommand } from "./smoke-bundle.ts";
import {
  findJavaHome,
  gradleInvocation,
} from "../../scripts/lib/gradle-java.ts";

const ROOT = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
export const JWT_SECRET = "smoke-secret-smoke-secret-smoke-secret";
export const PROFILE_KEY = "dad-key";
const HEALTH_TIMEOUT_MS = 90_000;

/**
 * 표본 가격표다.
 *
 * <p>models.dev 카탈로그에서 필요한 모델만 뽑은 것이라 단가가 실제 값이다. 백엔드 테스트도 같은
 * 파일을 읽는다.
 */
const PRICING_CATALOG = join(
  ROOT,
  "backend/core/src/testFixtures/resources/pricing/models-dev-sample.json",
);

/** `smokeBundle` 이 classpath 를 모으는 폴더다. `backend/build.gradle.kts` 의 `smokeBundle` 과 같은 자리다. */
const SMOKE_BUNDLE_DIR = join(ROOT, "backend", "app", "build", "smoke-bundle");

/**
 * 컴파일과 classpath 모으기를 기동 전에 한 번 끝낸다.
 *
 * <p>기동과 재기동은 이 묶음을 java 로 바로 띄워 Gradle 을 다시 거치지 않는다. 처음 띄울 때 컴파일이 `HEALTH_TIMEOUT_MS`
 * 안에 들어가면 느린 러너에서 기동 한도를 넘기므로(#993), 기동 한도는 JVM 기동만 재고 컴파일은 job 의 시간 한도에 맡긴다.
 */
async function buildSmokeBundle(logPath: string): Promise<void> {
  const log = createWriteStream(logPath, { flags: "a" });
  const gradle = gradleInvocation(ROOT, [
    "--no-daemon",
    "--quiet",
    "smokeBundle",
  ]);
  const build = spawn(gradle.command, gradle.args, {
    cwd: join(ROOT, "backend"),
    env: gradle.env,
    stdio: ["ignore", "pipe", "pipe"],
  });
  build.stdout?.pipe(log);
  build.stderr?.pipe(log);
  const code = await new Promise<number | null>((done, fail) => {
    build.once("error", fail);
    build.once("close", done);
  });
  if (code !== 0) {
    const text = await readFile(logPath, "utf-8").catch(() => "");
    throw new Error(
      `Control Plane 묶음을 만들지 못했다 (exit ${code})\n${text.split("\n").slice(-40).join("\n")}`,
    );
  }
}

async function waitForHealth(url: string, logPath: string): Promise<void> {
  const deadline = Date.now() + HEALTH_TIMEOUT_MS;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(url);
      if (response.ok) return;
    } catch {
      // 아직 듣지 않는다. 다시 두드린다
    }
    await new Promise((done) => setTimeout(done, 1_000));
  }
  const log = await readFile(logPath, "utf-8").catch(() => "");
  throw new Error(
    `Control Plane 이 뜨지 않았다\n${log.split("\n").slice(-40).join("\n")}`,
  );
}

/**
 * 결과물 폴더의 루트를 실행마다 만든다.
 *
 * <p>Control Plane 이 보는 경로와 에이전트가 보는 경로가 같은 기계의 같은 디렉터리다. 대역이 입력에 적힌 폴더에 곧바로 쓴다.
 */
async function makeArtifactRoot(work: string): Promise<string> {
  const artifactRoot = join(work, "artifacts");
  await mkdir(artifactRoot, { recursive: true });
  return artifactRoot;
}

/**
 * 첨부 루트를 실행마다 만든다.
 *
 * <p>운영에서는 붙여 둔 디렉터리다. Control Plane 은 Hermes 에 도구 설정을 보내기 전에 이 아래에 주인의 디렉터리를 만들고,
 * 루트가 없으면 설정 쓰기를 409 로 멈춘다(ADR-091).
 */
async function makeAttachmentRoot(work: string): Promise<string> {
  const attachmentRoot = join(work, "attachments");
  await mkdir(attachmentRoot, { recursive: true });
  return attachmentRoot;
}

/**
 * 스킬 버전 디렉터리의 루트를 실행마다 만든다.
 *
 * <p>Control Plane 이 쓰는 경로와 Hermes 가 보는 경로가 같은 기계의 같은 디렉터리다. 대역이 게시된 경로에서 `SKILL.md` 를 읽는다.
 */
export async function makeSkillRoot(work: string): Promise<string> {
  const skillRoot = join(work, "skills");
  await mkdir(skillRoot, { recursive: true });
  return skillRoot;
}

/** profile 이름을 파일 이름으로 쓰는 mode 600 key 디렉터리를 만든다. 운영과 같은 모양이다. */
async function writeProfileKeys(
  work: string,
  profiles: readonly string[],
): Promise<string> {
  const keyDir = join(work, "keys");
  await mkdir(keyDir, { recursive: true });
  for (const profileName of profiles) {
    const keyFile = join(keyDir, profileName);
    await writeFile(keyFile, PROFILE_KEY);
    await chmod(keyFile, 0o600);
  }
  return keyDir;
}

function startControlPlane(
  appPort: number,
  keyDir: string,
  dashboardBaseUrl: string,
  logPath: string,
  attachmentRoot: string,
  artifactRoot: string,
  skillRoot: string,
  databaseFile: string,
): ChildProcess {
  // 다시 띄울 때 앞 실행의 로그를 지우지 않고 이어 쓴다.
  const log = createWriteStream(logPath, { flags: "a" });
  // smokeRun 과 같은 classpath, 같은 작업 디렉터리로 띄운다. 설정은 모두 아래 환경 변수로 준다.
  const [command, args] = smokeBundleCommand(
    SMOKE_BUNDLE_DIR,
    findJavaHome(ROOT),
  );
  const app = spawn(command, args, {
    cwd: join(ROOT, "backend"),
    env: {
      ...process.env,
      // 파일이라 프로세스를 다시 띄워도 같은 데이터를 읽는다. WRITE_DELAY=0 은 커밋을 바로 디스크에 내려
      // 강제 종료 직전의 커밋도 남게 한다. 운영 데이터베이스의 커밋과 같은 약속이다.
      DB_URL: `jdbc:h2:file:${databaseFile};MODE=MySQL;WRITE_DELAY=0`,
      DB_USERNAME: "sa",
      DB_PASSWORD: "",
      EVAL_DB_URL: `jdbc:h2:file:${databaseFile}-eval;MODE=MySQL;WRITE_DELAY=0`,
      EVAL_DB_USERNAME: "sa",
      EVAL_DB_PASSWORD: "",
      SERVER_PORT: String(appPort),
      ASSISTANT_JWT_SECRET: JWT_SECRET,
      // 관찰 본문 저장은 공개 검사 전용 KEK만 쓴다.
      ASSISTANT_DATA_ENCRYPTION_KEK_FILE: join(
        ROOT,
        "backend/core/src/testFixtures/resources/data-encryption/test-kek.keys",
      ),
      ASSISTANT_DATA_ENCRYPTION_ACTIVE_KEK_ID: "test-kek-1",
      // 검사는 같은 사용자로 짧은 시간에 플러그인을 여러 번 부른다. 기본값 10회에 걸리지 않게 올린다.
      ASSISTANT_CONNECTOR_CALLS_PER_MINUTE: "1000",
      // 실제 대시보드처럼 방식을 아는 카탈로그면 로컬 플러그인은 값 받기 주소로 붙는다. 그 주소를 이 중계 주소에서 만든다.
      // 비면 바인딩 설치가 값 받기 주소를 만들지 못해 실패한다. 대역은 이 주소를 부르지 않는다.
      ASSISTANT_BROWSER_GATEWAY_BASE_URL: `http://127.0.0.1:${appPort}/internal/browser-gateway`,
      // 답이 없는 승인 요청이 만료되는 것을 기본값 24시간을 기다리지 않고 본다. 승인과 거절을 보는 단계는
      // 요청을 만든 직후에 답하므로 이 시간 안에 끝난다. 만료 정리도 1분이 아니라 1초마다 돌린다.
      ASSISTANT_CONNECTOR_POLICY_APPROVAL_TTL: "15s",
      ASSISTANT_CONNECTOR_POLICY_EXPIRE_CRON: "* * * * * *",
      // 재시작이 필요 없는 붙이기를 Control Plane 이 스스로 확인하는 것을 기본값 150초를 기다리지 않고 본다.
      ASSISTANT_CONNECTOR_BINDING_APPLY_DELAY: "10s",
      ASSISTANT_CONNECTOR_BINDING_APPLY_CRON: "* * * * * *",
      // 정의 어긋남 점검이 시나리오 도중 돌면 바인딩 상태가 실행 시각에 따라 달라진다. 끈다.
      ASSISTANT_CONNECTOR_BINDING_DRIFT_CRON: "-",
      // 예약 작업이 정한 시각에 발화하는 것을 기본값 30초를 기다리지 않고 본다.
      ASSISTANT_TASK_DISPATCH_CRON: "* * * * * *",
      // 배포 뒤 확인의 기능 마감. 예약 작업 발화 확인이 시간 초과로 끝나게 줄인다
      ASSISTANT_QUALITY_FEATURE_TIMEOUT: E2E_QUALITY_FEATURE_TIMEOUT,
      // 묶음 평가가 읽는 묶음 폴더와 문항 상한. 운영 묶음 대신 검사용 묶음을 돌린다
      ASSISTANT_QUALITY_BUNDLE_LOCATION: `file:${join(ROOT, "test/e2e/fixtures/quality-bundles")}/`,
      ASSISTANT_QUALITY_EVAL_TIMEOUT_OVERRIDE: E2E_QUALITY_EVAL_TIMEOUT,
      HERMES_PROFILE_KEY_DIR: keyDir,
      // 기본값이 없어 주지 않으면 기동하지 못한다. 실행마다 만든 임시 디렉터리 아래에 둔다.
      ASSISTANT_ATTACHMENT_ROOT: attachmentRoot,
      // 에이전트 쪽에서 보는 경로다. 검사는 그 경로를 열지 않고 입력에 적힌 글자만 본다.
      ASSISTANT_ATTACHMENT_AGENT_ROOT: "/agent-side/attachments",
      // 결과물 폴더는 두 루트에 같은 경로를 준다. 대역이 같은 기계에서 입력에 적힌 폴더에 파일을 쓴다.
      ASSISTANT_ARTIFACT_ROOT: artifactRoot,
      ASSISTANT_ARTIFACT_AGENT_ROOT: artifactRoot,
      // 스킬 디렉터리도 두 루트에 같은 경로를 준다. 대역이 게시된 경로의 SKILL.md 를 같은 기계에서 읽는다.
      ASSISTANT_SKILL_ROOT: skillRoot,
      ASSISTANT_SKILL_AGENT_ROOT: skillRoot,
      // 첫 로그인의 기본 도구는 backend 시험이 확인한다. 화면 시험의 도구 초기 상태를 바꾸지 않게 비운다.
      ASSISTANT_PEOPLE_DEFAULTTOOLSETS: "",
      // 새 대화는 기본 비서로만 열린다. 기본 비서를 정하고 다른 에이전트와의 지난 대화를 만드는 테스트 전용 API 를 켠다.
      ASSISTANT_TESTSUPPORT_ENABLED: "true",
      HERMES_DASHBOARD_BASE_URL: dashboardBaseUrl,
      HERMES_DASHBOARD_TOKEN: FAKE_DASHBOARD_TOKEN,
      // 띄운 대역이 실행마다 빈 포트를 받아 쓰므로 고정값으로 적을 수 없다. 실제 주소를 넘긴다.
      HERMES_SHARED_LISTENER_BASE_URL: dashboardBaseUrl,
      ASSISTANT_PRICING_CATALOG: PRICING_CATALOG,
      // 표본 가격표를 바깥에서 받은 가격표로 덮지 않게 가격표 받기를 끈다.
      ASSISTANT_PRICING_SYNC_CRON: "-",
      // 조용한 실행에서 주석 줄이 오는지 기본값 20초를 기다리지 않고 본다. 다른 시나리오의 스트림에도 섞여 흐른다.
      ASSISTANT_CHAT_STREAM_HEARTBEAT: E2E_STREAM_HEARTBEAT,
      // 답 중 글 판단(assistant.chat.mid-turn.enabled)은 끈 채 뜬다. 판단을 보는 검사만 테스트 지원 경로로 자기 사용자를 켠다.
      // 시나리오가 결과 자동 답을 기대한다. 맡긴 일 기다리기는 backend 통합 테스트가 본다
      ASSISTANT_DELEGATION_DELEGATE_WAIT_MAX: "0s",
      SPRING_FLYWAY_ENABLED: "true",
      // 스키마는 Flyway 가 만든다. H2 는 글자 칸의 타입 이름을 MySQL 과 다르게 답해 JSON 매핑 칸의 대조가 실패한다.
      // 엔티티와 스키마의 대조는 backend 의 MysqlMigrationTest 가 본다.
      SPRING_JPA_HIBERNATE_DDL_AUTO: "none",
      SPRING_DATASOURCE_DRIVER_CLASS_NAME: "org.h2.Driver",
    },
    // 프로세스 그룹으로 묶어 끝낼 때 JVM 이 띄운 자식까지 함께 내려가게 한다.
    detached: true,
    stdio: ["ignore", "pipe", "pipe"],
  });
  app.stdout?.pipe(log);
  app.stderr?.pipe(log);
  return app;
}

const STOP_TIMEOUT_MS = 30_000;

/** `root` 와 그 자손의 pid 를 모은다. 자손이 별도 프로세스 그룹으로 떨어질 수 있어 그룹만으로는 다 못 잡는다. */
function processTree(root: number): number[] {
  const table = execFileSync("ps", ["-axo", "pid=,ppid="], {
    encoding: "utf-8",
  });
  const children = new Map<number, number[]>();
  for (const line of table.split("\n")) {
    const [pid, ppid] = line.trim().split(/\s+/).map(Number);
    if (
      pid === undefined ||
      ppid === undefined ||
      Number.isNaN(pid) ||
      Number.isNaN(ppid)
    )
      continue;
    children.set(ppid, [...(children.get(ppid) ?? []), pid]);
  }
  const found: number[] = [];
  const pending = [root];
  while (pending.length > 0) {
    const next = pending.pop()!;
    found.push(next);
    pending.push(...(children.get(next) ?? []));
  }
  return found;
}

function alive(pid: number): boolean {
  try {
    process.kill(pid, 0);
    return true;
  } catch {
    return false;
  }
}

/** 프로세스 그룹과 그 자손 모두에 SIGKILL 을 보내고 전부 끝날 때까지 기다린다. */
async function killControlPlane(app: ChildProcess): Promise<void> {
  if (app.pid === undefined) return;
  const victims = processTree(app.pid);
  try {
    process.kill(-app.pid, "SIGKILL");
  } catch {
    // 이미 내려갔다
  }
  for (const pid of victims) {
    try {
      process.kill(pid, "SIGKILL");
    } catch {
      // 이미 내려갔다
    }
  }
  const deadline = Date.now() + STOP_TIMEOUT_MS;
  while (victims.some(alive)) {
    if (Date.now() > deadline)
      throw new ScenarioFailure("Control Plane 이 30초 안에 내려가지 않았다");
    await new Promise((done) => setTimeout(done, 100));
  }
}

/**
 * 검사할 Control Plane 하나를 준비한다. 다시 띄워도 같은 폴더와 데이터를 쓴다.
 *
 * @param work 이 실행의 임시 폴더. key 와 결과물, 첨부, 데이터베이스 파일을 이 아래에 둔다
 */
export async function prepareControlPlane({
  work,
  logPath,
  appPort,
  hermesBaseUrl,
  skillRoot,
  profiles,
}: {
  work: string;
  logPath: string;
  appPort: number;
  hermesBaseUrl: string;
  skillRoot: string;
  profiles: readonly string[];
}): Promise<ControlPlane> {
  const keyDir = await writeProfileKeys(work, profiles);
  const artifactRoot = await makeArtifactRoot(work);
  const attachmentRoot = await makeAttachmentRoot(work);
  const baseUrl = `http://127.0.0.1:${appPort}`;
  let app: ChildProcess | undefined;

  const launch = async (): Promise<void> => {
    app = startControlPlane(
      appPort,
      keyDir,
      hermesBaseUrl,
      logPath,
      attachmentRoot,
      artifactRoot,
      skillRoot,
      join(work, "smoke"),
    );
    await waitForHealth(`${baseUrl}/actuator/health`, logPath);
  };
  const stop = async (): Promise<void> => {
    if (app !== undefined) await killControlPlane(app);
  };

  return {
    baseUrl,
    start: async () => {
      await buildSmokeBundle(logPath);
      await launch();
    },
    restart: async () => {
      await stop();
      await launch();
    },
    stop,
  };
}

export type ControlPlane = {
  readonly baseUrl: string;
  /** 컴파일을 끝내고 처음 띄운다. 요청을 받을 수 있을 때까지 기다린다. */
  start(): Promise<void>;
  /** 강제로 내리고 같은 데이터로 다시 띄운다. */
  restart(): Promise<void>;
  /** 내린다. 띄운 적이 없으면 아무것도 하지 않는다. */
  stop(): Promise<void>;
};
