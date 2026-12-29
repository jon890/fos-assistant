// 코드 규칙: rule-52. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import {
  AREA_DATA,
  FEATURES_DIR,
  STATUSES,
  readFeatures,
  renderAreaIndex,
  renderRootIndex,
  settledRuleProblems,
  statusOf,
} from "../../scripts/docs/feature-docs.ts";

const REPO_ROOT = join(import.meta.dirname, "../../");

/** 루트 `docs/` 바로 아래에 둘 수 있는 이름이다. 기능의 흐름과 요구는 `docs/features/` 가 갖는다. */
const ROOT_NAMES = new Set(["prd.md", "code-architecture.md"]);

/** 모듈(`backend/`, `web/`, `hermes/`)의 `docs/` 바로 아래에 둘 수 있는 이름이다. 규칙은 docs/code-architecture.md 의 「문서를 둘 자리」 가 갖는다. */
const MODULE_NAMES = new Set(["code-architecture.md", "data-schema.md"]);

/** 기능 폴더 하나의 이름이다. 소문자 영문과 숫자, 하이픈이다. */
const FEATURE_ID = "[a-z0-9]+(?:-[a-z0-9]+)*";

/**
 * 기능 폴더 `docs/features/<영역>/<id>/` 안에 둘 수 있는 파일이다.
 * 핵심 `README.md`, 흐름 `flow.md`, 스펙 `spec.md`, 기술 설계 `design.md`, 계획 `tasks/<계획>/index.json` 과 `phase-NN.md`, `verification-plan.md`, `remote-verification.md` 다.
 * 파일마다 갖는 것은 docs/features/README.md 가 설명한다.
 */
// 기능 id `tasks` 는 막는다. 영역 이름과 같은 기능의 옛 계획 폴더(`docs/features/chat/tasks/`)와 구분되지 않는다.
const FEATURE_FOLDER_FILE = new RegExp(
  `^([a-z0-9]+)/(?!tasks/)(${FEATURE_ID})/(?:README\\.md|flow\\.md|spec\\.md|design\\.md|tasks/${FEATURE_ID}/(?:index\\.json|verification-plan\\.md|remote-verification\\.md|phase-\\d{2}\\.md))$`,
);

/** 플러그인 하나의 개발 내용을 갖는 기능 폴더다. 같은 이름의 플러그인 디렉터리가 있어야 한다. */
const CONNECTOR_ID = /^([a-z0-9]+(?:-[a-z0-9]+)*)-connector$/;

/** `docs/features/` 아래 파일 하나의 문제다. `name` 은 `docs/features/` 뒤의 경로다. */
function featureProblemOf(name: string): string | undefined {
  if (name === "README.md") return undefined;
  if (!name.includes("/")) {
    return /\.md$/.test(name)
      ? "옛 꼴의 기능 파일이다. docs/features/<영역>/<id>/README.md 로 옮긴다"
      : "docs/features/ 바로 아래에는 README.md 와 영역 폴더만 둔다";
  }
  const area = name.split("/")[0];
  if (!(area in AREA_DATA.areas))
    return "docs/features/ 아래 폴더는 scripts/docs/feature-areas.json 의 영역만 둔다. 옛 기능 폴더면 docs/features/<영역>/<id>/ 로 옮긴다";
  if (name === `${area}/README.md`) return undefined;
  const match = FEATURE_FOLDER_FILE.exec(name);
  if (!match)
    return "기능 폴더 <영역>/<id>/ 에는 README.md, flow.md, spec.md, design.md, tasks/<계획>/index.json, phase-NN.md, verification-plan.md, remote-verification.md 만 둔다";
  const connector = CONNECTOR_ID.exec(match[2])?.[1];
  if (connector && !existsSync(join(REPO_ROOT, "connectors", connector))) {
    const readme = join(REPO_ROOT, FEATURES_DIR, area, match[2], "README.md");
    if (
      !existsSync(readme) ||
      statusOf(readFileSync(readme, "utf8")) !== "종료"
    ) {
      return "플러그인별 기능 폴더는 같은 이름의 connectors/<id>/ 또는 종료 상태의 README 가 있어야 한다";
    }
  }
  return undefined;
}

/** 정해진 이름 밖에 두는 문서와 그 까닭이다. 까닭이 없으면 더하지 않는다. */
export const EXCEPTIONS: Record<string, string> = {
  "docs/privacy.md":
    "바깥 주소가 고정이다. Google OAuth 동의 화면이 이 경로를 가리킨다",
  "hermes/docs/contract/INDEX.md": "upstream Hermes 의 동작 계약 목록이다",
  "docs/self-hosting.md":
    "구현 전인 계획서가 이 파일의 환경 변수 표를 고친다. 그 계획이 끝나면 README 와 설정 파일 주석으로 옮긴다",
  "docs/glossary.md":
    "에이전트가 매번 읽는 AGENTS.md 를 짧게 두려고 용어 표만 분리했다",
  "docs/code-review.md":
    "리뷰할 때만 읽는 기준이라 AGENTS.md 에서 분리했다. Claude 리뷰 workflow 가 이 경로를 읽는다",
};

/** `docs/` 밖에서 둘 수 있는 Markdown 이다. 입구와 규칙, 코드 옆 README, 스킬과 플러그인이 읽는 파일이다. */
const OUTSIDE_DOCS = [
  /^(?:.+\/)?README\.md$/,
  /^README\.en\.md$/,
  /^(?:.+\/)?(?:AGENTS|CLAUDE)\.md$/,
  /\/skills\/(?:.+\/)?SKILL\.md$/,
  // 범용 플러그인의 스킬도 설치할 때 references, templates 를 함께 복사한다(connectors/README.md 의 「스킬」).
  /^connectors\/[^/]+\/skills\/[a-z0-9-]+\/(?:references|templates)\/[^/]+\.md$/,
  // 에이전트 스킬은 대시보드 plugin 이 SKILL.md 와 references, templates 를 복사해 스킬이 읽는다.
  /^connectors\/[^/]+\/agent-skills\/[a-z0-9-]+\/(?:SKILL\.md|(?:references|templates)\/[^/]+\.md)$/,
  // 플러그인의 바뀐 점이다. 대시보드 plugin 이 읽어 연결 화면에 보인다(docs/features/connectors/plugin-version/spec.md).
  /^connectors\/[^/]+\/CHANGELOG\.md$/,
  // 계약 변경 조각은 버전 PR 이 읽고 지우는 입력이다(docs/features/platform/api-contracts/design.md 의 「버전과 변경 기록」).
  /^contracts\/changes\/[a-z0-9._-]+\.(?:major|minor|patch)\.md$/,
  // 플러그인 바뀐 점 조각은 플러그인 버전 PR 이 읽고 지우는 입력이다(connectors/README.md 의 「버전과 바뀐 점」).
  /^connectors\/changes\/[a-z0-9-]+\/[a-z0-9._-]+\.(?:major|minor|patch)\.md$/,
  // DB에서 내보낸 원문은 Git 이력에 남긴다(ADR-20261214 / playbook-admin-managed).
  /^playbook\/[a-z0-9][a-z0-9-]{0,63}\/(?:PLAYBOOK\.md|references\/[a-z0-9][a-z0-9-]*\.md)$/,
  // 지시문의 사본과 변경 파일이다. 빈 DB 의 첫 채우기가 읽는다(backend/core/src/main/resources/db/instructions/README.md).
  /^backend\/core\/src\/main\/resources\/db\/instructions\/(?:[a-z0-9]+(?:-[a-z0-9]+)*|changes\/[a-z0-9]+(?:-[a-z0-9]+)*\/[1-9]\d*)\.md$/,
  /^tasks\//,
  // 저장소 로컬 스킬은 SKILL.md 가 단계마다 references 의 파일을 읽게 한다.
  /^\.claude\/skills\/[a-z0-9-]+\/references\/[^/]+\.md$/,
  /^\.claude\/spec-overlay\.md$/,
  // plan 스킬은 저장소의 계획 검사 값을 이 파일에서 읽는다.
  /^\.claude\/plan-overlay\.md$/,
  // verify 스킬은 저장소의 검증 환경과 실행 절차를 이 파일에서 읽는다.
  /^\.claude\/verify-overlay\.md$/,
  // docs-audit 스킬은 저장소의 감사 범위와 흐름 문서의 대조 규칙을 이 파일에서 읽는다.
  /^\.claude\/docs-audit-overlay\.md$/,
  // Claude 를 부르는 workflow 가 그대로 넘기는 지시문이다.
  /^\.github\/prompts\/[a-z0-9-]+\.md$/,
  // GitHub 이 이슈와 PR 을 쓸 때 보여 주는 양식이다.
  /^\.github\/(?:ISSUE_TEMPLATE\/[a-z0-9-]+|pull_request_template)\.md$/,
  // 비서 도구의 설명이다. 도구 등록부가 도구 이름으로 읽고, 테스트의 견본 도구도 같은 자리를 쓴다(ADR-20261225 / mcp-tool-registry).
  /^backend\/core\/src\/(?:main|test)\/resources\/mcp\/tools\/[a-z][a-z0-9_]*\.md$/,
];

/** 한 파일이 둘 수 있는 자리인지 판정한다. ADR 은 `adr-index.test.ts` 가 따로 본다. */
export function problemOf(file: string): string | undefined {
  if (/(^|\/)docs\/adr\//.test(file)) return undefined;
  const inDocs = /^((?:backend|web|hermes)\/)?docs\/(.+)$/.exec(file);
  if (inDocs) {
    const rest = inDocs[2];
    if (rest.startsWith("images/")) return undefined;
    // rule-52: 규칙 번호와 목록의 대응은 rule-index.test.ts가 확인한다.
    if (!inDocs[1] && /^code-rules\/(?:INDEX|rule-[1-9]\d*)\.md$/.test(rest))
      return undefined;
    if (!inDocs[1] && rest.startsWith("features/"))
      return featureProblemOf(rest.slice("features/".length));
    // 여러 기능을 거치는 여정은 목록 INDEX.md 와 흐름 하나에 파일 하나로 둔다(docs/flows/INDEX.md 의 「흐름 문서를 새로 만들 때」).
    if (!inDocs[1] && rest.startsWith("flows/")) {
      return /^flows\/(?:INDEX|(?!index\.md$)[a-z0-9]+(?:-[a-z0-9]+)*)\.md$/.test(
        rest,
      )
        ? undefined
        : "docs/flows/ 에는 INDEX.md 와 소문자 영문, 숫자, 하이픈 이름의 흐름 파일만 둔다";
    }
    // upstream Hermes 동작 계약은 이 폴더 바로 아래의 목록과 주제 파일에 둔다.
    if (
      /^hermes\/docs\/contract\/(?:INDEX|[a-z0-9]+(?:-[a-z0-9]+)*)\.md$/.test(
        file,
      )
    )
      return undefined;
    if (rest.includes("/")) return "docs 아래에 하위 디렉터리를 두지 않는다";
    if ((inDocs[1] ? MODULE_NAMES : ROOT_NAMES).has(rest) || file in EXCEPTIONS)
      return undefined;
    return "정해진 이름이 아니다. 기능은 docs/features/ 의 기능 파일이나 그 절로 더한다";
  }
  if (OUTSIDE_DOCS.some((pattern) => pattern.test(file))) return undefined;
  return "docs 밖에는 README, AGENTS, 스킬 파일만 둔다";
}

function markdownFiles(): string[] {
  return execFileSync(
    "git",
    ["ls-files", "-z", "-co", "--exclude-standard", "*.md"],
    {
      cwd: REPO_ROOT,
      encoding: "utf8",
    },
  )
    .split("\0")
    .filter((file) => file !== "" && existsSync(join(REPO_ROOT, file)));
}

test("Markdown 파일은 정해진 이름과 예외 자리에만 있다", () => {
  const problems = markdownFiles().flatMap((file) => {
    const problem = problemOf(file);
    return problem ? [`${file}: ${problem}`] : [];
  });
  assert.deepEqual(problems, []);
});

test("docs/features 아래 추적 파일은 확장자와 상관없이 정해진 자리에 있다", () => {
  // markdownFiles() 는 .md 만 보므로 tasks/<계획>/index.json 같은 다른 확장자는 여기서 확인한다.
  const files = execFileSync(
    "git",
    ["ls-files", "-z", "-co", "--exclude-standard", "docs/features"],
    { cwd: REPO_ROOT, encoding: "utf8" },
  )
    .split("\0")
    .filter(
      (file) =>
        file !== "" &&
        !file.endsWith(".md") &&
        existsSync(join(REPO_ROOT, file)),
    );
  const problems = files.flatMap((file) => {
    const problem = problemOf(file);
    return problem ? [`${file}: ${problem}`] : [];
  });
  assert.deepEqual(problems, []);
});

test("예외 목록의 파일이 있다", () => {
  const missing = Object.keys(EXCEPTIONS).filter(
    (file) => !existsSync(join(REPO_ROOT, file)),
  );
  assert.deepEqual(missing, []);
});

test("Hermes 계약 목록은 같은 폴더의 모든 주제 문서를 한 번씩 가리킨다", () => {
  const dir = "hermes/docs/contract/";
  const index = `${dir}INDEX.md`;
  const files = markdownFiles().filter(
    (file) => file.startsWith(dir) && file !== index,
  );
  const listed = [
    ...readFileSync(join(REPO_ROOT, index), "utf8").matchAll(
      /^\| \[[^\]]+\]\(([a-z0-9-]+\.md)\) \|/gm,
    ),
  ].map((match) => dir + match[1]);
  assert.ok(files.length > 0);
  assert.deepEqual(listed.sort(), files.sort());
});

test("모듈 docs 의 정해진 이름과 예외는 통과하고 새 주제 파일은 실패한다", () => {
  for (const file of [
    "docs/prd.md",
    "docs/code-architecture.md",
    "docs/glossary.md",
    "backend/docs/data-schema.md",
    "web/docs/code-architecture.md",
    "docs/privacy.md",
    "docs/adr/INDEX.md",
    "backend/docs/adr/ADR-006-x.md",
    "hermes/docs/contract/INDEX.md",
    "hermes/docs/contract/runs-api.md",
    "connectors/x/skills/y/references/z.md",
    "connectors/x/agent-skills/y/references/z.md",
  ]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of [
    "backend/docs/flow.md",
    "web/docs/flow.md",
    "web/docs/prd.md",
    "docs/flow.md",
    "docs/data-schema.md",
    "docs/connectors.md",
    "backend/docs/memory.md",
    "web/docs/frontend/chat.md",
    "backend/docs/features/x.md",
    "notes.md",
    ".claude/notes.md",
    ".claude/skills/x/notes.md",
    ".claude/skills/x/references/sub/y.md",
    "connectors/x/skills/y/notes.md",
    "connectors/x/skills/y/references/sub/z.md",
    "hermes/plugins/x/NOTES.md",
    "hermes/docs/contract/sub/runs-api.md",
    "web/docs/contract/runs-api.md",
  ]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});

test("플러그인 바뀐 점 조각은 등급이 붙은 이름만 connectors/changes/<폴더> 에 둘 수 있다", () => {
  for (const file of [
    "connectors/changes/gmail/search.minor.md",
    "connectors/changes/career/fix-1.patch.md",
  ]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of [
    "connectors/changes/gmail/search.md",
    "connectors/changes/search.minor.md",
    "connectors/changes/notes.md",
    "plugin-changes/gmail/search.minor.md",
  ]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});

test("공용 playbook 사본은 사이트별 원문과 참고 파일의 자리만 허용한다", () => {
  assert.equal(problemOf("playbook/browser/PLAYBOOK.md"), undefined);
  assert.equal(
    problemOf("playbook/example-org/references/access.md"),
    undefined,
  );
  assert.notEqual(problemOf("playbook/PLAYBOOK.md"), undefined);
  assert.notEqual(problemOf("backend/playbook/browser/PLAYBOOK.md"), undefined);
});

test("기능 문서는 영역 폴더 아래 기능 폴더의 README, 흐름, 스펙, 설계, 계획 파일만 허용한다", () => {
  for (const file of [
    "docs/features/README.md",
    "docs/features/chat/README.md",
    "docs/features/chat/chat/README.md",
    "docs/features/chat/new-thing/README.md",
    "docs/features/chat/chat/spec.md",
    "docs/features/chat/chat/design.md",
    "docs/features/chat/chat/flow.md",
    "docs/features/connectors/gmail-connector/README.md",
    "docs/features/chat/chat/tasks/cancel-api/index.json",
    "docs/features/chat/chat/tasks/cancel-api/phase-01.md",
    "docs/features/chat/chat/tasks/cancel-api/verification-plan.md",
    "docs/features/chat/chat/tasks/cancel-api/remote-verification.md",
    "docs/features/chat/chat/tasks/plan313-test-slimming/phase-12.md",
  ]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of [
    // 옛 꼴은 다시 생기면 실패한다.
    "docs/features/chat.md",
    "docs/features/agent-skill.md",
    "docs/features/agent-skill/spec.md",
    "docs/features/agent-skill/tasks/cancel-api/phase-01.md",
    "docs/features/notes.txt",
    "docs/features/no-such-area/x/README.md",
    "docs/features/connectors/no-such-service-connector/README.md",
    "docs/features/chat/notes.md",
    "docs/features/chat/chat/SPEC.md",
    "docs/features/chat/chat/FLOW.md",
    "docs/features/chat/flow.md",
    "docs/features/chat/chat/tasks/cancel-api/flow.md",
    "docs/features/chat/chat/notes.md",
    "docs/features/chat/Chat/spec.md",
    "docs/features/chat/chat/sub/spec.md",
    "docs/features/chat/chat/tasks/phase-01.md",
    "docs/features/chat/chat/tasks/index.json",
    "docs/features/chat/chat/tasks/cancel-api/notes.md",
    "docs/features/chat/chat/remote-verification.md",
    "docs/features/chat/chat/tasks/cancel-api/Phase-01.md",
    "docs/features/chat/chat/tasks/cancel-api/phase-1.md",
    "docs/features/chat/chat/tasks/Cancel_Api/phase-01.md",
    "docs/features/chat/x/y/README.md",
    "docs/features/agent/tasks/README.md",
    "docs/contracts/run.md",
    "backend/docs/features/chat/chat/spec.md",
  ]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});

test("기능 폴더마다 README 가 있고 맨 위에 진행 상태 줄이 있다", () => {
  const problems = readFeatures().flatMap((entry) => {
    const where = `${FEATURES_DIR}/${entry.area}/${entry.id}/README.md`;
    if (!existsSync(join(REPO_ROOT, where)))
      return [`${where}: 기능 폴더에 README.md 가 없다`];
    return entry.status
      ? []
      : [
          `${where}: 제목 다음 첫 줄이 「상태: ${STATUSES.join(" | ")}」 가 아니다`,
        ];
  });
  assert.deepEqual(problems, []);
});

test("기능 README 의 「정한 규칙」 절은 양식을 지킨다", () => {
  const problems = readFeatures().flatMap((entry) => {
    const file = `${FEATURES_DIR}/${entry.area}/${entry.id}/README.md`;
    return settledRuleProblems(readFileSync(join(REPO_ROOT, file), "utf8")).map(
      (problem) => `${file}: ${problem}`,
    );
  });
  assert.deepEqual(problems, []);
});

test("「정한 규칙」 절은 이름표와 날짜가 있는 목록이나 표, 주인 기능 링크를 받고 그 밖은 실패한다", () => {
  const readme = (body: string) =>
    `# 기능\n\n상태: 구현됨\n\n## 정한 규칙\n\n${body}\n\n## 배포 뒤 확인\n\n- 다른 절\n`;
  assert.deepEqual(settledRuleProblems("# 기능\n\n상태: 구현됨\n"), []);
  for (const allowed of [
    "- **한도**: 하루 열 번이다. 비용 때문이다. (2026-12-26)",
    "- **지우기**: 바로 지운다(사용자 결정 2026-12-24).\n- [결제 승인](../x/README.md#정한-규칙)",
    "- [결제 승인](../x/README.md#정한-규칙)",
    "| 규칙 | 까닭 | 정한 날 |\n| --- | --- | --- |\n| 바로 지운다 | 다시 만들기 쉽다 | 2026-12-24 |",
  ])
    assert.deepEqual(settledRuleProblems(readme(allowed)), [], allowed);
  for (const refused of [
    "- 하루 열 번이다. (2026-12-26)",
    "- **한도**: 하루 열 번이다. 비용 때문이다.",
    "하루 열 번이다. (2026-12-26)",
    "| 규칙 | 까닭 | 정한 날 |\n| --- | --- | --- |",
  ])
    assert.equal(settledRuleProblems(readme(refused)).length, 1, refused);
  assert.equal(
    settledRuleProblems(
      "# 기능\n\n### 정한 규칙\n\n- **가**: 나 (2026-12-26)\n",
    ).length,
    1,
  );
});

test("기능 목록과 영역 목록 파일은 기능 README 에서 만든 내용과 같다", () => {
  // 상태의 원본은 기능 README 다.
  const hint = "`node scripts/docs/area-index.ts` 로 목록을 다시 만든다";
  const entries = readFeatures();
  const read = (file: string) =>
    existsSync(join(REPO_ROOT, file))
      ? readFileSync(join(REPO_ROOT, file), "utf8")
      : "";
  assert.equal(
    read(`${FEATURES_DIR}/README.md`),
    renderRootIndex(),
    `${FEATURES_DIR}/README.md: ${hint}`,
  );
  for (const area of Object.keys(AREA_DATA.areas)) {
    assert.equal(
      read(`${FEATURES_DIR}/${area}/README.md`),
      renderAreaIndex(area, entries),
      `${FEATURES_DIR}/${area}/README.md: ${hint}`,
    );
  }
});

test("기능 목록은 영역마다 기능 수를 적지 않아 기능 폴더를 더하는 PR 끼리 충돌하지 않는다", () => {
  // 개수 칸이 있으면 기능 폴더를 더하는 PR 이 모두 같은 줄을 고쳐 main 과 충돌한다. 개수는 영역 목록이 보여 준다.
  const index = renderRootIndex();
  assert.doesNotMatch(index, /기능 수/);
  assert.doesNotMatch(index, /\|\s*\d+\s*\|/);
});

test("코드 옆 README 와 스킬, 계획서는 docs 밖에 둘 수 있다", () => {
  for (const file of [
    ".claude/spec-overlay.md",
    ".claude/plan-overlay.md",
    ".claude/verify-overlay.md",
    ".claude/docs-audit-overlay.md",
    "README.md",
    "README.en.md",
    "hermes/plugins/fos-ctx/README.md",
    "hermes/AGENTS.md",
    "connectors/gmail/skills/mail/SKILL.md",
    ".claude/skills/x/SKILL.md",
    ".claude/skills/x/references/y.md",
    "tasks/plan1-x/phase-01.md",
  ]) {
    assert.equal(problemOf(file), undefined, file);
  }
});

test("여러 기능을 거치는 흐름 문서는 docs/flows 바로 아래의 INDEX 와 흐름 파일만 허용한다", () => {
  for (const file of [
    "docs/flows/INDEX.md",
    "docs/flows/delegated-work.md",
    "docs/flows/login-2.md",
  ]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of [
    "docs/flows/index.md",
    "docs/flows/Delegated.md",
    "docs/flows/a_b.md",
    "docs/flows/agent/delegated-work.md",
    "docs/flows/notes.txt",
    "backend/docs/flows/x.md",
    "web/docs/flows/INDEX.md",
  ]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});

test("규칙 문서는 루트의 INDEX와 양의 정수 번호 파일만 허용한다", () => {
  for (const file of [
    "docs/code-rules/INDEX.md",
    "docs/code-rules/rule-1.md",
    "docs/code-rules/rule-79.md",
  ]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of [
    "docs/code-rules/index.md",
    "docs/code-rules/rule-0.md",
    "docs/code-rules/rule-01.md",
    "docs/code-rules/rule-x.md",
    "docs/code-rules/notes.md",
    "docs/code-rules/sub/rule-1.md",
    "backend/docs/code-rules/rule-1.md",
    "web/docs/code-rules/INDEX.md",
    "hermes/docs/code-rules/rule-1.md",
  ]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});

test("계약 변경 조각은 등급이 붙은 이름만 contracts/changes 에 둘 수 있다", () => {
  for (const file of [
    "contracts/changes/add-field.minor.md",
    "contracts/changes/fix-1.patch.md",
    "contracts/changes/drop.major.md",
  ]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of [
    "contracts/changes/add-field.md",
    "contracts/changes/add.huge.md",
    "contracts/changes/sub/add.minor.md",
    "contracts/notes.md",
  ]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});
