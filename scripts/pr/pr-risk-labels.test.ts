import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import test from "node:test";
import { inputPaths } from "./pr-risk-labels.ts";

const SCRIPT = new URL("./pr-risk-labels.ts", import.meta.url).pathname;

test("SQL과 Java 마이그레이션 및 COMMENT 리소스에는 마이그레이션 위험 라벨이 붙는다", () => {
  for (const path of [
    "backend/src/main/resources/db/migration/V1__fixture.sql",
    "backend/src/main/java/db/migration/V20261016075220__SchemaComments.java",
    "backend/src/main/resources/db/comments/V20261016075220.tsv",
    "backend/core/src/main/resources/db/migration/V1__fixture.sql",
    "backend/core/src/main/java/db/migration/V20261016075220__SchemaComments.java",
    "backend/core/src/main/resources/db/comments/V20261016075220.tsv",
  ]) {
    assert.deepEqual(labelsFor(path), ["위험:마이그레이션"]);
  }
  assert.deepEqual(labelsFor("backend/src/main/resources/db/other.tsv"), []);
});

// 바뀐 파일 경로를 표준 입력으로 주고 스크립트가 낸 라벨 목록을 돌려받는다.
function labelsFor(...paths: string[]): string[] {
  const out = execFileSync(process.execPath, [SCRIPT], {
    input: paths.join("\n") + "\n",
    encoding: "utf8",
  });
  return out.split("\n").filter(Boolean);
}

test("hermes plugin 파일은 보안 라벨이 보고, 계약 테스트를 바꿀 때 Hermes 연동 라벨이 붙는다", () => {
  assert.deepEqual(labelsFor("hermes/plugins/fos-ctx/__init__.py"), [
    "위험:보안",
  ]);
  assert.deepEqual(
    labelsFor("hermes/tests/test_hermes_runs_stream_contract.py"),
    ["위험:Hermes연동"],
  );
});

test("Hermes 계약에 닿는 hermes 파일은 Hermes 연동 라벨만 붙는다", () => {
  for (const path of [
    "hermes/docs/contract/INDEX.md",
    "hermes/docs/contract/runs-api.md",
    "hermes/profile-template/config.yaml.template",
    "hermes/tests/hermes_contract.py",
    "hermes/tests/test_tool_guard_contract.py",
    "scripts/checks/check-hermes-contract.ts",
    "backend/src/main/java/com/bifos/assistant/hermes/infra/X.java",
    "backend/src/test/java/com/bifos/assistant/testsupport/HermesWire.java",
    "backend/core/src/main/java/com/bifos/assistant/hermes/infra/X.java",
    "backend/core/src/testFixtures/java/com/bifos/assistant/testsupport/HermesWire.java",
  ]) {
    assert.deepEqual(labelsFor(path), ["위험:Hermes연동"], path);
  }
});

test("계약에 닿지 않는 hermes 문서와 플러그인(connector) 파일은 Hermes 연동 라벨이 붙지 않는다", () => {
  for (const path of [
    "hermes/README.md",
    "hermes/AGENTS.md",
    "hermes/docs/code-architecture.md",
    "hermes/tests/test_connector_call.py",
    "connectors/naver-blog/README.md",
    "connectors/Dockerfile",
    "hermes/skill-packages/x/SKILL.md",
    "connectors/gmail/src/server.ts",
    "connectors/career/plugin/src/github.ts",
  ]) {
    assert.deepEqual(labelsFor(path), [], path);
  }
});

test("가짜 Hermes의 진입 파일과 분리 모듈은 Hermes 연동 라벨이 붙는다", () => {
  assert.deepEqual(labelsFor("test/e2e/fake-hermes.ts"), ["위험:Hermes연동"]);
  assert.deepEqual(labelsFor("test/e2e/fake-hermes/event-routes.ts"), [
    "위험:Hermes연동",
  ]);
  assert.deepEqual(labelsFor("test/e2e/fake-hermes/state.ts"), [
    "위험:Hermes연동",
  ]);
  assert.deepEqual(labelsFor("test/e2e/fake-hermes-other.ts"), []);
});

test("기능 문서와 그 스펙, 설계, 계획서는 라벨이 붙지 않는다(기능 루프가 독립 verify 를 받는다)", () => {
  assert.deepEqual(labelsFor("tasks/plan1/phase-01.md"), []);
  assert.deepEqual(labelsFor("docs/features/platform/mcp/README.md"), []);
  assert.deepEqual(
    labelsFor(
      "docs/features/platform/mcp/spec.md",
      "docs/features/platform/mcp/design.md",
    ),
    [],
  );
  assert.deepEqual(
    labelsFor(
      "docs/features/platform/mcp/tasks/cancel-api/phase-01.md",
      "docs/features/platform/mcp/tasks/cancel-api/index.json",
    ),
    [],
  );
});

test("Hermes 절이 없는 backend 문서는 Hermes 연동 라벨이 붙지 않는다", () => {
  assert.deepEqual(labelsFor("backend/docs/code-architecture.md"), []);
});

test("hermes 와 무관한 파일은 Hermes 연동과 보안 라벨이 붙지 않는다", () => {
  const labels = labelsFor("web/src/app/page.tsx");
  assert.ok(!labels.includes("위험:Hermes연동"), `라벨: ${labels.join(",")}`);
  assert.ok(!labels.includes("위험:보안"), `라벨: ${labels.join(",")}`);
});

test("토스 커넥터와 backend 금융 경로에는 금융 위험 라벨이 붙는다", () => {
  const toss = labelsFor("connectors/tossinvest/assistant.json");
  assert.ok(toss.includes("위험:금융"), `라벨: ${toss.join(",")}`);
  const backend = labelsFor(
    "backend/src/main/java/com/bifos/assistant/connector/financial/domain/Order.java",
  );
  assert.deepEqual(backend, ["위험:금융"]);
  assert.deepEqual(
    labelsFor(
      "backend/core/src/main/java/com/bifos/assistant/connector/financial/domain/Order.java",
    ),
    ["위험:금융"],
  );
  for (const name of [
    "approval/application/ConnectorFinancialApproval.java",
    "approval/application/FinancialLimitChanges.java",
    "approval/application/dto/FinancialActionSummary.java",
  ]) {
    assert.deepEqual(
      labelsFor(`backend/src/main/java/com/bifos/assistant/connector/${name}`),
      ["위험:금융"],
    );
  }
});

test("금융이 아닌 커넥터에는 금융 위험 라벨이 붙지 않는다", () => {
  const labels = labelsFor("connectors/gmail/assistant.json");
  assert.ok(!labels.includes("위험:금융"), `라벨: ${labels.join(",")}`);
  assert.deepEqual(
    labelsFor(
      "backend/src/main/java/com/bifos/assistant/connector/application/X.java",
    ),
    [],
  );
});

test("경로를 인자로 넘기면 표준 입력 대신 인자로 판정한다", () => {
  const out = execFileSync(
    process.execPath,
    [SCRIPT, "web/src/app/page.tsx", "hermes/docs/contract/runs-api.md"],
    {
      input: "backend/Dockerfile\n",
      encoding: "utf8",
    },
  );
  assert.deepEqual(out.split("\n").filter(Boolean), ["위험:Hermes연동"]);
});

test("인자가 없으면 표준 입력의 경로로 판정한다", () => {
  assert.deepEqual(labelsFor("backend/Dockerfile", ""), ["위험:배포설정"]);
});

test("인자도 없고 표준 입력이 터미널이면 입력을 읽지 않고 사용법 신호(null)를 낸다", async () => {
  const unread = () => assert.fail("터미널 입력을 읽으면 멈춘다");
  assert.equal(await inputPaths([], true, unread), null);
  assert.deepEqual(await inputPaths(["a.ts"], true, unread), ["a.ts"]);
  assert.deepEqual(await inputPaths([], false, async () => "a.ts\nb.ts\n"), [
    "a.ts",
    "b.ts",
    "",
  ]);
});

// 파이프의 앞 명령이 늦게 쓰면 readFileSync(0) 는 EAGAIN 으로 죽었다. 비동기로 읽으면 쓸 때까지 기다린다.
test("표준 입력이 늦게 들어와도 EAGAIN 없이 끝까지 읽어 판정한다", async () => {
  const child = spawn(process.execPath, [SCRIPT], {
    stdio: ["pipe", "pipe", "pipe"],
  });
  let out = "";
  let err = "";
  child.stdout.on("data", (chunk) => {
    out += chunk;
  });
  child.stderr.on("data", (chunk) => {
    err += chunk;
  });
  const closed = new Promise<number | null>((resolve) =>
    child.on("close", resolve),
  );
  await new Promise((resolve) => setTimeout(resolve, 300));
  child.stdin.write("backend/src/main/resources/db/");
  await new Promise((resolve) => setTimeout(resolve, 100));
  child.stdin.end("migration/V1__fixture.sql\n");
  assert.equal(await closed, 0, err);
  assert.deepEqual(out.split("\n").filter(Boolean), ["위험:마이그레이션"]);
});
