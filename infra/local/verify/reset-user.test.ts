import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import test from "node:test";

import "../shared/test-slot.ts";
import type { call } from "../shared/api.ts";
import { slotValues } from "../shared/config.ts";
import {
  type Inspected,
  NOT_REFILLED,
  parseResetArgs,
  pickPerson,
  resetSql,
  resetUser,
  sameUserSql,
  targetProblem,
} from "./reset-user.ts";

const slot = slotValues("a", 1);
const LOCAL = "unix:///var/run/docker.sock";
const container = (
  env: string[] = [],
  project = slot.project,
  profiles = ["SPRING_PROFILES_ACTIVE=local"],
): Inspected => ({
  State: { Running: true },
  Config: {
    Labels: { "com.docker.compose.project": project },
    Env: [...profiles, ...env],
  },
  Mounts: [
    {
      Type: "volume",
      Name: slot.mysqlVolume,
      Destination: "/var/lib/mysql",
    },
  ],
  NetworkSettings: {
    Ports: {
      "8080/tcp": [{ HostIp: "127.0.0.1", HostPort: String(slot.backendPort) }],
    },
  },
});

test("이 컴퓨터에 뜬 그 슬롯의 DB 면 받아들인다", () => {
  assert.equal(targetProblem(slot, LOCAL, container(), container()), undefined);
});

test("local 프로필이 아니면 거절한다: 운영, 프로필 없음, 옛 이름, 여러 프로필", () => {
  for (const profiles of [
    ["SPRING_PROFILES_ACTIVE=prod"],
    [],
    ["SPRING_PROFILES_ACTIVE="],
    ["SPRING_PROFILES_ACTIVE=real"],
    ["SPRING_PROFILES_ACTIVE=local,prod"],
  ])
    assert.match(
      targetProblem(
        slot,
        LOCAL,
        container(),
        container([], slot.project, profiles),
      ) ?? "",
      /로컬 스택의 설정\(local profile\)으로 뜨지 않았다/,
      profiles.join() || "프로필 없음",
    );
});

test("compose 가 켜는 프로필은 local 이고 그 설정 파일이 같은 DB 주소를 갖는다", () => {
  const read = (file: string) =>
    readFileSync(new URL(`../../../${file}`, import.meta.url), "utf-8");
  assert.match(
    read("infra/local/compose.yml"),
    /^ +SPRING_PROFILES_ACTIVE: local$/m,
  );
  assert.match(
    read("backend/core/src/main/resources/application-local.yml"),
    /^ +url: jdbc:mysql:\/\/fos-local-mysql:3306\/assistant$/m,
  );
});

test("다른 데이터베이스를 가리키면 값을 보이지 않고 거절한다", () => {
  const url = "jdbc:mysql://db.example.invalid:3306/assistant";
  for (const key of ["SPRING_DATASOURCE_URL", "DB_URL"]) {
    const problem = targetProblem(
      slot,
      LOCAL,
      container(),
      container([`${key}=${url}`]),
    );
    assert.match(problem ?? "", new RegExp(`${key}.*DB 가 아닌 곳`));
    assert.doesNotMatch(problem ?? "", /example/);
  }
  assert.match(
    targetProblem(
      slot,
      LOCAL,
      container(),
      container(["SPRING_APPLICATION_JSON={}"]),
    ) ?? "",
    /확인할 수 없다/,
  );
});

test("원격 Docker, 다른 슬롯, 다른 볼륨, 다른 포트, 내려간 슬롯은 거절한다", () => {
  const ok = container();
  assert.match(
    targetProblem(slot, "ssh://host.example.invalid", ok, ok) ?? "",
    /이 컴퓨터의 Docker/,
  );
  assert.match(
    targetProblem(slot, LOCAL, container([], "fos-local-b"), ok) ?? "",
    /MySQL 컨테이너가 슬롯 a 의 것이 아니다/,
  );
  assert.match(
    targetProblem(slot, LOCAL, { ...ok, Mounts: [] }, ok) ?? "",
    /볼륨/,
  );
  assert.match(
    targetProblem(slot, LOCAL, ok, {
      ...ok,
      NetworkSettings: { Ports: {} },
    }) ?? "",
    /포트/,
  );
  assert.match(targetProblem(slot, LOCAL, ok, undefined) ?? "", /떠 있지 않다/);
});

test("대화 정리를 끈 슬롯은 지우기 전에 거절한다", () => {
  assert.match(
    targetProblem(
      slot,
      LOCAL,
      container(),
      container(["ASSISTANT_CHAT_PURGECRON=-"]),
    ) ?? "",
    /대화 정리를 끈/,
  );
});

test("SQL 은 한 트랜잭션이고 문장마다 그 사용자만 고른다", () => {
  const sql = resetSql(42);
  assert.match(sql, /^START TRANSACTION;[\s\S]*COMMIT;$/);
  const writes = sql.split("\n").filter((it) => /^(DELETE|UPDATE)/.test(it));
  for (const line of writes)
    assert.match(line, /WHERE (user_id|owner_user_id|id) = 42\b/, line);
  assert.throws(() => resetSql(Number.NaN), /사용자 번호/);
  assert.throws(() => resetSql(1.5), /사용자 번호/);
  assert.doesNotMatch(sameUserSql(1, "a'b@example.invalid"), /a'b/);
});

test("SQL 이 고치는 표와 칸이 마이그레이션에 있다", () => {
  const dir = new URL(
    "../../../backend/core/src/main/resources/db/migration/",
    import.meta.url,
  );
  const schema = readdirSync(dir)
    .sort()
    .map((name) => readFileSync(new URL(name, dir), "utf-8"))
    .join("\n");
  for (const [, table, column] of resetSql(1).matchAll(
    /^(?:DELETE FROM|UPDATE) (\w+).*? WHERE (\w+)/gm,
  )) {
    const body = schema.match(
      new RegExp(`CREATE TABLE \`?${table}\`? \\(([\\s\\S]*?)\\n\\)`),
    )?.[1];
    assert.ok(body, `${table} 표가 없다`);
    assert.match(body, new RegExp(`^\\s+\`?${column}\`? `, "m"), table);
    assert.doesNotMatch(
      schema,
      new RegExp(`DROP TABLE (IF EXISTS )?\`?${table}\`?\\s*;`, "i"),
    );
  }
});

const people = [
  {
    name: "관리자",
    email: "Admin@example.invalid",
    evaluation: false,
    token: "admin",
  },
  {
    name: "평가 사용자",
    email: "eval@example.invalid",
    evaluation: true,
    token: "eval",
  },
];

/** 부른 순서를 남기는 슬롯이다. `running` 은 도는 실행 수, `purge` 는 물을 때마다 남은 대화 수다. */
function fakeSlot({
  same = 1,
  running = 0,
  purge = [0],
  missing = [] as string[],
} = {}) {
  const calls: string[] = [];
  let clock = 0;
  const request = (async (token: string, method: string, route: string) => {
    calls.push(`${token} ${method} ${route}`);
    if (route === "/me") return Response.json({ id: 7 });
    if (route === "/connectors")
      return Response.json([
        { id: "a", myStatus: "READY", bindings: [] },
        { id: "b", myStatus: "DISCONNECTED", bindings: [] },
      ]);
    return Response.json({ missing });
  }) as unknown as typeof call;
  const query = (sql: string) => {
    if (sql.includes("FROM app_user WHERE")) return `${same}\n`;
    if (sql.includes("'RUNNING'")) return `${running}\n`;
    if (sql.startsWith("START")) {
      calls.push("reset");
      return "대화\t1\n기억\t0\n";
    }
    calls.push("purge?");
    return `${purge.length > 1 ? purge.shift() : purge[0]}\n`;
  };
  const lines: string[] = [];
  const run = (...args: string[]) =>
    resetUser(parseResetArgs(args), query, (line) => lines.push(line), {
      request,
      people: async () => people,
      wait: async (ms) => (clock += ms),
      now: () => clock,
      admin: () => "admin",
    });
  return { run, calls, lines };
}

test("연결을 해제하고 DB 를 비운 뒤 대화 정리를 기다리고 평가 사용자를 다시 채운다", async () => {
  const it = fakeSlot({ purge: [2, 1, 0] });
  await it.run("evaluation");
  assert.deepEqual(it.calls, [
    "eval GET /me",
    "eval GET /connectors",
    "eval DELETE /connections/a",
    "reset",
    "purge?",
    "purge?",
    "purge?",
    "admin POST /admin/quality/evaluation-user",
  ]);
  assert.ok(it.lines.includes("DB 에서 지웠다: 대화 1"));
});

test("평가 사용자를 다시 채우지 못했으면 실패로 끝나고, 기다리면 되는 것은 알린다", async () => {
  await assert.rejects(
    fakeSlot({ missing: ["WRITE_TOOL_UNBOUND"] }).run("evaluation"),
    /다시 채우지 못했다\(WRITE_TOOL_UNBOUND\)/,
  );
  const applying = fakeSlot({ missing: ["WRITE_TOOL_APPLYING"] });
  await applying.run("evaluation");
  assert.match(
    applying.lines.join("\n"),
    /WRITE_TOOL_APPLYING.*wait-connections/,
  );
});

test("연결을 남기면 그 연결이 만든 정기 작업도 남긴다", () => {
  assert.match(
    resetSql(1, true),
    /DELETE FROM task WHERE owner_user_id = 1 AND connector_task_key IS NULL;/,
  );
  assert.match(resetSql(1), /DELETE FROM task WHERE owner_user_id = 1;/);
});

test("--keep-connections 면 연결을 그대로 두고, 관리자는 평가 사용자를 채우지 않는다", async () => {
  const it = fakeSlot();
  await it.run("admin", "--keep-connections");
  assert.deepEqual(it.calls, ["admin GET /me", "reset", "purge?"]);
});

test("DB 에 그 사용자가 없거나 실행이 돌고 있으면 아무것도 지우지 않는다", async () => {
  for (const [state, message] of [
    [{ same: 0 }, /다른 DB/],
    [{ running: 1 }, /아직 돌고 있다/],
  ] as const) {
    const it = fakeSlot(state);
    await assert.rejects(it.run("admin"), message);
    assert.deepEqual(it.calls, ["admin GET /me"]);
  }
});

test("대화 정리가 끝나지 않으면 성공으로 끝내지 않는다", async () => {
  await assert.rejects(
    fakeSlot({ purge: [1] }).run("admin"),
    /이어서 기다린다/,
  );
});

test("사용자는 하나만 받고, 주소는 대소문자를 가리지 않는다", () => {
  assert.equal(pickPerson(people, "admin@EXAMPLE.invalid").name, "관리자");
  assert.throws(() => pickPerson(people, "none@example.invalid"), /없다/);
  assert.throws(() => parseResetArgs([]), /사용법/);
  assert.throws(() => parseResetArgs(["admin", "evaluation"]), /사용법/);
});

test("실패로 보는 값은 서버의 EvaluationUserStatus.Missing 에 있다", () => {
  const source = readFileSync(
    new URL(
      "../../../backend/quality/src/main/java/com/bifos/assistant/quality/application/dto/EvaluationUserStatus.java",
      import.meta.url,
    ),
    "utf-8",
  );
  for (const name of NOT_REFILLED)
    assert.match(source, new RegExp(`^\\s+${name},?$`, "m"));
});
