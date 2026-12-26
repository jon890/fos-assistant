// ADR 문서의 공통 규칙이다. 두는 자리, 문서의 모양, 목록 파일의 모양을 갖는다.
// 무엇을 ADR 로 두는지와 문서의 모양은 docs/adr/INDEX.md 가 설명한다.
// adr-index.ts 가 목록을 다시 만들 때, test/repo/adr-index.test.ts 가 문서와 목록을 볼 때 이 파일을 쓴다.
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";

export const REPO_ROOT = join(import.meta.dirname, "../..");

/** ADR 을 두는 디렉터리다. 그 결정을 지키는 코드가 있는 모듈에 둔다. 저장소에 더 만들면 여기에 더한다. */
export const ADR_DIRECTORIES = [
  "docs/adr",
  "backend/docs/adr",
  "web/docs/adr",
  "hermes/docs/adr",
  "browser-image/docs/adr",
  "connectors/docs/adr",
  "connectors/career/docs/adr",
  "connectors/gmail/docs/adr",
  "connectors/google-calendar/docs/adr",
  "connectors/tossinvest/docs/adr",
];

/**
 * 아직 새 모양으로 다시 쓰지 않은 문서와, 옛 목록의 상태 칸에만 있던 설명이다.
 * 열쇠는 ADR 디렉터리 기준 경로다(`ADR-….md`, `archive/ADR-….md`). 모듈을 옮겨도 열쇠가 바뀌지 않는다.
 */
export const OLD_FORM_FILE = "scripts/docs/adr-old-form.json";

/** 이 날짜부터 정한 ADR 은 처음부터 새 모양으로 쓴다. 그 앞의 ADR 만 옛 모양 목록에 있을 수 있다. */
export const NEW_FORM_SINCE = "20261226";
/** 새 모양을 만든 날 이미 있던, 같은 날짜의 옛 모양 문서다. 더하지 않는다. */
const OLD_FORM_ON_FIRST_DAY = "ADR-20261226-instructions-in-db.md";

/** 새 모양의 문서에서 한 줄의 글자 수 상한이다. 표와 코드 블록, 링크 주소는 세지 않는다. */
export const LINE_LIMIT = 120;

export const SECTIONS = ["왜", "정한 것", "고르지 않은 방법", "감수하는 점"];

export interface AdrFile {
  directory: string;
  /** 디렉터리 기준 경로다. 보관한 문서는 `archive/` 로 시작한다. */
  target: string;
  markdown: string;
}

function baseName(path: string): string {
  return path.slice(path.lastIndexOf("/") + 1);
}

/** 파일 이름으로 정렬 열쇠를 만든다. 숫자 ADR 이 먼저, 그 뒤에 날짜와 슬러그 순서다. */
export function sortKey(fileName: string): string {
  const numbered = /^ADR-(\d{3})-/.exec(fileName);
  if (numbered) return `0 ${numbered[1]}`;
  const dated = /^ADR-(\d{8})-(.+)\.md$/.exec(fileName);
  if (dated) return `1 ${dated[1]} ${dated[2]}`;
  return `2 ${fileName}`;
}

/** 파일 이름에서 링크 글과 제목 머리가 가져야 할 식별자를 얻는다. */
export function identifierOf(fileName: string): string {
  const numbered = /^(ADR-\d{3})-/.exec(fileName);
  if (numbered) return numbered[1];
  const dated = /^(ADR-\d{8})-(.+)\.md$/.exec(fileName);
  if (dated) return `${dated[1]} / ${dated[2]}`;
  return fileName;
}

/** 추적하는 파일과 아직 추적하지 않은 새 파일 가운데 ADR 파일의 경로다. `-z` 라 한글 이름이 따옴표로 감싸이지 않는다. */
export function adrPaths(): string[] {
  const output = execFileSync(
    "git",
    ["ls-files", "-z", "-co", "--exclude-standard", "*ADR-*.md"],
    { cwd: REPO_ROOT, encoding: "utf8" },
  );
  // 충돌을 푸는 중에는 같은 파일이 여러 번 나온다.
  return [...new Set(output.split("\0"))]
    .filter((file) => file !== "" && existsSync(join(REPO_ROOT, file)))
    .sort();
}

/** 정한 디렉터리와 그 `archive/` 에 있는 ADR 을 정렬해 읽는다. */
export function readAdrs(): AdrFile[] {
  const files: AdrFile[] = [];
  for (const path of adrPaths()) {
    const directory = ADR_DIRECTORIES.find((dir) => {
      const rest = path.startsWith(`${dir}/`) && path.slice(dir.length + 1);
      return rest && !rest.replace(/^archive\//, "").includes("/");
    });
    if (!directory) continue;
    files.push({
      directory,
      target: path.slice(directory.length + 1),
      markdown: readFileSync(join(REPO_ROOT, path), "utf8"),
    });
  }
  const key = (file: AdrFile) => sortKey(baseName(file.target));
  return files.sort((a, b) => (key(a) < key(b) ? -1 : key(a) > key(b) ? 1 : 0));
}

/** 링크는 글만 남긴다. */
function withoutLinks(text: string): string {
  return text.replace(/\[([^\]]*)\]\([^)]*\)/g, "$1");
}

/** 식별자를 뗀 제목이다. 제목 머리가 파일 이름과 다르면 `undefined` 다. */
export function titleOf(file: AdrFile): string | undefined {
  const heading = file.markdown
    .split(/\r?\n/)
    .find((line) => line.startsWith("#"));
  const prefix = `${identifierOf(baseName(file.target))}: `;
  const text = heading?.replace(/^#{1,2} /, "");
  return text?.startsWith(prefix)
    ? withoutLinks(text.slice(prefix.length)).trim()
    : undefined;
}

export function statusOf(markdown: string): string | undefined {
  return /^- \*\*status\*\*: `([a-z]+)`/m.exec(markdown)?.[1];
}

/** 제목 바로 다음의 굵은 결론을 문장으로 나눈다. 굵은 글씨 한 문단이 아니면 빈 배열이다. */
export function conclusionOf(markdown: string): string[] {
  const lines = markdown.split(/\r?\n/);
  const title = lines.findIndex((line) => /^#{1,2} /.test(line));
  const first = lines.slice(title + 1).find((line) => line.trim() !== "");
  const bold = /^\*\*([^*]+)\*\*$/.exec(first ?? "")?.[1];
  return bold ? withoutLinks(bold).split(/(?<=[.!?])\s+/) : [];
}

/** 코드 블록을 빈 줄로 바꾼다. 줄 번호는 그대로다. */
function linesOutsideCode(markdown: string): string[] {
  let fence = "";
  return markdown.split(/\r?\n/).map((line) => {
    const marker = /^\s*(`{3,}|~{3,})/.exec(line)?.[1] ?? "";
    if (fence) {
      if (marker[0] === fence[0] && marker.length >= fence.length) fence = "";
      return "";
    }
    fence = marker;
    return marker ? "" : line;
  });
}

function lineProblems(lines: string[], footer: number): string[] {
  const problems: string[] = [];
  for (const [index, line] of lines.entries()) {
    if (/^\s*\|/.test(line) || /^#/.test(line)) continue;
    const at = `${index + 1}번째 줄`;
    const length = withoutLinks(line).length;
    if (length > LINE_LIMIT)
      problems.push(`${at}이 ${length}자다. ${LINE_LIMIT}자 안으로 나눈다`);
    if (/개정|^\s*(- )?\**\(?\d{4}-\d{2}-\d{2}/.test(line))
      problems.push(`${at}이 개정 이력이다. 지금 규칙으로 본문을 고친다`);
    if (index < footer && /ADR-\d{3}/.test(line))
      problems.push(
        `${at}이 다른 ADR 을 가리킨다. 뜻을 풀어 쓰고 링크는 맨 끝에 둔다`,
      );
  }
  return problems;
}

function sectionProblems(body: string[]): string[] {
  const problems: string[] = [];
  const headings = body.flatMap((line, index) =>
    /^### /.test(line) ? [{ name: line.slice(4).trim(), index }] : [],
  );
  if (headings.map((heading) => heading.name).join() !== SECTIONS.join())
    problems.push(
      `절은 ${SECTIONS.map((name) => `「${name}」`).join(", ")} 순서로 둔다`,
    );
  for (const [order, { name, index }] of headings.entries()) {
    const content = body.slice(index + 1, headings[order + 1]?.index);
    if (!content.some((line) => line.trim() !== "")) {
      problems.push(`「${name}」 절이 비었다`);
      continue;
    }
    if (name !== "정한 것" && name !== "고르지 않은 방법") continue;
    const items = content.filter((line) => line.startsWith("- "));
    if (
      items.length === 0 ||
      items.some((item) => !/^- \*\*[^*]+\*\*/.test(item))
    )
      problems.push(`「${name}」 의 항목은 \`- **이름표**: 내용\` 으로 쓴다`);
  }
  return problems;
}

/** 새 모양과 다른 점이다. 비었으면 새 모양을 지킨 문서다. */
export function formProblems(markdown: string): string[] {
  const lines = linesOutsideCode(markdown);
  const problems: string[] = [];
  const sentences = conclusionOf(markdown).length;
  if (sentences < 1 || sentences > 2)
    problems.push("제목 바로 다음에 굵은 글씨로 결론 한두 문장을 둔다");
  const footer = lines.lastIndexOf("---");
  if (footer < 0) problems.push("맨 끝에 `---` 를 긋고 상태와 날짜를 둔다");
  const body = footer < 0 ? lines : lines.slice(0, footer);
  const tail = footer < 0 ? "" : lines.slice(footer).join("\n");
  if (statusOf(tail) !== "accepted")
    problems.push(
      "맨 끝에 `- **status**: `accepted`` 를 둔다. 끝난 결정은 문서를 지운다",
    );
  if (!/^- \*\*날짜\*\*: \d{4}-\d{2}-\d{2}$/m.test(tail))
    problems.push("맨 끝에 `- **날짜**: YYYY-MM-DD` 를 둔다");
  if (!/^- \*\*정한 사람\*\*: \S/m.test(tail))
    problems.push("맨 끝에 `- **정한 사람**: ` 을 둔다");
  return [
    ...problems,
    ...sectionProblems(body),
    ...lineProblems(lines, footer < 0 ? lines.length : footer),
  ];
}

/** 옛 모양 목록에 있을 수 있는 문서인지 본다. 새 ADR 을 목록에 더해 검사를 피하지 못하게 한다. */
export function mayUseOldForm(target: string): boolean {
  const name = baseName(target);
  if (name === OLD_FORM_ON_FIRST_DAY) return true;
  const date = /^ADR-(\d{8})-/.exec(name)?.[1];
  return date ? date < NEW_FORM_SINCE : /^ADR-\d{3}-/.test(name);
}

/** 옛 모양 목록을 줄마다 읽는다. 충돌 표시가 남아 있어도 양쪽의 줄을 모두 받는다. */
export function parseOldForm(text: string): Map<string, string> {
  const entries = new Map<string, string>();
  for (const line of text.split(/\r?\n/)) {
    if (!/^\s*"/.test(line)) continue;
    const parsed = JSON.parse(`{${line.trim().replace(/,$/, "")}}`);
    for (const [target, note] of Object.entries(parsed))
      entries.set(target, String(note));
  }
  return entries;
}

export function readOldForm(): Map<string, string> {
  return parseOldForm(readFileSync(join(REPO_ROOT, OLD_FORM_FILE), "utf8"));
}

/** 없는 문서와 새 모양으로 다시 쓴 문서를 뺀 목록이다. 줄을 더하지는 않는다. */
export function pruneOldForm(
  oldForm: Map<string, string>,
  files: AdrFile[],
): Map<string, string> {
  const remaining = new Set(
    files
      .filter((file) => formProblems(file.markdown).length > 0)
      .map((file) => file.target),
  );
  return new Map(
    [...oldForm]
      .filter(([target]) => remaining.has(target))
      .sort(([a], [b]) => (a < b ? -1 : 1)),
  );
}

export function renderOldForm(oldForm: Map<string, string>): string {
  return `${JSON.stringify(Object.fromEntries(oldForm), null, 2)}\n`;
}

const BEGIN =
  "<!-- adr-list begin: scripts/docs/adr-index.ts 가 만든다. 고치지 말고 ADR 을 고친 뒤 그 스크립트를 돌린다. -->";
const END = "<!-- adr-list end -->";

function renderTable(files: AdrFile[], oldForm: Map<string, string>): string[] {
  const rows = files.map((file) => {
    const status = statusOf(file.markdown) ?? "없음";
    const cells = [
      `[${identifierOf(baseName(file.target))}](${file.target})`,
      titleOf(file) ?? "제목 확인 필요",
      oldForm.has(file.target) ? "-" : (conclusionOf(file.markdown)[0] ?? "-"),
      status.charAt(0).toUpperCase() + status.slice(1),
    ];
    return `| ${cells.map((cell) => cell.replaceAll("|", "\\|")).join(" | ")} |`;
  });
  return [
    "| 식별자 | 제목 | 결론 | 상태 |",
    "| --- | --- | --- | --- |",
    ...rows,
  ];
}

/** 표시 줄 사이에 두는 목록이다. 보관한 문서가 남아 있을 때만 「보관」 표를 둔다. */
export function renderList(
  directory: string,
  files: AdrFile[],
  oldForm: Map<string, string>,
): string {
  const own = files.filter((file) => file.directory === directory);
  const archived = own.filter((file) => file.target.startsWith("archive/"));
  const current = own.filter((file) => !archived.includes(file));
  const lines = [BEGIN, "", "## 결정 목록", ""];
  const root = "../".repeat(directory.split("/").length);
  const guide = directory === "docs/adr" ? "" : `${root}docs/adr/INDEX.md`;
  if (own.some((file) => oldForm.has(file.target)))
    lines.push(
      `결론이 \`-\` 인 문서는 아직 [새 모양](${guide}#문서-하나의-모양)으로 다시 쓰지 않았다. 다른 ADR 이 고친 부분은 \`${OLD_FORM_FILE}\` 의 설명을 본다.`,
      "",
    );
  if (current.length > 0) lines.push(...renderTable(current, oldForm));
  else lines.push("아직 없다.");
  if (archived.length > 0)
    lines.push("", "## 보관", "", ...renderTable(archived, oldForm));
  return [...lines, "", END].join("\n");
}

/** 목록 파일에서 표시 줄 사이를 통째로 바꾼다. 그 안의 충돌 표시도 함께 사라진다. */
export function replaceList(markdown: string, list: string): string {
  const begin = markdown.indexOf("<!-- adr-list begin");
  const end = markdown.lastIndexOf(END);
  if (begin < 0 || end < begin)
    throw new Error(`목록 파일에 ${BEGIN} 과 ${END} 줄이 있어야 한다`);
  return `${markdown.slice(0, begin)}${list}${markdown.slice(end + END.length)}`;
}
