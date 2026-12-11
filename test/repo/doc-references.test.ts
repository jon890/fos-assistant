import assert from "node:assert/strict";
import { existsSync } from "node:fs";
import { readFile } from "node:fs/promises";
import { join, posix } from "node:path";
import test from "node:test";
import {
  headingTexts,
  normalizeHeading,
  QUOTED_SECTION_TARGET,
  sectionNames,
} from "./markdown.ts";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const REPO_ROOT = join(import.meta.dirname, "../../");

/** 문서 경로를 예시 문자열로만 쓰는 시험 파일이다. 그 경로는 실제 문서를 가리키지 않는다. */
const PATH_FIXTURE_FILES = new Set([
  "test/repo/doc-references.test.ts",
  "test/repo/doc-links.test.ts",
  "test/repo/doc-files.test.ts",
  "scripts/checks/file-length.test.ts",
  "test/repo/doc-code-references.test.ts",
  "scripts/ci/ci-paths.test.ts",
  "scripts/pr/pr-size.test.ts",
  "scripts/pr/pr-risk-labels.test.ts",
  "scripts/checks/plugin-versions.test.ts",
  "connectors/package.test.ts",
  "web/test/unit/dev-docs-tree.ts",
  "web/test/unit/dev-docs-catalog.test.ts",
  "web/test/unit/dev-docs-links.test.ts",
  "web/test/unit/dev-docs-read.test.ts",
  "web/test/unit/dev-docs-source.test.ts",
  "web/test/browser/dev-docs-fixture.ts",
  "web/test/browser/dev-docs.spec.ts",
]);

const CODE_EXTENSIONS = [
  ".java",
  ".kt",
  ".kts",
  ".sql",
  ".xml",
  ".py",
  ".ts",
  ".tsx",
  ".mjs",
  ".sh",
  ".yml",
  ".txt",
  ".template",
];

/**
 * 문서 경로(루트와 모듈의 `docs/…`)와 루트, 모듈의 `AGENTS.md`, `hermes/` 와 `connectors/` 아래의 `README.md` 다.
 * 뒤에 절 이름 「…」 이 바로 올 수 있다. Markdown 파일에서 기능 README 와 flow.md 를 가리키면 "…" 도 절 이름으로 읽는다.
 * 코드의 큰따옴표는 문자열이라 읽지 않는다. 경로에 한글이 들어가도 읽는다.
 * 왼쪽 경계가 있어 `backend/docs/flow.md` 를 루트 `docs/flow.md` 로 읽지 않는다. `../docs/…` 의 `../` 는 경계로 본다.
 */
const REFERENCE =
  /(?<![\w.-]|[\w-]\/)((?:(?:backend|web|hermes)\/)?docs\/[^\s`'"()[\]{}<>」,]+?\.md|(?:(?:backend|web|hermes|connectors)\/)?AGENTS\.md|(?:hermes|connectors)\/(?:[\w.-]+\/)*README\.md)(?:[`})]{0,2} ?(?:의)? ?(?:「([^」]+)」|"([^"]+)"))?/g;

/** 첫 절 뒤에 쉼표나 「와」, 「과」 로 이어 적은 절이다. 큰따옴표 절은 첫 절과 같은 조건에서만 읽는다. */
const MORE_SECTION = /^\s*(?:,|와|과|및)\s*(?:「([^」]+)」|"([^"]+)")/;

/** Markdown 링크의 대상 앞부분이다. 링크 안의 경로는 그 파일 자리 기준으로 푼다. */
const LINK_PREFIX = /\]\(((?:\.\.\/)*)$/;

export interface DocReference {
  /** 저장소 root 기준 경로다. */
  path: string;
  /** 경로 바로 뒤의 「」 안 글이다. 정규화 전 원문이고, 없으면 `undefined` 다. */
  section?: string;
  /** 1부터 세는 줄 번호다. */
  line: number;
}

/**
 * 텍스트에서 문서 경로와 그 바로 뒤의 절 이름을 찾는다. 줄을 넘어 떨어진 「」 는 잡지 않는다.
 * Markdown 링크 대상은 `file` 의 자리 기준으로, 그 밖의 경로는 저장소 root 기준으로 읽는다.
 */
export function findDocReferences(
  text: string,
  file = "README.md",
): DocReference[] {
  const found: DocReference[] = [];
  text.split("\n").forEach((lineText, index) => {
    for (const match of lineText.matchAll(REFERENCE)) {
      const link = LINK_PREFIX.exec(lineText.slice(0, match.index));
      const path = link
        ? posix.normalize(posix.join(posix.dirname(file), link[1] + match[1]))
        : match[1];
      if (path.includes("NNN") || path.includes("%") || path.includes("*"))
        continue;
      const quotedOk = file.endsWith(".md") && QUOTED_SECTION_TARGET.test(path);
      const section = match[2] ?? (quotedOk ? match[3] : undefined);
      found.push({ path, section, line: index + 1 });
      if (section === undefined) continue;
      // 「A」, 「B」 와 「C」 처럼 이어 적은 절도 같은 문서의 절로 읽는다
      let rest = lineText.slice((match.index ?? 0) + match[0].length);
      for (
        let more = MORE_SECTION.exec(rest);
        more;
        more = MORE_SECTION.exec(rest)
      ) {
        if (more[1] === undefined && !quotedOk) break;
        found.push({ path, section: more[1] ?? more[2], line: index + 1 });
        rest = rest.slice(more[0].length);
      }
    }
  });
  return found;
}

/** 코드와 프롬프트 파일 가운데 문서를 가리킬 수 있는 것을 `git ls-files` 에서 고른다. */
function targetFiles(): string[] {
  const files: string[] = [];
  for (const file of trackedWorktreeFiles(REPO_ROOT, [], true)) {
    if (PATH_FIXTURE_FILES.has(file)) continue;
    if (/(^|\/)docs\//.test(file) || file.startsWith("tasks/")) continue;
    // 적용된 마이그레이션은 문서가 옮겨 가도 고치지 않는다. Java 마이그레이션도 같다.
    if (
      file.startsWith("backend/core/src/main/resources/db/migration/") ||
      file.startsWith("backend/core/src/main/java/db/migration/")
    )
      continue;
    const isCode = CODE_EXTENSIONS.some((extension) =>
      file.endsWith(extension),
    );
    const isOutsideDocsMarkdown = file.endsWith(".md");
    if (isCode || isOutsideDocsMarkdown) files.push(file);
  }
  return files;
}

async function collectReferences(): Promise<
  Array<DocReference & { file: string }>
> {
  const all: Array<DocReference & { file: string }> = [];
  for (const file of targetFiles()) {
    const text = await readFile(join(REPO_ROOT, file), "utf8");
    for (const reference of findDocReferences(text, file)) {
      all.push({ ...reference, file });
    }
  }
  return all;
}

/** 그 문서에서 「」 로 가리킬 수 있는 절 이름을 모은다. 헤딩과 굵은 항목 이름이다. */
async function headingsOf(path: string): Promise<Set<string>> {
  const text = await readFile(join(REPO_ROOT, path), "utf8");
  return sectionNames(text);
}

/** 한 문서에서 두 번 이상 나오는 헤딩의 글을 처음 나온 순서대로 한 번씩 낸다. */
export function duplicateHeadings(markdown: string): string[] {
  const counts = new Map<string, number>();
  for (const heading of headingTexts(markdown)) {
    counts.set(heading, (counts.get(heading) ?? 0) + 1);
  }
  return [...counts]
    .filter(([, count]) => count > 1)
    .map(([heading]) => heading);
}

/** 기능 폴더의 지금 동작 문서와 흐름 문서, `docs/flows/` 의 여정 문서다. 같은 헤딩이 되풀이되면 안 된다. */
const FEATURE_README =
  /^docs\/(?:features\/[^/]+\/[^/]+\/(?:README|flow)|flows\/[^/]+)\.md$/;

/** 같은 헤딩이 되풀이되면 안 되는 문서 디렉터리다. 하위 디렉터리는 따로 적는다. */
const UNIQUE_HEADING_DIRECTORIES = [
  "docs",
  "backend/docs",
  "web/docs",
  "hermes/docs",
  "hermes/docs/contract",
];

test("코드와 프롬프트가 가리키는 문서 파일이 있다", async () => {
  const problems: string[] = [];
  for (const reference of await collectReferences()) {
    if (!existsSync(join(REPO_ROOT, reference.path))) {
      problems.push(`${reference.file}:${reference.line}  ${reference.path}`);
    }
  }
  assert.deepEqual(problems, []);
});

test("코드와 프롬프트가 「」 로 가리키는 절이 그 문서에 있다", async () => {
  const problems: string[] = [];
  const headingCache = new Map<string, Set<string>>();
  for (const reference of await collectReferences()) {
    if (reference.section === undefined) continue;
    if (!existsSync(join(REPO_ROOT, reference.path))) continue;
    let headings = headingCache.get(reference.path);
    if (!headings) {
      headings = await headingsOf(reference.path);
      headingCache.set(reference.path, headings);
    }
    if (!headings.has(normalizeHeading(reference.section))) {
      problems.push(
        `${reference.file}:${reference.line}  ${reference.path}  「${reference.section}」`,
      );
    }
  }
  assert.deepEqual(problems, []);
});

test("{@code} 로 감싼 경로에서 경로와 절 이름을 얻는다", () => {
  const [reference] = findDocReferences(
    "{@code docs/connectors.md} 의 「승인」",
  );
  assert.equal(reference.path, "docs/connectors.md");
  assert.equal(reference.section, "승인");
});

test("링크 뒤의 절 이름은 정규화하면 백틱이 없다", () => {
  const [reference] = findDocReferences(
    "[x](../docs/code-architecture.md) 의 「Hermes 쪽 코드 (`hermes/`)」",
    "web/AGENTS.md",
  );
  assert.equal(reference.path, "docs/code-architecture.md");
  assert.equal(
    normalizeHeading(reference.section ?? ""),
    "Hermes 쪽 코드 (hermes/)",
  );
});

test("절 이름이 없으면 경로만 얻는다", () => {
  const references = findDocReferences("docs/hermes/profiles.md 를 본다");
  assert.equal(references.length, 1);
  assert.equal(references[0].path, "docs/hermes/profiles.md");
  assert.equal(references[0].section, undefined);
});

test("자리표시자 경로는 건너뛴다", () => {
  assert.deepEqual(findDocReferences("docs/adr/NNN-slug.md"), []);
});

test("hermes/README.md 도 절 이름까지 읽는다", () => {
  const [reference] = findDocReferences(
    "{@code hermes/README.md} 의 「dashboard-profile-api 가 여는 것」",
  );
  assert.equal(reference.path, "hermes/README.md");
  assert.equal(reference.section, "dashboard-profile-api 가 여는 것");
});

test("AGENTS.md 는 하위 경로와 절 이름까지 읽는다", () => {
  const [reference] = findDocReferences(
    "{@code backend/AGENTS.md} 「패키지 배치」",
  );
  assert.equal(reference.path, "backend/AGENTS.md");
  assert.equal(reference.section, "패키지 배치");
});

test("Markdown 에서 기능 README 와 flow.md 뒤의 큰따옴표는 절로 읽고 코드의 큰따옴표는 읽지 않는다", () => {
  const text =
    '{@code docs/features/chat/chat/flow.md} 의 "대기열과 중지" 와 "중지"';
  assert.deepEqual(
    findDocReferences(text, "hermes/docs/x.md").map(
      (reference) => reference.section,
    ),
    ["대기열과 중지", "중지"],
  );
  assert.deepEqual(
    findDocReferences(text, "backend/X.java").map(
      (reference) => reference.section,
    ),
    [undefined],
  );
});

test("쉼표와 「와」 로 이어 적은 절도 같은 문서의 절로 읽는다", () => {
  const sections = findDocReferences(
    "{@code docs/flow.md} 의 「작업」, 「시각」, 「API」 와 「알림」 이 갖는다",
  ).map((reference) => reference.section);
  assert.deepEqual(sections, ["작업", "시각", "API", "알림"]);
});

test("모듈의 docs 경로를 루트 docs 로 읽지 않는다", () => {
  const [reference] = findDocReferences(
    "{@code backend/docs/flow.md} 「예약 작업」",
  );
  assert.equal(reference.path, "backend/docs/flow.md");
  assert.equal(reference.section, "예약 작업");
});

test("Markdown 링크는 그 파일 자리 기준으로 풀고 한글 파일 이름도 읽는다", () => {
  const [reference] = findDocReferences(
    "[ADR-011](docs/adr/ADR-011-실행은-시작할-때-기록한다.md)",
    "backend/AGENTS.md",
  );
  assert.equal(
    reference.path,
    "backend/docs/adr/ADR-011-실행은-시작할-때-기록한다.md",
  );
});

test("hermes 와 connectors 아래 디렉터리의 README.md 도 읽는다", () => {
  const [reference] = findDocReferences(
    "`connectors/gmail/README.md` 의 「설정 안내」",
  );
  assert.equal(reference.path, "connectors/gmail/README.md");
  assert.equal(reference.section, "설정 안내");
});

test("한 문서 안에 같은 헤딩이 두 번 나오지 않는다", async () => {
  const problems: string[] = [];
  const featureReadmes = trackedWorktreeFiles(REPO_ROOT, [
    "docs/features/*/*/README.md",
    "docs/features/*/*/flow.md",
    "docs/flows/*.md",
  ]).filter((file) => FEATURE_README.test(file));
  for (const directory of UNIQUE_HEADING_DIRECTORIES) {
    const files = trackedWorktreeFiles(REPO_ROOT, [`${directory}/*.md`]).filter(
      (file) => file.split("/").length === directory.split("/").length + 1,
    );
    for (const file of directory === "docs"
      ? [...files, ...featureReadmes]
      : files) {
      const text = await readFile(join(REPO_ROOT, file), "utf8");
      for (const heading of duplicateHeadings(text)) {
        problems.push(`${file}  「${heading}」`);
      }
    }
  }
  assert.deepEqual(problems, []);
});

test("헤딩이 모두 다르면 되풀이된 헤딩이 없다", () => {
  assert.deepEqual(
    duplicateHeadings("# 스킬\n\n## 저장\n\n### 갈리는 지점\n"),
    [],
  );
});

test("같은 헤딩이 둘이면 그 글을 한 번 낸다", () => {
  assert.deepEqual(
    duplicateHeadings("# 스킬\n\n## 갈리는 지점\n\n글\n\n## 갈리는 지점\n"),
    ["갈리는 지점"],
  );
});

test("단계가 달라도 글이 같으면 되풀이된 헤딩이다", () => {
  assert.deepEqual(duplicateHeadings("# 스킬\n\n## 스킬\n"), ["스킬"]);
});

test("코드 펜스 안의 # 줄은 헤딩으로 세지 않는다", () => {
  assert.deepEqual(
    duplicateHeadings("# 검사\n\n```bash\n# 주석\n# 주석\n```\n"),
    [],
  );
});
