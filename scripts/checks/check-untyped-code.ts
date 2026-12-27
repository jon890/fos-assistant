#!/usr/bin/env node
// 코드 규칙: rule-45. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
// 백엔드 main 코드에서 타입 없는 Map 과 글자 비교를 파일마다 세어 기준과 견준다.
// 타입 없는 Map 이 늘면 실패하고, 글자 비교가 늘면 알리기만 한다. 종류마다 어느 쪽인지는 KINDS 의 blocks 가 갖는다.
//
//   node scripts/checks/check-untyped-code.ts check  기준 파일과 견준다. 막는 종류가 늘었으면 1 로 끝난다. 알리는 종류가 늘어난 것과 줄어든 것은 `알림:` 으로 보인다.
//   node scripts/checks/check-untyped-code.ts fix    줄어든 만큼 기준을 낮춘다. 전체 합을 올리지 못한다. 막는 종류가 늘었으면 기준을 쓰지 않고 1 로 끝난다.
//     알리는 종류의 전체 합이 늘었으면 그 종류는 줄어든 파일만 낮추고, 늘어난 파일의 기준은 그대로 둔다.
//   node scripts/checks/check-untyped-code.ts rebuild  지금 코드의 수로 기준 전체를 새로 쓴다. 늘어난 수도 받아들이고, 늘어난 파일과 앞뒤 수를 보인다.
//     이 검사를 처음 넣을 때와 여러 PR 을 한 묶음으로 합칠 때만 쓴다.
//
// 기준은 정리가 끝난 뒤 fix 로 한 번에 낮춘다. 정리 PR 마다 낮추면 기준 파일의 가까운 줄에서 서로 충돌한다.
// 기준 파일은 backend/config/untyped-code/baseline.json 이다. counts 에 없는 파일의 상한은 0 이다.
// 이름을 그대로 두고 다른 패키지나 Gradle 모듈로 옮긴 파일은 앞 경로의 수와 예외를 이어받는다. 기준을 고치지 않아도 된다.
// 파일을 나누거나 합치거나 이름까지 바꿔 옮기면, 늘어난 파일이 다른 파일에서 줄어든 수를 이어받는다. 종류마다 전체 합이 늘지 않으면 늘어난 것으로 보지 않는다.
// exceptions 에는 외부 JSON 을 우리 타입으로 바꾸는 경계 파일을 까닭과 함께 적는다. 사람이 직접 적고, 명령은 더하지 않는다.
import { existsSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { basename, join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("../..", import.meta.url));
export const BASELINE = "backend/config/untyped-code/baseline.json";

/** 세는 것과, 늘면 막을지(blocks 가 false 면 알리기만 한다), 그것을 무엇으로 바꿀지 알리는 글이다. */
export const KINDS = {
  mapReturn: {
    label: "Map<String, Object> 를 돌려주는 메서드",
    blocks: true,
    advice:
      "칸마다 타입이 있는 record 를 만들어 돌려준다. JSON 으로는 응답을 쓰는 경계에서 한 번만 바꾼다",
  },
  stringObjectMap: {
    label: "Map<String, Object>",
    blocks: true,
    advice: "담는 칸을 이름과 타입이 있는 record 로 바꾼다",
  },
  wildcardMap: {
    label: "Map<?, ?>",
    blocks: true,
    advice:
      "instanceof 와 형 변환으로 꺼내지 말고 record 로 읽는다. 모양이 여럿이면 sealed interface 로 나눈다",
  },
  literalEquals: {
    label: '"글자".equals(...)',
    blocks: false,
    advice:
      "정해진 값이면 enum 으로 바꾸고, 밖에서 받은 글은 경계에서 한 번만 enum 으로 읽어 enum 끼리 견준다",
  },
  literalStatus: {
    label: '"status" 에 직접 넣은 글자',
    blocks: false,
    advice:
      "상태를 enum 으로 만들고 응답 record 의 status 칸에 그 enum 을 둔다",
  },
} as const satisfies Record<
  string,
  { label: string; blocks: boolean; advice: string }
>;

export type Kind = keyof typeof KINDS;
export type Counts = Partial<Record<Kind, number>>;
type Lines = Partial<Record<Kind, number[]>>;
export type Baseline = {
  exceptions: Record<string, string>;
  counts: Record<string, Counts>;
};

const KIND_NAMES = Object.keys(KINDS) as Kind[];

type Token = { text: string; string: boolean; line: number };

/** 먼저 시작한 것이 이긴다. 문자열 안의 `//` 를 주석으로, 주석 안의 따옴표를 문자열로 보지 않는다. */
const TOKEN =
  /(?<comment>\/\/[^\n]*|\/\*[\s\S]*?\*\/)|(?<string>"""(?:\\[\s\S]|[^\\])*?"""|"(?:\\.|[^"\\\n])*")|'(?:\\.|[^'\\\n])*'|[\p{L}\p{N}_$]+|[^\s]/gu;

/** 주석과 공백을 뺀 낱말 목록이다. 줄을 어디서 나눠도 같은 수를 세게 한다. */
function tokensOf(source: string): Token[] {
  const tokens: Token[] = [];
  let line = 1;
  let read = 0;
  for (const match of source.matchAll(TOKEN)) {
    line += source.slice(read, match.index).split("\n").length - 1;
    read = match.index;
    if (match.groups?.comment !== undefined) continue;
    tokens.push({
      text: match[0],
      string: match.groups?.string !== undefined,
      line,
    });
  }
  return tokens;
}

const STRING_OBJECT_MAP = ["Map", "<", "String", ",", "Object", ">"];
const WILDCARD_MAP = ["Map", "<", "?", ",", "?", ">"];
const OPEN = new Set(["(", "[", "{"]);
const CLOSE = new Set([")", "]", "}"]);

function startsAt(tokens: Token[], at: number, words: string[]): boolean {
  return words.every((word, i) => tokens[at + i]?.text === word);
}

const isWord = (token: Token | undefined) =>
  token !== undefined && !token.string && /^[\p{L}_$]/u.test(token.text);

/**
 * 이 자리의 타입이 메서드의 반환 타입인지 본다. `Optional<Map<String, Object>>` 처럼 감싼 것도 센다.
 * 타입 뒤에 이름과 괄호가 오면 메서드 선언이다. `new HashMap<...>()` 과 필드, 매개변수는 이름이 없거나 괄호가 오지 않는다.
 * record 는 앞에 `record` 가 있을 뿐 타입 뒤에 이름과 괄호가 오지 않아 들지 않는다.
 */
function returnsFrom(tokens: Token[], afterType: number): boolean {
  let at = afterType;
  let depth = 0;
  // 감싼 타입의 나머지 인자와 닫는 괄호를 지난다. 지역 변수의 비교식까지 가지 않게 타입에 쓰는 낱말만 지난다.
  while (
    tokens[at] !== undefined &&
    (tokens[at].text === ">" ||
      tokens[at].text === "[" ||
      tokens[at].text === "]" ||
      (tokens[at].text === "," && closesType(tokens, at)))
  ) {
    if (tokens[at].text === ",") {
      at += 1;
      while (!(depth === 0 && tokens[at].text === ">")) {
        if (tokens[at].text === "<") depth += 1;
        if (tokens[at].text === ">") depth -= 1;
        at += 1;
      }
    } else at += 1;
  }
  return isWord(tokens[at]) && tokens[at + 1]?.text === "(";
}

/** `List.<Map<String, Object>>of()` 처럼 부르는 메서드에 타입 인자로 준 것인지 본다. 선언이 아니다. */
function isCallArgument(tokens: Token[], type: number): boolean {
  let depth = 0;
  for (let at = type - 1; at > 0; at -= 1) {
    const { text } = tokens[at];
    if (text === ">") depth += 1;
    else if (text === "<" && depth > 0) depth -= 1;
    else if (text === "<" && tokens[at - 1].text === ".") return true;
    else if (text !== "<" && !isWord(tokens[at]) && ![",", "."].includes(text))
      return false;
  }
  return false;
}

/** 쉼표 뒤가 타입 인자로만 이어져 `>` 로 닫히는지 본다. */
function closesType(tokens: Token[], comma: number): boolean {
  let depth = 0;
  for (let at = comma + 1; at < tokens.length; at += 1) {
    const { text } = tokens[at];
    if (text === "<") depth += 1;
    else if (text === ">") {
      if (depth === 0) return true;
      depth -= 1;
    } else if (!isWord(tokens[at]) && ![",", ".", "?", "[", "]"].includes(text))
      return false;
  }
  return false;
}

/** 이 문자열이 칸 이름으로 쓰였는지 본다. `put("status", ...)`, `Map.entry("status", ...)` 와 `Map.of` 의 짝수 번째 인자다. */
function isKey(tokens: Token[], at: number): boolean {
  let depth = 0;
  let commas = 0;
  let open = at - 1;
  for (; open >= 0; open -= 1) {
    const { text } = tokens[open];
    if (CLOSE.has(text)) depth += 1;
    else if (OPEN.has(text)) {
      if (depth === 0) break;
      depth -= 1;
    } else if (text === "," && depth === 0) commas += 1;
  }
  if (tokens[open]?.text !== "(") return false;
  const name = tokens[open - 1]?.text;
  if (name === "put" || name === "putIfAbsent" || name === "entry")
    return commas === 0;
  if (name !== "of" || commas % 2 !== 0) return false;
  // `Map.<String, Object>of(` 처럼 적은 타입 인자를 지나 `Map.` 을 찾는다.
  let dot = open - 2;
  if (tokens[dot]?.text === ">") {
    let nested = 0;
    do {
      if (tokens[dot].text === ">") nested += 1;
      else if (tokens[dot].text === "<") nested -= 1;
      dot -= 1;
    } while (nested > 0 && dot >= 0);
  }
  return startsAt(tokens, dot - 1, ["Map", "."]);
}

/** 쉼표 뒤의 값이 글자인지 본다. `조건 ? "a" : "b"` 처럼 갈라진 값도 글자로 본다. */
function isLiteralValue(tokens: Token[], first: number): boolean {
  let depth = 0;
  for (let at = first; at < tokens.length; at += 1) {
    const { text, string } = tokens[at];
    if (OPEN.has(text)) depth += 1;
    else if (CLOSE.has(text)) {
      if (depth === 0) return false;
      depth -= 1;
    } else if (depth > 0) continue;
    else if (text === ",") return false;
    else if (
      string &&
      (at === first || ["?", ":"].includes(tokens[at - 1].text)) &&
      tokens[at + 1]?.text !== "."
    )
      return true;
  }
  return false;
}

/** 소스 하나에서 종류마다 있는 줄 번호를 찾는다. 한 줄에 여럿이면 여러 번 넣고, 없는 종류는 넣지 않는다. */
export function linesOf(source: string): Lines {
  const tokens = tokensOf(source);
  const lines: Lines = {};
  tokens.forEach((token, at) => {
    const add = (kind: Kind) => (lines[kind] ??= []).push(token.line);
    if (startsAt(tokens, at, STRING_OBJECT_MAP)) {
      add("stringObjectMap");
      if (
        returnsFrom(tokens, at + STRING_OBJECT_MAP.length) &&
        !isCallArgument(tokens, at)
      )
        add("mapReturn");
    }
    if (startsAt(tokens, at, WILDCARD_MAP)) add("wildcardMap");
    if (!token.string) return;
    if (startsAt(tokens, at + 1, [".", "equals", "("])) add("literalEquals");
    if (
      token.text === '"status"' &&
      tokens[at + 1]?.text === "," &&
      isKey(tokens, at) &&
      isLiteralValue(tokens, at + 2)
    )
      add("literalStatus");
  });
  return lines;
}

/** 소스 하나에서 종류마다 센다. 없는 종류는 넣지 않는다. */
export function countUntyped(source: string): Counts {
  return Object.fromEntries(
    Object.entries(linesOf(source)).map(([kind, lines]) => [
      kind,
      lines.length,
    ]),
  );
}

/** 백엔드 모듈의 main Java 파일을 모두 세어, 저장소 기준 경로로 돌려준다. 셀 것이 없는 파일도 빈 값으로 넣어, 옮긴 파일과 다 고친 파일을 나눈다. */
export function countBackend(root: string): Record<string, Counts> {
  const found: Record<string, Counts> = {};
  const modules = readdirSync(join(root, "backend"))
    .map((name) => `backend/${name}/src/main/java`)
    .filter((path) => existsSync(join(root, path)));
  if (modules.length === 0)
    throw new Error("backend 아래에 src/main/java 를 가진 모듈이 없다");
  for (const path of modules)
    for (const name of readdirSync(join(root, path), {
      recursive: true,
      encoding: "utf8",
    })) {
      if (!name.endsWith(".java")) continue;
      const file = `${path}/${name}`;
      found[file] = countUntyped(readFileSync(join(root, file), "utf8"));
    }
  return found;
}

/**
 * 옮긴 파일의 기준을 새 경로로 옮긴다. 수는 바꾸지 않는다.
 * 옛 경로의 파일이 사라지고, 기준에 없는 같은 이름의 파일이 하나뿐일 때만 옮긴 것으로 본다.
 */
function relocated(
  baseline: Baseline,
  current: Record<string, Counts>,
): Baseline {
  const listed = [
    ...Object.keys(baseline.counts),
    ...Object.keys(baseline.exceptions),
  ];
  const known = new Set(listed);
  const gone = [...known].filter((file) => current[file] === undefined);
  const places = new Map<string, string>();
  for (const file of gone) {
    const same = (other: string) => basename(other) === basename(file);
    const found = Object.keys(current).filter(
      (name) => same(name) && !known.has(name),
    );
    if (found.length === 1 && gone.filter(same).length === 1)
      places.set(file, found[0]);
  }
  const move = <T>(record: Record<string, T>): Record<string, T> =>
    Object.fromEntries(
      Object.entries(record).map(([file, value]) => [
        places.get(file) ?? file,
        value,
      ]),
    );
  return {
    exceptions: move(baseline.exceptions),
    counts: move(baseline.counts),
  };
}

/** 기준보다 늘어난 파일과 종류다. */
type Growth = { file: string; kind: Kind; limit: number; now: number };

/** added 와 freed 는 그 종류가 전체에서 늘어난 수와 줄어든 수다. */
type Grown = Growth & { freed: number; added: number };

/** 예외가 아닌 파일마다 기준보다 늘어난 것을 종류, 파일 순서로 모은다. baseline 의 경로는 이미 옮긴 것이어야 한다. */
function growthOf(
  baseline: Baseline,
  current: Record<string, Counts>,
): Growth[] {
  return KIND_NAMES.flatMap((kind) =>
    Object.keys(current)
      .filter((file) => !Object.hasOwn(baseline.exceptions, file))
      .sort()
      .map((file) => ({
        file,
        kind,
        limit: baseline.counts[file]?.[kind] ?? 0,
        now: current[file][kind] ?? 0,
      }))
      .filter(({ limit, now }) => now > limit),
  );
}

/**
 * 기준과 지금 수를 견준다. grown 은 막는 종류가 늘어 실패할 것이고, noticed 는 알리는 종류가 늘어난 것이다. loose 는 fix 로 낮출 수 있는 파일이다.
 * inherited 는 늘었지만 다른 파일이 줄어든 만큼을 이어받은 파일이다.
 * 이어받는 것은 종류마다 따로 본다. 늘어난 수의 합이 줄어든 수의 합을 넘으면 그 종류로 늘어난 파일을 모두 늘어난 것으로 본다.
 */
export function compare(
  original: Baseline,
  current: Record<string, Counts>,
): {
  grown: Grown[];
  noticed: Grown[];
  unexplained: string[];
  loose: string[];
  inherited: Grown[];
} {
  const baseline = relocated(original, current);
  const loose = new Set<string>();
  const freed: Counts = {};
  for (const [file, limits] of Object.entries(baseline.counts)) {
    if (Object.hasOwn(baseline.exceptions, file)) continue;
    for (const kind of KIND_NAMES) {
      const less = (limits[kind] ?? 0) - (current[file]?.[kind] ?? 0);
      if (less <= 0) continue;
      loose.add(file);
      freed[kind] = (freed[kind] ?? 0) + less;
    }
  }
  const growth = growthOf(baseline, current);
  const added: Counts = {};
  for (const { kind, limit, now } of growth)
    added[kind] = (added[kind] ?? 0) + now - limit;
  const totals = growth.map((item) => ({
    ...item,
    freed: freed[item.kind] ?? 0,
    added: added[item.kind] ?? 0,
  }));
  const unexplained: string[] = [];
  for (const [file, reason] of Object.entries(baseline.exceptions)) {
    const unused = Object.keys(current[file] ?? {}).length === 0;
    if (unused || Object.hasOwn(baseline.counts, file)) loose.add(file);
    if (!unused && (typeof reason !== "string" || reason.trim() === ""))
      unexplained.push(file);
  }
  const over = totals.filter((item) => item.added > item.freed);
  return {
    grown: over.filter(({ kind }) => KINDS[kind].blocks),
    noticed: over.filter(({ kind }) => !KINDS[kind].blocks),
    unexplained,
    loose: [...loose],
    inherited: totals.filter((item) => item.added <= item.freed),
  };
}

/**
 * 지금 코드의 수로 기준을 새로 만든다. 예외는 그대로 두고, 셀 것이 없어진 예외만 뺀다.
 * capped 에 든 종류는 파일마다 앞 기준을 넘지 않게 낮추기만 한다.
 */
export function rebuilt(
  original: Baseline,
  current: Record<string, Counts>,
  capped: ReadonlySet<Kind> = new Set(),
): Baseline {
  const baseline = relocated(original, current);
  const exceptions = Object.fromEntries(
    Object.entries(baseline.exceptions).filter(
      ([file]) => Object.keys(current[file] ?? {}).length > 0,
    ),
  );
  const counts: Record<string, Counts> = {};
  for (const [file, now] of Object.entries(current)) {
    if (Object.hasOwn(exceptions, file)) continue;
    const kept: Counts = {};
    for (const kind of KIND_NAMES) {
      const count = Math.min(
        now[kind] ?? 0,
        capped.has(kind) ? (baseline.counts[file]?.[kind] ?? 0) : Infinity,
      );
      if (count > 0) kept[kind] = count;
    }
    if (Object.keys(kept).length > 0) counts[file] = kept;
  }
  return { exceptions: sorted(exceptions), counts: sorted(counts) };
}

function sorted<T>(record: Record<string, T>): Record<string, T> {
  return Object.fromEntries(
    Object.entries(record).sort(([a], [b]) => (a < b ? -1 : 1)),
  );
}

/** 파일마다 한 줄로 써서 diff 를 읽기 쉽게 한다. */
export function render(baseline: Baseline): string {
  const block = (record: Record<string, unknown>) => {
    const lines = Object.entries(record).map(
      ([file, value]) =>
        `    ${JSON.stringify(file)}: ${JSON.stringify(value)}`,
    );
    return lines.length === 0 ? "{}" : `{\n${lines.join(",\n")}\n  }`;
  };
  return `{\n  "exceptions": ${block(baseline.exceptions)},\n  "counts": ${block(baseline.counts)}\n}\n`;
}

/** 늘어난 파일에서 그 종류가 있는 줄 번호다. 한 줄에 여럿이어도 한 번만 적는다. */
function places(root: string, { file, kind }: Growth): string {
  const lines = linesOf(readFileSync(join(root, file), "utf8"))[kind] ?? [];
  return `지금 있는 줄: ${[...new Set(lines)].join(", ")}`;
}

/** 막지 않는 늘어난 것을 종류마다 묶어 알린다. check-local.ts 가 보이도록 줄마다 `알림:` 으로 시작한다. */
function printNotices(
  root: string,
  items: Grown[],
  heading: (item: Grown) => string,
): void {
  let shown: Kind | undefined;
  for (const item of items) {
    const { file, kind, limit, now } = item;
    if (kind !== shown) console.log(`알림: ${heading(item)}`);
    shown = kind;
    console.log(
      `알림:   ${file}: ${limit} -> ${now} (+${now - limit}). ${places(root, item)}`,
    );
  }
}

export function main(args: string[], root = ROOT): number {
  const [mode, ...rest] = args;
  if (!["check", "fix", "rebuild"].includes(mode) || rest.length > 0) {
    console.error(
      "사용법: node scripts/checks/check-untyped-code.ts <check|fix|rebuild>",
    );
    return 2;
  }
  const path = join(root, BASELINE);
  let baseline = JSON.parse(readFileSync(path, "utf8")) as Baseline;
  const current = countBackend(root);
  const before = compare(baseline, current);
  // 막는 종류가 늘었으면 fix 는 기준을 쓰지 않는다. 늘지 않은 종류는 지금 수로 써도 전체 합이 낮아지거나 그대로다.
  // 알리는 종류의 합이 늘었으면 그 종류는 낮추기만 한다. 지금 수로 쓰면 늘어난 것이 다음부터 보이지 않는다.
  if (
    mode === "rebuild" ||
    (mode === "fix" && before.grown.length + before.unexplained.length === 0)
  ) {
    const next = rebuilt(
      baseline,
      current,
      new Set(mode === "fix" ? before.noticed.map(({ kind }) => kind) : []),
    );
    if (render(next) !== render(baseline)) {
      if (mode === "rebuild") {
        const growth = growthOf(relocated(baseline, current), current);
        console.log(`rebuild 가 받아들인 늘어난 수: ${growth.length}건`);
        for (const { file, kind, limit, now } of growth)
          console.log(
            `  ${file}\n    ${KINDS[kind].label}: ${limit} -> ${now}`,
          );
      }
      writeFileSync(path, render(next));
      console.log(
        mode === "fix"
          ? `${BASELINE} 를 줄어든 수로 낮췄다.`
          : `${BASELINE} 를 지금 수로 썼다.`,
      );
    }
    baseline = next;
  }
  const { grown, noticed, unexplained, loose, inherited } = compare(
    baseline,
    current,
  );
  if (grown.length > 0) {
    console.error("타입 없는 Map 이 기준보다 늘었다.");
    for (const item of grown) {
      const { file, kind, limit, now, freed, added } = item;
      const { label, advice } = KINDS[kind];
      console.error(
        `  ${file}\n    ${label}: ${limit} -> ${now}. ${advice}.\n    ${places(root, item)}`,
      );
      if (freed > 0)
        console.error(
          `    이 종류는 전체에서 ${added} 늘고 ${freed} 줄어 이어받지 못한다.`,
        );
    }
    console.error(
      `기준의 수를 올리지 않고 위 안내대로 코드를 고친다. 외부 JSON 을 우리 타입으로 바꾸는 경계 파일만 ${BASELINE} 의 exceptions 에 까닭과 함께 적는다.`,
    );
  }
  for (const file of unexplained)
    console.error(
      `${file}\n  예외의 까닭이 비어 있다. 바꾸는 외부 JSON 을 적는다.`,
    );
  // check-local.ts 가 통과한 단계에서도 `알림:` 으로 시작하는 줄은 보인다.
  printNotices(root, noticed, ({ kind, added, freed }) => {
    const less = freed > 0 ? `(줄어든 것은 ${freed})` : "";
    return `${KINDS[kind].label} 가 기준보다 ${added} 늘었다${less}. 막지 않는다. ${KINDS[kind].advice}.`;
  });
  if (loose.length > 0)
    console.log(
      `알림: 기준보다 줄어든 파일이 ${loose.length}개다. 이 PR 에서 기준을 고치지 않아도 된다. 정리가 끝난 뒤 check-untyped-code.ts fix 로 한 번에 낮춘다.`,
    );
  // 새로 더한 코드도 앞에서 줄어든 수만큼 통과한다. 옮긴 코드인지 리뷰가 가리도록 앞뒤 수와 줄 번호를 보인다.
  printNotices(
    root,
    inherited,
    ({ kind, added, freed }) =>
      `${KINDS[kind].label} 가 ${added} 늘었지만 다른 파일에서 줄어든 수(${freed})를 이어받아 통과했다. 옮긴 코드인지 본다.`,
  );
  if (grown.length + unexplained.length > 0) return 1;
  console.log("타입 없는 Map 이 기준보다 늘지 않았다.");
  return 0;
}

if (import.meta.main) process.exitCode = main(process.argv.slice(2));
