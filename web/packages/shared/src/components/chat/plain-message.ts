/**
 * 사람이 보낸 글을 마크다운으로 그릴 때 쓴 글자와 뜻이 사라지지 않게 하는 함수와 플러그인이다.
 * 사람은 마크다운을 모르고도 `1)`, `*`, 들여쓴 로그를 쓴다. 기호로 읽어 글자가 없어지거나 달라지는 자리는 쓴 그대로 둔다.
 * 기준은 `docs/features/chat/chat/flow.md` 의 "내가 보낸 글의 모양" 이다. node 테스트가 읽도록 `.ts` 로 둔다.
 */

/** 그릴 때 빈칸으로 돌아오는 글자다. 줄 앞의 빈칸을 마크다운이 지우지 못하게 바꿔 둔다. 한국어 글에 오지 않는 오검 문자의 빈칸이다. 공백으로 분류되는 글자라야 바로 뒤의 `**[필수]**` 가 굵게 읽힌다. */
const KEPT_SPACE = "\u1680";
/** 그릴 때 사라지는 글자다. 기호 앞에 끼워 마크다운 문법으로 읽히지 않게 한다. */
const GUARD = "\uFDD1";

const FENCE = /^([\s>]*(?:(?:[-+*]|\d{1,9}[.)])\s+)?)(`{3,}(?!.*`)|~{3,})(.*)$/;
const ITEM = /^\s*(?:[-+*]|\d{1,9}[.)])(?:\s|$)/;
const DELIMITER_ROW = /^\s*\|?\s*:?-+:?\s*(?:\|\s*:?-+:?\s*)*\|?\s*$/;
/** 목록이 아니라 날짜나 연도인 줄 머리다. `2026. 12. 28` 이 겹친 번호 목록이 되지 않게 한다. */
const DATE_HEAD =
  /^(\s*(?:\d{4,9}|\d{1,9}(?=[.)]\s+\d{1,9}[.)](?:\s|$))))([.)])/;

/** 한 줄에 인용이나 목록 기호가 이보다 많이 겹치면 글자로 본다. 수천 겹이면 그리다가 화면이 깨진다. */
const TOO_DEEP = /^(?:\s*(?:>|[-+*](?=\s)|\d{1,9}[.)](?=\s))){9}/;

/** 뒤에 빈칸이 없는 `>` 다. `>_<`, `>= 100`, `>>> print(1)` 은 인용이 아니다. */
const BARE_QUOTE = /^((?:\s*(?:>|[-+*]|\d{1,9}[.)])\s)*\s*)>(?=\S)/;
/** 구분선으로 읽히는 줄 가운데 `---` 만 구분선으로 그린다. `****` 나 `* * *` 는 쓴 글자다. */
const OTHER_RULE = /^(\s*)(?=(?:\*\s*){3,}$|(?:_\s*){3,}$|-\s+(?:-\s*){2,}$)/;
/** 선으로 그리는 구분선이다. */
const DASH_RULE = /^\s*-{3,}\s*$/;
/** 울타리 뒤의 낱말을 언어 이름으로 볼 목록이다. 없는 낱말은 화면에서 사라지지 않게 코드의 첫 줄로 옮긴다. */
const LANGUAGES = new Set(
  (
    "bash sh shell zsh console java javascript js jsx json jsonc yaml yml markdown md python py sql " +
    "typescript ts tsx html css scss xml diff text txt plaintext go rust rs c cpp kotlin kt swift ruby rb " +
    "php toml ini dockerfile graphql mermaid csv log"
  ).split(" "),
);

/** 글이 차지하는 열의 수다. 마크다운처럼 탭은 다음 네 칸 자리까지로 센다. */
function columns(text: string): number {
  let count = 0;
  for (const char of text) count += char === "\t" ? 4 - (count % 4) : 1;
  return count;
}

/** 줄 앞 들여쓰기의 열이다. 마크다운은 빈칸과 탭만 들여쓰기로 읽고 전각 빈칸과 NBSP 는 글자로 읽는다. */
function indentOf(line: string): number {
  return columns(/^[ \t]*/.exec(line)![0]);
}

type FenceBlock = {
  lines: string[];
  /** 함께 읽은 뒤 줄의 수다 */
  used: number;
  /** 코드로 읽었는가. 아니면 여는 줄을 글자로 두었다 */
  code: boolean;
  inside: "list" | "quote" | null;
};

/**
 * 울타리를 여는 줄부터 닫는 줄까지, 닫지 않았으면 그 울타리가 든 인용이나 목록이 끝나는 곳까지 읽는다.
 * 닫지 않은 물결 셋은 말투로 보고, 내용이 없는 울타리도 글자로 둔다.
 * 언어 이름이 아닌 글이 붙어 있으면 버려지지 않게 코드의 첫 줄로 옮긴다.
 */
function readFence(
  match: RegExpExecArray,
  rest: string[],
  inList: boolean,
): FenceBlock {
  const [line, prefix, mark, tail] = match;
  const info = tail.trim();
  const width = columns(prefix);
  const inside = prefix.includes(">")
    ? "quote"
    : prefix.trim() !== "" || (inList && width > 0)
      ? "list"
      : null;
  const closes = (next: string) => {
    const end = /^[\s>]*(`{3,}|~{3,})\s*$/.exec(next)?.[1];
    return end?.[0] === mark[0] && end.length >= mark.length;
  };
  const outdented = (next: string) =>
    /[^ \t]/.test(next) && indentOf(next) < width;
  const unquoted = (next: string) => inside === "quote" && !/^\s*>/.test(next);

  let end = rest.findIndex((next) => unquoted(next) || closes(next));
  const closed = end >= 0 && !unquoted(rest[end]);
  if (!closed && inside === "list") end = rest.findIndex(outdented);
  // 내어 쓴 줄에서 끝낸, 목록 안에 들여쓴 울타리다. 항목의 글보다 얕게 들여쓰면(번호 목록의 두 칸) 마크다운이 목록 밖의
  // 울타리로 읽어 글 끝까지 코드로 만들므로 닫는 줄을 넣는다. 기호 줄에서 연 것은 항목과 함께 끝나거나 글자로 남아,
  // 닫는 줄을 넣으면 새 울타리가 열린다. 마크다운이 들여쓰기로 읽지 않는 빈칸(전각 빈칸)으로 시작한 것도 같다.
  const cut =
    !closed && inside === "list" && end >= 0 && /^[ \t]+$/.test(prefix);
  let body = end < 0 ? rest : rest.slice(0, end);

  const literal = (text: string) => text.replace(mark, GUARD + mark);
  const empty = body.every((next) => /^[\s>]*$/.test(next));
  if (!closed && (mark[0] === "~" || empty))
    return { lines: [literal(line)], used: 0, code: false, inside };
  if (empty && info === "")
    return {
      lines: [literal(line), literal(rest[end])],
      used: end + 1,
      code: false,
      inside,
    };

  if (closed) body = [...body, rest[end]];
  // 넣는 닫는 줄 앞의 빈 줄은 코드 밖에 남긴다.
  if (cut) body = body.slice(0, body.findLastIndex((next) => next.trim()) + 1);
  const used = body.length;
  // 목록 안에서 연 울타리의 내용을 들여쓰지 않고 썼어도 닫는 줄까지는 그 코드다.
  if (closed && inside === "list" && body.some(outdented))
    body = body.map((next) => " ".repeat(width) + next);
  const known = info === "" || LANGUAGES.has(info.toLowerCase());
  const under = prefix.replace(/[-+*]|\d{1,9}[.)]/, (marker) =>
    " ".repeat(marker.length),
  );
  const head = known ? [line] : [`${prefix}${mark}`, `${under}${info}`];
  // 여는 줄의 들여쓰기를 그대로 쓴다. 탭을 빈칸으로 세면 항목 밖으로 나간다.
  const tailLines = cut ? [prefix + mark] : [];
  return { lines: [...head, ...body, ...tailLines], used, code: true, inside };
}

function keepIndent(line: string): string {
  return line.replace(/^[ \t]+/, (indent) =>
    KEPT_SPACE.repeat(indent.replaceAll("\t", "    ").length),
  );
}

/**
 * 사람이 쓴 글을 마크다운으로 읽어도 뜻이 같은 글로 바꾼다. 화면에 그릴 때만 쓰고 저장과 복사는 원문을 쓴다.
 * 목록, 인용, 표 바로 아래에 이어 쓴 보통 줄은 빈 줄을 끼워 그 안으로 빨려 들어가지 않게 한다.
 */
export function plainMessageSource(source: string): string {
  const lines = source.split(/\r\n?|\n/);
  const result: string[] = [];
  let list = false;
  // 바로 윗줄이 속한 묶음이다. 빈 줄이 오면 없다.
  let above: "list" | "quote" | "table" | "text" | null = null;

  for (let index = 0; index < lines.length; index += 1) {
    const raw = lines[index]
      .replace(BARE_QUOTE, `$1${GUARD}>`)
      .replace(OTHER_RULE, `$1${GUARD}`);
    if (TOO_DEEP.test(raw)) {
      if (above !== null && above !== "text") result.push("");
      result.push(GUARD + raw.trimEnd());
      above = "text";
      list = false;
      continue;
    }
    const opening = FENCE.exec(raw);
    if (opening) {
      const block = readFence(opening, lines.slice(index + 1), list);
      // 글자로 둔 울타리 줄은 보통 줄이라, 바로 위의 목록, 인용, 표 안으로 들어가지 않게 뗀다.
      if (!block.code && !block.inside && above !== null && above !== "text")
        result.push("");
      result.push(...block.lines);
      index += block.used;
      list = block.inside === "list";
      above = block.code ? null : (block.inside ?? "text");
      continue;
    }
    // 줄 끝 빈칸은 보이지 않는다. 두 칸이면 줄바꿈이 두 번 되므로 지운다.
    let line = raw.trimEnd();
    if (line === "") {
      const next = lines.findIndex((after, at) => at > index && after.trim());
      const extra = next - index - 1;
      result.push("");
      above = null;
      // 빈 줄을 더 넣은 간격은 빈칸만 든 문단으로 남긴다. 목록 안에서 이어지는 줄 앞이면 목록이 끊기지 않게 둔다.
      if (
        extra > 0 &&
        result.length > 1 &&
        !(list && /^\s/.test(lines[next]))
      ) {
        result.push(...Array<string>(extra).fill(KEPT_SPACE), "");
        list = false;
      }
      if (next > 0) index = next - 1;
      continue;
    }
    if (/^\s*>/.test(line)) {
      result.push(line);
      above = "quote";
      list = false;
      continue;
    }
    line = line
      .replace(DATE_HEAD, `$1${GUARD}$2`)
      .replace(/^(\s*)(#{1,6})$/, `$1${GUARD}$2`);
    if (ITEM.test(line)) {
      result.push(line);
      above = "list";
      list = true;
      continue;
    }
    const indented = /^[ \t]/.test(line);
    if (!indented) list = false;
    if (line.includes("|")) {
      const starts: boolean = above !== "table" && DELIMITER_ROW.test(line);
      if (above === "quote" || (above === "list" && !indented)) result.push("");
      result.push(
        list || starts || /^\s*\|/.test(line) ? line : keepIndent(line),
      );
      if (above === "table" || starts) above = "table";
      else above = list ? "list" : "text";
      continue;
    }
    if (
      above === "quote" ||
      above === "table" ||
      (above === "list" && !indented)
    )
      result.push("");
    result.push(list ? line : keepIndent(line));
    above = list ? "list" : "text";
  }
  return result.join("\n");
}

type Point = { offset?: number };
type MdNode = {
  type: string;
  value?: string;
  url?: string;
  alt?: string | null;
  title?: string | null;
  checked?: boolean | null;
  children?: MdNode[];
  position?: { start: Point; end: Point };
  data?: { hProperties?: Record<string, unknown> };
};

/**
 * 읽지 않을 문법이다. 들여쓴 코드와 밑줄 제목, HTML 은 보통 글을 다른 것으로 바꾸고, 주소 정의와 각주는 줄을 통째로 숨기며,
 * 역슬래시와 `&` 는 글자를 지운다(`C:\.config`).
 */
const DISABLED = [
  "codeIndented",
  "setextUnderline",
  "htmlFlow",
  "htmlText",
  "definition",
  "gfmFootnoteDefinition",
  "gfmFootnoteCall",
  "gfmPotentialFootnoteCall",
  "characterEscape",
  "characterReference",
  "hardBreakEscape",
];

const WORD = /[\p{L}\p{N}]/u;
/** react-markdown 이 주소를 비우지 않는 링크다. `tel:` 은 비워져 번호가 사라지므로 글자로 둔다. */
const SAFE_LINK = /^(?:https?:\/\/|mailto:)/i;

/**
 * 강조 기호를 글자로 둘지 본다. `3*4*5`, `네~~그래요~~`, `1234-****-****-5678`, `__init__` 은 강조가 아니다.
 * 한글에 붙은 `결과는**굵게**` 는 강조로 읽는다.
 */
function literalMark(node: MdNode, source: string): boolean {
  const start = node.position?.start.offset ?? 0;
  const mark = source[start];
  if (mark === "_") return true;
  let from = start;
  while (source[from - 1] === mark) from -= 1;
  let to = start;
  while (source[to] === mark) to += 1;
  if (to - from > 3) return true;
  const inside = source.slice(to, node.position?.end.offset);
  if (!WORD.test(inside)) return true;
  const before = source[from - 1] ?? "";
  return node.type === "strong"
    ? /[A-Za-z0-9]/.test(before)
    : WORD.test(before);
}

function rawText(node: MdNode, source: string): MdNode {
  return {
    type: "text",
    value: source.slice(node.position?.start.offset, node.position?.end.offset),
  };
}

/** 기호를 글자로 되돌린다. 안의 다른 강조와 링크는 그대로 둔다. */
function withMarks(node: MdNode, source: string): MdNode[] {
  const children = node.children ?? [];
  const first = children[0]?.position?.start.offset;
  const last = children.at(-1)?.position?.end.offset;
  if (first === undefined || last === undefined) return [rawText(node, source)];
  const text = (value: string): MdNode => ({ type: "text", value });
  return [
    text(source.slice(node.position?.start.offset, first)),
    ...children,
    text(source.slice(last, node.position?.end.offset)),
  ];
}

/** 블록을 쓴 글자 그대로의 문단으로 바꾼다. */
function literalBlock(node: MdNode, source: string): MdNode {
  return { type: "paragraph", children: [rawText(node, source)] };
}

/** 내용이 없는 인용인가. `>` 만 쓴 줄은 빈 상자가 되어 글자가 사라진다. */
function blankQuote(node: MdNode): boolean {
  return node.type === "blockquote" && (node.children ?? []).every(blankQuote);
}

/** 제목에서 사라지는 `#` 을 남긴다. 내용이 없으면 통째로 글자로 두고, 끝에 쓴 `#` 은 제목의 글에 붙인다. */
function plainHeading(node: MdNode, source: string): MdNode {
  if (!node.children?.length) return literalBlock(node, source);
  const raw = rawText(node, source).value?.trimEnd() ?? "";
  const closing = /[ \t]+#+$/.exec(raw)?.[0];
  if (closing) node.children.push({ type: "text", value: closing });
  return node;
}

/** 링크 안의 링크를 글로 푼다. 링크로 감싼 그림은 그림을 링크로 바꾸면 링크가 겹친다. */
function unlinked(node: MdNode): MdNode[] {
  if (node.type === "link") return (node.children ?? []).flatMap(unlinked);
  node.children = node.children?.flatMap(unlinked);
  return [node];
}

/** 쓴 표시(`1)`, `3.`, `+`)를 항목에 남긴다. `-` 와 `*` 는 점으로 그린다. 할 일 칸은 글자로 그린다. */
function markItem(item: MdNode, source: string): void {
  const head = source.slice(item.position?.start.offset);
  const marker = /^(?:\+|\d{1,9}[.)])/.exec(head)?.[0];
  if (marker) item.data = { hProperties: { dataMarker: marker } };
  if (typeof item.checked === "boolean") {
    const box: MdNode = { type: "text", value: item.checked ? "☑ " : "☐ " };
    item.children?.[0]?.children?.unshift(box);
    item.checked = null;
  }
}

function plainNodes(node: MdNode, source: string): MdNode[] {
  // 겹친 인용(`> >`)은 바깥까지 글자로 둬야 해서 자식보다 먼저 본다.
  if (blankQuote(node)) return [literalBlock(node, source)];
  node.children = node.children?.flatMap((child) => plainNodes(child, source));
  if (node.type === "listItem") markItem(node, source);
  if (node.type === "heading") return [plainHeading(node, source)];
  // 줄 머리의 다른 구분선은 plainMessageSource 가 막는다. 인용과 목록 안의 것은 읽은 결과에서 되돌린다.
  if (node.type === "thematicBreak")
    return DASH_RULE.test(rawText(node, source).value ?? "")
      ? [node]
      : [literalBlock(node, source)];
  if (["strong", "emphasis", "delete"].includes(node.type))
    return literalMark(node, source) ? withMarks(node, source) : [node];
  // 여러 줄을 감싼 백틱은 줄바꿈이 빈칸으로 합쳐지므로 원문으로 되돌린다.
  if (node.type === "inlineCode") {
    const raw = rawText(node, source);
    return raw.value?.includes("\n") ? [raw] : [node];
  }
  // 머리보다 칸이 많은 줄의 남는 칸은 그려지지 않는다. 그런 표는 원문으로 보인다.
  if (node.type === "table") {
    const [head, ...rows] = node.children ?? [];
    const width = head?.children?.length ?? 0;
    return rows.some((row) => (row.children?.length ?? 0) > width)
      ? [literalBlock(node, source)]
      : [node];
  }
  if (node.type !== "link" && node.type !== "image") return [node];
  // `목록[0](값)` 처럼 주소가 아닌 것과 화면에 보이지 않는 설명이 붙은 것은 쓴 글자 그대로 둔다.
  if (!SAFE_LINK.test(node.url ?? "") || node.title)
    return [rawText(node, source)];
  if (node.type === "link") {
    if (!node.children?.length) return [rawText(node, source)];
    node.children = node.children.flatMap(unlinked);
    // 대괄호 안의 주소처럼 파서가 나중에 찾은 링크는 위치가 없다. 그런 링크에는 꺾쇠를 붙이지 않는다.
    const start = node.position?.start.offset;
    return start !== undefined && source[start] === "<"
      ? [{ type: "text", value: "<" }, node, { type: "text", value: ">" }]
      : [node];
  }
  // 바깥 그림은 불러오지 않고 링크로만 보인다.
  const label: MdNode = { type: "text", value: node.alt || node.url };
  return [{ type: "link", url: node.url, children: [label] }];
}

type Processor = { data(): { micromarkExtensions?: unknown[] } };

/** 사람이 쓴 글에서 읽지 않을 문법을 끄고, 강조로 잘못 읽은 기호와 목록 표시를 쓴 대로 되돌린다. */
export function remarkPlainMessage(this: unknown) {
  const data = (this as Processor).data();
  (data.micromarkExtensions ??= []).push({ disable: { null: DISABLED } });
  return (tree: MdNode, file: { value?: unknown }) => {
    plainNodes(tree, String(file.value ?? ""));
  };
}

type HastNode = {
  type: string;
  tagName?: string;
  value?: string;
  children?: HastNode[];
};

/** 글을 바로 담는 요소다. 이 안의 줄바꿈은 사람이 쓴 줄바꿈이다. */
const TEXT_PARENT = /^(?:p|h[1-6]|t[dh]|a|strong|em|del|code)$/;
const BLOCK = /^(?:p|h[1-6]|ul|ol|blockquote|pre|table|hr)$/;

/** 블록 사이에 파서가 넣은 줄바꿈인가. 항목은 글과 블록을 함께 담아 옆에 블록이 있거나 맨 끝일 때만 그렇다. */
function betweenBlocks(parent: HastNode, index: number): boolean {
  const siblings = parent.children ?? [];
  if (siblings[index].type !== "text" || siblings[index].value !== "\n")
    return false;
  if (TEXT_PARENT.test(parent.tagName ?? "")) return false;
  if (parent.tagName !== "li") return true;
  return [siblings[index - 1], siblings[index + 1]].some(
    (near) => near === undefined || BLOCK.test(near.tagName ?? ""),
  );
}

/**
 * 끼워 둔 글자를 되돌린다. 말풍선은 줄바꿈과 빈칸을 쓴 대로 보이므로(`whitespace-pre-wrap`) 줄바꿈을 `br` 로 바꾸지 않고,
 * 블록 사이의 줄바꿈 글자만 뺀다.
 */
export function rehypePlainMessage() {
  const visit = (node: HastNode) => {
    if (node.value !== undefined)
      node.value = node.value.replaceAll(KEPT_SPACE, " ").replaceAll(GUARD, "");
    node.children = node.children?.filter(
      (_, index) => !betweenBlocks(node, index),
    );
    node.children?.forEach(visit);
  };
  return visit;
}
