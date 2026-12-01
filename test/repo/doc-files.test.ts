// 코드 규칙: rule-53. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

const REPO_ROOT = join(import.meta.dirname, "../../");

/** 루트 `docs/` 바로 아래에 둘 수 있는 이름이다. 기능의 흐름과 요구는 `docs/features/` 가 갖는다. */
const ROOT_NAMES = new Set(["prd.md", "code-architecture.md"]);

/** 모듈(`backend/`, `web/`, `hermes/`)의 `docs/` 바로 아래에 둘 수 있는 이름이다. 규칙은 ADR-20261009 / docs-per-module 이 정한다. */
const MODULE_NAMES = new Set(["code-architecture.md", "data-schema.md"]);

/** 루트 `docs/features/` 아래 기능 문서의 이름이다. 규칙은 ADR-20261009 / feature-docs 가 정한다. */
const FEATURE_DOC = /^[a-z0-9]+(?:-[a-z0-9]+)*\.md$/;

/** 플러그인 하나의 개발 내용을 갖는 기능 파일이다. 「절로 더한다」 의 예외이고 ADR-20261009 / feature-docs 가 정한다. */
const CONNECTOR_DOC = /^([a-z0-9]+(?:-[a-z0-9]+)*)-connector\.md$/;

/**
 * 기능 폴더 `docs/features/<id>/` 안에 둘 수 있는 파일이다. 같은 이름의 기능 파일이 있어야 한다.
 * 스펙 `spec.md`, 기술 설계 `design.md`, 계획 `tasks/<계획>/index.json` 과 `phase-NN.md`, `verification-plan.md`, `remote-verification.md` 다. 규칙은 ADR-20261102 / feature-loop 가 정한다.
 */
const FEATURE_FOLDER_FILE = /^([a-z0-9]+(?:-[a-z0-9]+)*)\/(?:spec\.md|design\.md|tasks\/[a-z0-9]+(?:-[a-z0-9]+)*\/(?:index\.json|verification-plan\.md|remote-verification\.md|phase-\d{2}\.md))$/;

/** 정해진 이름 밖에 두는 문서와 그 까닭이다. 까닭이 없으면 더하지 않는다. */
export const EXCEPTIONS: Record<string, string> = {
  "docs/privacy.md": "바깥 주소가 고정이다. Google OAuth 동의 화면이 이 경로를 가리킨다",
  "hermes/docs/hermes-contract.md": "우리 모듈이 아니라 upstream Hermes 의 동작이고 hermes_contract.py 와 짝이다",
  "docs/self-hosting.md": "구현 전인 계획서가 이 파일의 환경 변수 표를 고친다. 그 계획이 끝나면 README 와 설정 파일 주석으로 옮긴다",
};

/** `docs/` 밖에서 둘 수 있는 Markdown 이다. 입구와 규칙, 코드 옆 README, 스킬과 플러그인이 읽는 파일이다. 스킬 묶음 사본은 참고 파일까지 스킬이 읽는다. */
const OUTSIDE_DOCS = [
  /^(?:.+\/)?README\.md$/,
  /^README\.ko\.md$/,
  /^(?:.+\/)?(?:AGENTS|CLAUDE)\.md$/,
  /\/skills\/(?:.+\/)?SKILL\.md$/,
  /^hermes\/skill-packages\/[a-z0-9-]+\/(?:SKILL\.md|(?:references|templates)\/[^/]+\.md)$/,
  /^hermes\/connectors\/[^/]+\/ICON-SOURCE\.md$/,
  // 서비스 전용 플러그인의 에이전트 스킬은 대시보드 plugin 이 SKILL.md 와 references, templates 를 복사해 스킬이 읽는다.
  /^connectors\/[^/]+\/plugin\/agent-skills\/[a-z0-9-]+\/(?:SKILL\.md|(?:references|templates)\/[^/]+\.md)$/,
  /^connectors\/[^/]+\/plugin\/ICON-SOURCE\.md$/,
  /^tasks\//,
  /^\.claude\/spec-overlay\.md$/,
  // plan 스킬은 저장소의 파일 길이 기준을 이 파일에서 읽는다.
  /^\.claude\/plan-overlay\.md$/,
  // verify 스킬은 저장소의 검증 환경과 실행 절차를 이 파일에서 읽는다.
  /^\.claude\/verify-overlay\.md$/,
];

/** 한 파일이 둘 수 있는 자리인지 판정한다. ADR 은 `adr-index.test.ts` 가 따로 본다. */
export function problemOf(file: string): string | undefined {
  if (/(^|\/)docs\/adr\//.test(file)) return undefined;
  const inDocs = /^((?:backend|web|hermes)\/)?docs\/(.+)$/.exec(file);
  if (inDocs) {
    const rest = inDocs[2];
    if (rest.startsWith("images/")) return undefined;
    // rule-53: 규칙 번호와 목록의 대응은 rule-index.test.ts가 확인한다.
    if (!inDocs[1] && /^code-rules\/(?:INDEX|rule-[1-9]\d*)\.md$/.test(rest)) return undefined;
    if (!inDocs[1] && rest.startsWith("features/")) {
      const name = rest.slice("features/".length);
      const folder = FEATURE_FOLDER_FILE.exec(name)?.[1];
      if (folder) {
        return existsSync(join(REPO_ROOT, "docs/features", `${folder}.md`)) ? undefined : "기능 폴더는 같은 이름의 기능 파일 docs/features/<id>.md 가 있어야 한다";
      }
      if (name.includes("/")) return "docs/features/ 아래 하위 디렉터리에는 <id>/spec.md, <id>/design.md, <id>/tasks/<계획>/index.json, phase-NN.md, verification-plan.md, remote-verification.md 만 둔다";
      if (!FEATURE_DOC.test(name)) return "docs/features/ 아래에는 소문자 영문과 숫자, 하이픈 이름의 .md 만 둔다";
      const connector = CONNECTOR_DOC.exec(name)?.[1];
      if (connector && !existsSync(join(REPO_ROOT, "hermes/connectors", connector))) {
        return "플러그인별 기능 파일은 같은 이름의 hermes/connectors/<id>/ 가 있어야 한다";
      }
      return undefined;
    }
    if (rest.includes("/")) return "docs 아래에 하위 디렉터리를 두지 않는다";
    if ((inDocs[1] ? MODULE_NAMES : ROOT_NAMES).has(rest) || file in EXCEPTIONS) return undefined;
    return "정해진 이름이 아니다. 기능은 docs/features/ 의 기능 파일이나 그 절로 더한다";
  }
  if (OUTSIDE_DOCS.some((pattern) => pattern.test(file))) return undefined;
  return "docs 밖에는 README, AGENTS, 스킬 파일만 둔다";
}

function markdownFiles(): string[] {
  return execFileSync("git", ["ls-files", "-z", "-co", "--exclude-standard", "*.md"], {
    cwd: REPO_ROOT,
    encoding: "utf8",
  })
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
  const files = execFileSync("git", ["ls-files", "-z", "-co", "--exclude-standard", "docs/features"], { cwd: REPO_ROOT, encoding: "utf8" })
    .split("\0")
    .filter((file) => file !== "" && !file.endsWith(".md") && existsSync(join(REPO_ROOT, file)));
  const problems = files.flatMap((file) => {
    const problem = problemOf(file);
    return problem ? [`${file}: ${problem}`] : [];
  });
  assert.deepEqual(problems, []);
});

test("예외 목록의 파일이 있다", () => {
  const missing = Object.keys(EXCEPTIONS).filter((file) => !existsSync(join(REPO_ROOT, file)));
  assert.deepEqual(missing, []);
});

test("모듈 docs 의 정해진 이름과 예외는 통과하고 새 주제 파일은 실패한다", () => {
  for (const file of ["docs/prd.md", "docs/code-architecture.md", "backend/docs/data-schema.md", "web/docs/code-architecture.md", "docs/privacy.md", "docs/adr/INDEX.md", "backend/docs/adr/archive/ADR-006-x.md", "docs/features/agent/agent-skill/README.md", "docs/features/chat/chat/README.md", "docs/features/connectors/gmail-connector/README.md", "docs/features/connectors/tossinvest-connector/README.md"]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of ["backend/docs/flow.md", "web/docs/flow.md", "web/docs/prd.md", "docs/flow.md", "docs/data-schema.md", "docs/connectors.md", "backend/docs/memory.md", "web/docs/frontend/chat.md", "docs/features/x/y.md", "backend/docs/features/x.md", "docs/features/Chat.md", "docs/features/no-such-service-connector.md", "notes.md", ".claude/notes.md", "hermes/plugins/x/NOTES.md"]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});

test("기능 폴더는 같은 이름의 기능 파일이 있는 <id>/ 의 스펙, 설계, 계획 파일만 허용한다", () => {
  for (const file of [
    "docs/features/chat/chat/spec.md",
    "docs/features/connectors/gmail-connector/spec.md",
    "docs/features/agent/agent-skill/spec.md",
    "docs/features/chat/chat/design.md",
    "docs/features/chat/chat/tasks/cancel-api/index.json",
    "docs/features/chat/chat/tasks/cancel-api/phase-01.md",
    "docs/features/chat/chat/tasks/cancel-api/verification-plan.md",
    "docs/features/chat/chat/tasks/cancel-api/remote-verification.md",
    "docs/features/chat/chat/tasks/plan313-test-slimming/phase-12.md",
  ]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of [
    "docs/features/no-such-feature/spec.md",
    "docs/features/no-such-feature/design.md",
    "docs/features/no-such-feature/tasks/cancel-api/phase-01.md",
    "docs/features/chat/SPEC.md",
    "docs/features/chat/DESIGN.md",
    "docs/features/chat/notes.md",
    "docs/features/chat/sub/spec.md",
    "docs/features/chat/sub/design.md",
    "docs/features/Chat/spec.md",
    "docs/features/x/y.md",
    "docs/features/chat/chat/tasks/phase-01.md",
    "docs/features/chat/chat/tasks/index.json",
    "docs/features/chat/chat/tasks/cancel-api/notes.md",
    "docs/features/chat/chat/tasks/verification-plan.md",
    "docs/features/chat/remote-verification.md",
    "docs/features/chat/chat/tasks/remote-verification.md",
    "docs/features/chat/chat/tasks/cancel-api/Remote-Verification.md",
    "docs/features/chat/chat/tasks/cancel-api/sub/remote-verification.md",
    "docs/features/no-such-feature/tasks/cancel-api/remote-verification.md",
    "docs/features/chat/chat/tasks/cancel-api/Verification-Plan.md",
    "docs/features/chat/chat/tasks/cancel-api/phase-1.md",
    "docs/features/chat/chat/tasks/cancel-api/Phase-01.md",
    "docs/features/chat/chat/tasks/cancel-api/sub/phase-01.md",
    "docs/features/chat/chat/tasks/Cancel_Api/phase-01.md",
    "docs/contracts/run.md",
    "backend/docs/features/chat/spec.md",
    "backend/docs/features/chat/design.md",
  ]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});

test("코드 옆 README 와 스킬, 계획서는 docs 밖에 둘 수 있다", () => {
  for (const file of [".claude/spec-overlay.md", ".claude/plan-overlay.md", ".claude/verify-overlay.md", "README.md", "README.ko.md", "hermes/plugins/fos-ctx/README.md", "hermes/AGENTS.md", "hermes/connectors/gmail/skills/mail/SKILL.md", "hermes/skill-packages/x/SKILL.md", "hermes/skill-packages/x/references/y.md", "tasks/plan1-x/phase-01.md"]) {
    assert.equal(problemOf(file), undefined, file);
  }
});

test("규칙 문서는 루트의 INDEX와 양의 정수 번호 파일만 허용한다", () => {
  for (const file of ["docs/code-rules/INDEX.md", "docs/code-rules/rule-1.md", "docs/code-rules/rule-120.md"]) {
    assert.equal(problemOf(file), undefined, file);
  }
  for (const file of ["docs/code-rules/index.md", "docs/code-rules/rule-0.md", "docs/code-rules/rule-01.md", "docs/code-rules/rule-x.md", "docs/code-rules/notes.md", "docs/code-rules/sub/rule-1.md", "backend/docs/code-rules/rule-1.md", "web/docs/code-rules/INDEX.md", "hermes/docs/code-rules/rule-1.md"]) {
    assert.notEqual(problemOf(file), undefined, file);
  }
});
