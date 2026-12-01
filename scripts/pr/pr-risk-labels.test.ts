import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import test from "node:test";
import { inputPaths } from "./pr-risk-labels.ts";

const SCRIPT = new URL("./pr-risk-labels.ts", import.meta.url).pathname;

test("SQL과 Java 마이그레이션 및 COMMENT 리소스에는 마이그레이션 위험 라벨이 붙는다", () => {
  for (const path of [
    "backend/src/main/resources/db/migration/V1__fixture.sql",
    "backend/src/main/java/db/migration/V20261016075220__SchemaComments.java",
    "backend/src/main/resources/db/comments/V20261016075220.tsv",
  ]) {
    assert.deepEqual(labelsFor(path), ["위험:마이그레이션"]);
  }
  assert.deepEqual(labelsFor("backend/src/main/resources/db/other.tsv"), []);
});

// 바뀐 파일 경로를 표준 입력으로 주고 스크립트가 낸 라벨 목록을 돌려받는다.
function labelsFor(...paths: string[]): string[] {
  const out = execFileSync(process.execPath, [SCRIPT], { input: paths.join("\n") + "\n", encoding: "utf8" });
  return out.split("\n").filter(Boolean);
}

test("hermes plugin 파일을 바꾸면 Hermes 연동과 보안 라벨이 붙는다", () => {
  const labels = labelsFor("hermes/plugins/fos-ctx/__init__.py");
  assert.ok(labels.includes("위험:Hermes연동"), `라벨: ${labels.join(",")}`);
  assert.ok(labels.includes("위험:보안"), `라벨: ${labels.join(",")}`);
});

test("hermes 의 plugin 밖 파일은 Hermes 연동 라벨만 붙는다", () => {
  assert.deepEqual(labelsFor("hermes/README.md"), ["위험:Hermes연동"]);
});

test("가짜 Hermes의 진입 파일과 분리 모듈은 Hermes 연동 라벨이 붙는다", () => {
  assert.deepEqual(labelsFor("test/e2e/fake-hermes.ts"), ["위험:Hermes연동"]);
  assert.deepEqual(labelsFor("test/e2e/fake-hermes/event-routes.ts"), ["위험:Hermes연동"]);
  assert.deepEqual(labelsFor("test/e2e/fake-hermes/state.ts"), ["위험:Hermes연동"]);
  assert.deepEqual(labelsFor("test/e2e/fake-hermes-other.ts"), []);
});

test("Hermes 문서에서 옮겨 온 절을 가진 기능 문서는 Hermes 연동 라벨이 붙는다", () => {
  assert.deepEqual(labelsFor("docs/features/mcp.md"), ["위험:Hermes연동"]);
});

test("기능 폴더 아래 계획서는 최상위 tasks/ 처럼 라벨이 붙지 않는다", () => {
  assert.deepEqual(labelsFor("tasks/plan1/phase-01.md"), []);
  assert.deepEqual(labelsFor("docs/features/mcp/tasks/cancel-api/phase-01.md", "docs/features/mcp/tasks/cancel-api/index.json"), []);
  assert.deepEqual(labelsFor("docs/features/mcp/spec.md"), ["위험:Hermes연동"]);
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
  const backend = labelsFor("backend/src/main/java/com/bifos/assistant/connector/financial/domain/Order.java");
  assert.deepEqual(backend, ["위험:금융"]);
  for (const name of [
    "approval/application/ConnectorFinancialApproval.java",
    "approval/application/FinancialLimitChanges.java",
    "approval/application/dto/FinancialActionSummary.java",
  ]) {
    assert.deepEqual(labelsFor(`backend/src/main/java/com/bifos/assistant/connector/${name}`), ["위험:금융"]);
  }
});

test("connectors/ 로 옮긴 플러그인과 묶음 파일은 옮기기 전 hermes/connectors 경로와 같은 라벨을 받는다", () => {
  const moved: Record<string, string[]> = {
    "connectors/gmail/src/server.ts": ["위험:Hermes연동"],
    "connectors/naver-blog/assistant.json": ["위험:Hermes연동"],
    "connectors/naver-shopping/src/tools.ts": ["위험:Hermes연동"],
    "connectors/package.ts": ["위험:Hermes연동"],
    "connectors/Dockerfile": ["위험:Hermes연동"],
    "connectors/tossinvest/src/client.ts": ["위험:Hermes연동", "위험:금융"],
  };
  for (const [file, expected] of Object.entries(moved)) {
    assert.deepEqual(labelsFor(file), expected, file);
    // 옛 경로에서도 금융을 뺀 라벨은 같았다. 금융 라벨은 옮긴 경로만 본다.
    const old = labelsFor(`hermes/${file}`).filter((label) => label !== "위험:금융");
    assert.deepEqual(old, expected.filter((label) => label !== "위험:금융"), `hermes/${file}`);
  }
  // 커리어 모듈은 옮기기 전에도 이 라벨 밖이었다.
  assert.deepEqual(labelsFor("connectors/career/plugin/src/github.ts"), []);
});

test("금융이 아닌 커넥터에는 금융 위험 라벨이 붙지 않는다", () => {
  const labels = labelsFor("connectors/gmail/assistant.json");
  assert.ok(!labels.includes("위험:금융"), `라벨: ${labels.join(",")}`);
  assert.deepEqual(labelsFor("backend/src/main/java/com/bifos/assistant/connector/application/X.java"), []);
});

test("경로를 인자로 넘기면 표준 입력 대신 인자로 판정한다", () => {
  const out = execFileSync(process.execPath, [SCRIPT, "web/src/app/page.tsx", "hermes/README.md"], {
    input: "backend/Dockerfile\n",
    encoding: "utf8",
  });
  assert.deepEqual(out.split("\n").filter(Boolean), ["위험:Hermes연동"]);
});

test("인자가 없으면 표준 입력의 경로로 판정한다", () => {
  assert.deepEqual(labelsFor("backend/Dockerfile", ""), ["위험:배포설정"]);
});

test("인자도 없고 표준 입력이 터미널이면 입력을 읽지 않고 사용법 신호(null)를 낸다", () => {
  const unread = () => assert.fail("터미널 입력을 읽으면 멈춘다");
  assert.equal(inputPaths([], true, unread), null);
  assert.deepEqual(inputPaths(["a.ts"], true, unread), ["a.ts"]);
  assert.deepEqual(inputPaths([], false, () => "a.ts\nb.ts\n"), ["a.ts", "b.ts", ""]);
});
