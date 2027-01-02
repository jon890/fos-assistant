// 타입 없는 코드 검사와 런타임 결합 검사가 함께 쓰는 Java 소스 읽기다.
import { basename } from "node:path";

export type Token = { text: string; string: boolean; line: number };

/** 먼저 시작한 것이 이긴다. 문자열 안의 `//` 를 주석으로, 주석 안의 따옴표를 문자열로 보지 않는다. */
const TOKEN =
  /(?<comment>\/\/[^\n]*|\/\*[\s\S]*?\*\/)|(?<string>"""(?:\\[\s\S]|[^\\])*?"""|"(?:\\.|[^"\\\n])*")|(?<character>'(?:\\.|[^'\\\n])*')|[\p{L}\p{N}_$]+|[^\s]/gu;

/** 주석과 공백을 뺀 낱말 목록이다. 줄을 어디서 나눠도 같은 수를 세게 한다. */
export function tokensOf(source: string): Token[] {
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

/** 주석과 리터럴을 공백으로 가리고 줄 위치와 나머지 소스는 유지한다. */
export function sourceCode(source: string): string {
  const parts: string[] = [];
  let read = 0;
  for (const match of source.matchAll(TOKEN)) {
    if (
      match.groups?.comment === undefined &&
      match.groups?.string === undefined &&
      match.groups?.character === undefined
    )
      continue;
    parts.push(
      source.slice(read, match.index),
      match[0].replace(/[^\r\n]/g, " "),
    );
    read = match.index + match[0].length;
  }
  parts.push(source.slice(read));
  return parts.join("");
}

export const STRING_OBJECT_MAP = ["Map", "<", "String", ",", "Object", ">"];

export function startsAt(
  tokens: Token[],
  at: number,
  words: string[],
): boolean {
  return words.every((word, i) => tokens[at + i]?.text === word);
}

export const isWord = (token: Token | undefined) =>
  token !== undefined && !token.string && /^[\p{L}_$]/u.test(token.text);

/**
 * 목록에 적힌 파일 가운데 이름 그대로 옮긴 파일의 새 경로를 찾는다.
 * 옛 경로의 파일이 사라지고, 목록에 없는 같은 이름의 파일이 하나뿐일 때만 옮긴 것으로 본다.
 */
export function movedFiles(
  listed: string[],
  current: string[],
): Map<string, string> {
  const known = new Set(listed);
  const present = new Set(current);
  const gone = [...known].filter((file) => !present.has(file));
  const places = new Map<string, string>();
  for (const file of gone) {
    const same = (other: string) => basename(other) === basename(file);
    const found = current.filter((name) => same(name) && !known.has(name));
    if (found.length === 1 && gone.filter(same).length === 1)
      places.set(file, found[0]);
  }
  return places;
}

/** 파일마다의 값을 옮긴 경로로 바꾼다. 값은 그대로 둔다. */
export function withMoved<T>(
  record: Record<string, T>,
  places: Map<string, string>,
): Record<string, T> {
  return Object.fromEntries(
    Object.entries(record).map(([file, value]) => [
      places.get(file) ?? file,
      value,
    ]),
  );
}

/** 기준 파일의 diff 가 작게 남도록 경로 순서로 놓는다. */
export function sortedByPath<T>(record: Record<string, T>): Record<string, T> {
  return Object.fromEntries(
    Object.entries(record).sort(([a], [b]) => (a < b ? -1 : 1)),
  );
}
