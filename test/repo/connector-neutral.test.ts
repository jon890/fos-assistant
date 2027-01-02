// 코드 규칙: rule-65. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
/**
 * Control Plane 과 웹의 운영 코드, hermes plugin 에 특정 서비스의 이름이 들어오지 않는지 본다.
 *
 * 플러그인은 manifest 가 정하므로 코드는 어느 서비스도 알면 안 된다. 금지 낱말은 이 파일 안에만 둔다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");

/**
 * 이름을 지우기 전의 데이터 이관 기록과, 옛 경로를 새 경로로 넘기는 페이지, 웹 푸시가 보낼 수 있는 브라우저 푸시 서비스의 호스트 목록,
 * 단추 연결의 OAuth 제공자 표, 에이전트가 보지 않을 사이트의 기본 목록과 기능 평가 문항이 예외다.
 * 푸시 호스트는 플러그인이 아니라 브라우저가 정한 보낼 곳이고, 목록이 없으면 서버가 사용자가 준 주소로 요청을 보내는 길이 열린다.
 * 제공자 표는 플러그인 선언이 로그인과 토큰 주소를 정하지 못하게 하려고 대시보드 plugin 이 갖는다(ADR-20261120 connector-oauth).
 * 막는 사이트 목록은 플러그인의 동작이 아니라 범용 브라우저 도구가 지키는 경계다(docs/features/browser/agent-browser/design.md 의 「PR2 막는 사이트」).
 * 로그인 사이트의 이름표는 플러그인 이름이 아니라 로그인 화면의 사이트 이름이고, 모델이 쓴 글로 정하지 않게 한곳에 둔다
 * (docs/features/browser/in-chat-login/design.md 의 설계 DECISION14). 로그인 카드의 서비스 색과 아이콘 글자 표도 같은 까닭의 화면 장식이고
 * 판단에 쓰지 않는다(같은 설계의 DECISION50).
 * 주문 상한 제거 평가의 서비스 이름은 대화에서 해당 기능을 가리키는 문항 데이터다.
 * 로컬 시나리오 설정과 로컬 전용 문항은 실제 사이트를 돌려 보는 입력 데이터다.
 * 제거한 플러그인 번호도 이전 승인과 설치 요청을 차단하는 데이터로만 유지한다.
 * 한국어 "구글 캘린더" 는 금지하지 않는다. 플러그인이 없을 때부터 서비스 이름의 예로 도구 설명과 평가 문항에 쓰였고, 어느 플러그인인지 가르지 않는다.
 * 기준 스냅샷의 공용 playbook 은 옛 시드가 넣은 원문을 그대로 옮긴 데이터다(backend/docs/adr/ADR-20261216-migration-baseline.md).
 */
const EXCLUDED = new Set([
  "backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginSites.java",
  "web/src/lib/service-marks.ts",
  "backend/core/src/main/resources/connector/removed.txt",
  "backend/core/src/main/resources/db/migration/V20261215081548__baseline_playbooks.sql",
  // 이동 전 검사 범위 밖에서 이미 적용한 변경 이력이다. 원문을 고치면 서버 기동 시 이력 대조가 실패한다.
  "backend/core/src/main/resources/db/instructions/changes/service-concepts/3.md",
  "backend/core/src/main/resources/db/instructions/changes/service-concepts/5.md",
  "backend/quality/src/main/resources/quality/bundles/tossinvest-conditional-order.json",
  "backend/quality/src/main/resources/quality/bundles/task-knowledge.json",
  "backend/quality/src/main/resources/quality/bundles/purchase-flow.json",
  "backend/quality/src/main/resources/quality/bundles/naver-shopping-live.json",
  "hermes/plugins/dashboard-profile-api/connector_oauth_providers.py",
  "web/src/app/connections/accountbook/page.tsx",
]);

const FORBIDDEN = [
  "accountbook",
  "ACCOUNTBOOK_",
  "fab_",
  "가계부",
  "GITHUB_CONNECTOR_",
  "github_issue",
  "github_pull_request",
  "gmail",
  "google calendar",
  "google-calendar",
  "google_calendar",
  "google drive",
  "google-drive",
  "google_drive",
  "google sheets",
  "google-sheets",
  "google_sheets",
  "googleapis",
  "law-search",
  "law_search",
  "law.go.kr",
  "법제처",
  "naver",
  "네이버",
  "tossinvest",
  "TOSSINVEST_",
  "토스증권",
  "financial-workbench",
  "FINANCIAL_WORKBENCH_",
  "fwb_",
  "워크벤치",
].map((word) => word.toLowerCase());

/** 설치 묶음에 들지 않는 plugin 의 테스트다. 실제 플러그인을 이름으로 부르므로 제품 코드만 보는 이 검사에서 뺀다. */
const PLUGIN_TESTS = /^hermes\/plugins\/[^/]+\/tests\//;

/** 금지 낱말이 든 파일의 경로를 돌려준다. 읽는 방법을 받아 파일 없이도 시험한다. */
export function findForbidden(
  files: readonly string[],
  read: (file: string) => string,
): string[] {
  return files.filter((file) => {
    // 사이트별 요령은 Java 코드 대신 이 리소스에서 읽는다.
    if (
      EXCLUDED.has(file) ||
      PLUGIN_TESTS.test(file) ||
      /^backend\/core\/src\/main\/resources\/playbooks\/.+\.md$/.test(file)
    )
      return false;
    // 원격 플러그인 공통 설계가 드라이브 기능 문서에 있어, 주석이 그 문서를 가리키는 경로는 뺀다.
    const content = withoutPushHosts(file, read(file)).replaceAll(
      "docs/features/connectors/google-drive/",
      "",
    );
    const text = (
      /^backend\/quality\/src\/main\/resources\/quality\/bundles\/[^/]+\.json$/.test(
        file,
      )
        ? productionContent(content)
        : content
    ).toLowerCase();
    return FORBIDDEN.some((word) => text.includes(word));
  });
}

/** 서버 설정에서는 웹 푸시가 보낼 수 있는 호스트의 한 줄만 뺀다. 나머지 설정은 그대로 검사한다. */
function withoutPushHosts(file: string, content: string): string {
  return file === "backend/core/src/main/resources/application.yml"
    ? content.replace(/^ {4}allowed-endpoint-hosts: .*$/m, "")
    : content;
}

function productionContent(text: string): string {
  const {
    localScenarios: _localScenarios,
    questions,
    ...bundle
  } = JSON.parse(text) as {
    localScenarios?: unknown;
    questions: { local?: boolean }[];
  };
  return JSON.stringify({
    ...bundle,
    questions: questions.filter((question) => question.local !== true),
  });
}

test("운영 코드에 특정 서비스의 이름이 없다", () => {
  const files = trackedWorktreeFiles(ROOT, [
    "backend/shared/src/main",
    "backend/user/src/main",
    "backend/core/src/main",
    "backend/quality/src/main",
    "backend/admin/src/main",
    "backend/app/src/main",
    "web/src",
    "web/packages",
    "hermes/plugins",
  ]);
  assert.ok(files.length > 0, "검사할 파일 목록이 비었다");

  const offenders = findForbidden(files, (file) =>
    readFileSync(join(ROOT, file), "utf8"),
  );

  assert.deepEqual(
    offenders,
    [],
    `금지 낱말이 든 파일이 있다: ${offenders.join(", ")}`,
  );
});

test("서버 설정은 웹 푸시 호스트의 한 줄만 빼고 검사한다", () => {
  const settings = "backend/core/src/main/resources/application.yml";
  const hosts = "    allowed-endpoint-hosts: fcm.googleapis.com\n";

  assert.deepEqual(
    findForbidden([settings], () => hosts),
    [],
  );
  assert.deepEqual(
    findForbidden([settings], () => `${hosts}    other: fcm.googleapis.com\n`),
    [settings],
  );
});

test("금지 낱말이 든 파일은 그 이름을 돌려준다", () => {
  const contents: Record<string, string> = {
    "backend/src/main/A.java": 'class A { String k = "ACCOUNTBOOK_URL"; }',
    "web/src/b.tsx": "<p>가계부 연결</p>",
    "web/src/c.ts": "const prefix = 'FAB_';",
    "hermes/plugins/x/__init__.py": "NAME = 'accountbook'",
    "web/src/ok.ts": "const connector = 'generic';",
  };

  const offenders = findForbidden(
    Object.keys(contents),
    (file) => contents[file]!,
  );

  assert.deepEqual(offenders, [
    "backend/src/main/A.java",
    "web/src/b.tsx",
    "web/src/c.ts",
    "hermes/plugins/x/__init__.py",
  ]);
});

test("plugin 바로 아래 tests/ 만 빼고 제품 코드는 모두 본다", () => {
  const product = [
    "hermes/plugins/x/tests.py",
    "hermes/plugins/x/plugin.yaml",
    "hermes/plugins/x/inner/tests/a.py",
    "web/src/tests/a.ts",
  ];
  assert.deepEqual(
    findForbidden(
      ["hermes/plugins/x/tests/fixtures/a.py", ...product],
      () => "gmail",
    ),
    product,
  );
});

test("예외 목록의 파일은 금지 낱말이 있어도 걸리지 않는다", () => {
  const offenders = findForbidden(
    ["web/src/app/connections/accountbook/page.tsx"],
    () => "accountbook 가계부",
  );

  assert.deepEqual(offenders, []);
});

test("로컬 전용 문항과 실행 설정의 서비스 이름은 허용하고 운영 문항의 이름은 검사한다", () => {
  const file = "backend/quality/src/main/resources/quality/bundles/demo.json";
  const bundle = {
    localScenarios: { demo: { title: "네이버 로그인" } },
    questions: [
      { local: true, tag: "네이버" },
      { local: false, tag: "로그인" },
    ],
  };
  assert.deepEqual(
    findForbidden([file], () => JSON.stringify(bundle)),
    [],
  );
  bundle.questions[1]!.tag = "네이버";
  assert.deepEqual(
    findForbidden([file], () => JSON.stringify(bundle)),
    [file],
  );
});

test("이동 전 서비스 개념의 변경 이력만 예외로 두고 새 변경과 현재 사본의 서비스 이름은 잡는다", () => {
  const root = "backend/core/src/main/resources/db/instructions";
  const changes = `${root}/changes/service-concepts`;
  const checked = [`${changes}/7.md`, `${root}/service-concepts.md`];
  assert.deepEqual(
    findForbidden(
      [`${changes}/3.md`, `${changes}/5.md`, ...checked],
      () => "Gmail",
    ),
    checked,
  );
});
