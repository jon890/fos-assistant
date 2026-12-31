// 화면의 글과 문서 원문에서 넣은 값이 적힌 자리를 찾는다(docs/features/browser/assistant-login/design.md 의 "넣은 값 가리기").
// 값이 적힐 수 있는 표기를 만들어 찾지 않는다. 글을 앞에서부터 풀어 가며 푼 글자를 값과 맞춰 보고, 맞은 자리의 원래 글을 돌려준다.
// 같은 자리를 여러 가지로 읽을 수 있으면 모두 본다. 값마다 "글자를 몇 개까지 맞췄는가" 만 들고 한 번 지나가므로 걸리는 시간이 글의 길이에 비례한다.

import { NAMES } from "./character-names.ts";

/** 겹쳐 바꿔 적은 글을 푸는 횟수다. 두 번 바꿔 적은 주소를 문서 원문이 번호로 적은 것이 세 겹이다. */
const LAYERS = 3;
/** 번호의 자릿수 상한이다. 앞에 0 을 붙인 번호도 이 안에 든다. 없으면 번호로 적은 숫자가 이어진 글을 자리마다 끝까지 읽는다. */
const MAX_DIGITS = 32;
/** 이보다 짧은 값은 여느 글에도 있어 가리면 화면을 읽지 못한다. */
export const SHORTEST = 4;
const BLANK = /^[\s\u00ad\u200b-\u200d\u2060]$/;
const OUTER_BLANKS =
  /^[\s\u00ad\u200b-\u200d\u2060]+|[\s\u00ad\u200b-\u200d\u2060]+$/g;
/** 이 글자들로만 다른 글자를 바꿔 적는다. */
const LEADS = new Set(["&", "%", "\\"]);
const SCRIPT_BLANKS = new Map([
  ...[..."tnvfr"].map((each) => [each, " "] as const),
  ["b", "\b"],
]);
/** 이름의 앞부분이다. 이름이 될 수 없는 글은 더 읽지 않는다. */
const NAME_STARTS = new Set(
  [...NAMES.keys()].flatMap((name) =>
    Array.from(name, (_, index) => name.slice(0, index + 1)),
  ),
);
const OLD_LETTERS = new TextDecoder("windows-1252");

/** 한 자리를 읽은 결과다. percent 는 %XX 로 적힌 글자인가이다. 끝은 그 글자를 적은 원래 글이 끝나는 자리다. */
type Unit = { letter: string; end: number; percent: boolean };
type Token = ((letter: string) => boolean) | "blank";
export type Range = [from: number, to: number];
/** first 와 last 는 앞뒤의 빈칸을 뺀 값의 처음과 끝이다. */
export type Wanted = {
  tokens: Token[];
  first: number;
  last: number;
  digits: boolean;
  /** 글자 사이에 구분 기호가 끼어도 같은 값인가. */
  separated?: boolean;
};

const cases = (letter: string) => [
  letter,
  letter.toLowerCase(),
  letter.toUpperCase(),
];

const known = new Map<string, boolean>();
/** 빈칸과 보이지 않는 글자인가이다. */
function isBlank(letter: string) {
  const before = known.get(letter);
  if (before !== undefined) return before;
  if (known.size > 5000) known.clear();
  const blank = BLANK.test(letter);
  known.set(letter, blank);
  return blank;
}

/** 찾을 값이다. 이어진 빈칸은 하나로 본다. 화면이 줄이거나 늘려 보이기 때문이다. */
export function wanted(value: string): Wanted {
  const tokens: Token[] = [];
  for (const each of value) {
    if (isBlank(each)) {
      if (tokens.at(-1) !== "blank") tokens.push("blank");
      continue;
    }
    // 역슬래시는 주소가 / 로 바꾼다
    const same = new Set([...cases(each), ...(each === "\\" ? ["/"] : [])]);
    tokens.push(
      (letter) =>
        same.has(letter) ||
        same.has(letter.toLowerCase()) ||
        same.has(letter.toUpperCase()),
    );
  }
  // 화면은 앞뒤의 빈칸을 빼고 보이기도 한다. 남는 글자가 너무 적으면 여느 글과 겹쳐 빈칸까지 본다
  const first = tokens[0] === "blank" ? 1 : 0;
  const last = tokens.length - (tokens.at(-1) === "blank" ? 1 : 0);
  return last - first < SHORTEST
    ? { tokens, first: 0, last: tokens.length, digits: /^\d+$/.test(value) }
    : {
        tokens,
        first,
        last,
        digits: /^\d+$/.test(value.replace(OUTER_BLANKS, "")),
      };
}

/** 계좌번호처럼 긴 번호다. 화면이 붙임표나 빈칸을 넣거나 전각으로 보이거나 다른 숫자에 이어 적어도 찾는다. */
export const wantedNumber = (value: string): Wanted => ({
  tokens: Array.from(
    value,
    (digit) => (letter) =>
      letter.length === 1 && letter.charCodeAt(0) < 128
        ? letter === digit
        : letter.normalize("NFKC") === digit,
  ),
  first: 0,
  last: value.length,
  digits: false,
  separated: true,
});
/** 번호 사이에 낀 태그 하나의 길이 상한이다. */
const MAX_TAG = 500;
const isSeparator = (letter: string) =>
  isBlank(letter) || /[-+.\u00b7\u2010-\u2015\u2212\uff0d]/.test(letter);

/** 글의 한 자리에서 읽을 수 있는 글자를 모두 준다. bytes 면 바이트를 글자 하나씩으로 적은 문서 원문이다. */
class Letters {
  private readonly seen = new Map<number, Unit[]>();
  /** 한 겹만 바꿔 적어 더 풀어도 결과가 같은 자리다. */
  private readonly settled = new Map<number, Unit[]>();
  /** 한 겹만 풀다가 바꿔 적기 시작하는 글자를 또 만났는가이다. 만나지 않았으면 더 풀어도 결과가 같다. */
  private nested = false;
  private readonly text: string;
  private readonly bytes: boolean;
  constructor(text: string, bytes: boolean) {
    this.text = text;
    this.bytes = bytes;
  }
  /** 바꿔 적은 것을 풀지 않은 글자다. 원문의 바이트가 UTF-8 이 아니면 옛 문자 집합의 글자로 본다. */
  plain(at: number): Unit {
    const code = this.text.codePointAt(at)!;
    if (!this.bytes || code < 0x80) {
      const letter = String.fromCodePoint(code);
      return { letter, end: at + letter.length, percent: false };
    }
    const size = sizeOf(code);
    const letter = decoded(
      Array.from({ length: size }, (_, index) =>
        this.text.charCodeAt(at + index),
      ),
    );
    return letter
      ? { letter, end: at + size, percent: false }
      : { letter: String.fromCharCode(code), end: at + 1, percent: false };
  }
  at(at: number, layers = LAYERS): Unit[] {
    if (at >= this.text.length) return [];
    const plain = this.plain(at);
    if (!LEADS.has(plain.letter)) return [plain];
    if (!layers) {
      this.nested = true;
      return [plain];
    }
    const key = at * (LAYERS + 1) + layers;
    const seen = this.settled.get(at) ?? this.seen.get(key);
    if (seen) return seen;
    const units: Unit[] = [];
    const add = (more: Unit[]) => {
      for (const unit of more) {
        const same = units.findIndex(
          ({ letter, end }) => letter === unit.letter && end === unit.end,
        );
        if (same < 0) units.push(unit);
        // 두 가지로 읽을 수 있으면 %XX 가 아닌 쪽으로 둔다. 글자 사이의 빈칸으로도 보기 때문이다
        else if (!unit.percent) units[same] = unit;
      }
    };
    const inner = layers - 1;
    const leads = inner ? this.at(at, inner) : [plain];
    if (this.settled.has(at)) return leads;
    if (!inner) this.nested = false;
    add(leads);
    for (const { letter, end, percent } of leads) {
      if (letter === "%") add(this.percent(end, inner));
      if (letter !== "&" && letter !== "\\") continue;
      add(
        (letter === "&"
          ? this.reference(end, inner)
          : this.escape(end, inner)
        ).map((unit) => ({ ...unit, percent })),
      );
    }
    // 푼 글자가 다시 바꿔 적기 시작하는 글자이면(%25) 다음 겹에서 이어진다
    const over =
      !inner &&
      !this.nested &&
      units.every((unit) => unit.end === plain.end || !LEADS.has(unit.letter));
    if (over) this.settled.set(at, units);
    else this.seen.set(key, units);
    return units;
  }
  private only(at: number, layers: number, letter: string) {
    return this.at(at, layers).filter((unit) => unit.letter === letter);
  }
  /** 정해진 자릿수의 16진수다. */
  private hex(at: number, layers: number, digits: number) {
    let found = [{ value: 0, end: at }];
    for (let index = 0; index < digits; index++)
      found = found.flatMap(({ value, end }) =>
        this.at(end, layers)
          .filter(({ letter }) => /^[\da-f]$/i.test(letter))
          .map((unit) => ({
            value: value * 16 + parseInt(unit.letter, 16),
            end: unit.end,
          })),
      );
    return found;
  }
  /** 자릿수가 정해지지 않은 번호다. 브라우저처럼 이어진 숫자를 모두 갖는다. 다음 자리를 숫자로도 아닌 것으로도 읽을 수 있으면 둘 다 준다. */
  private numbers(at: number, layers: number, base: 10 | 16) {
    const digit = base === 10 ? /^\d$/ : /^[\da-f]$/i;
    const found: { value: number; end: number }[] = [];
    let open = [{ value: 0, end: at }];
    for (let digits = 0; digits <= MAX_DIGITS && open.length; digits++) {
      const next = new Map<string, { value: number; end: number }>();
      for (const { value, end } of open) {
        const units = this.at(end, layers);
        if (
          digits &&
          !(units.length && units.every((u) => digit.test(u.letter)))
        )
          found.push({ value, end });
        for (const unit of units) {
          if (!digit.test(unit.letter)) continue;
          const more = value * base + parseInt(unit.letter, base);
          if (more <= 0x10ffff)
            next.set(more + ":" + unit.end, { value: more, end: unit.end });
        }
      }
      open = [...next.values()];
    }
    return found;
  }
  /** % 뒤다. 여러 바이트의 글자는 뒤의 %XX 까지 함께 읽는다. */
  private percent(at: number, layers: number): Unit[] {
    const units = this.wide(at, layers, "%");
    for (const { value, end } of this.hex(at, layers, 2)) {
      units.push({ letter: String.fromCharCode(value), end, percent: true });
      let rows = [{ bytes: [value], end }];
      for (let left = sizeOf(value) - 1; left > 0; left--)
        rows = rows.flatMap((row) =>
          this.only(row.end, layers, "%").flatMap((lead) =>
            this.hex(lead.end, layers, 2).map((next) => ({
              bytes: [...row.bytes, next.value],
              end: next.end,
            })),
          ),
        );
      for (const row of rows) {
        const letter = decoded(row.bytes);
        if (letter) units.push({ letter, end: row.end, percent: true });
      }
    }
    return units;
  }
  /** uXXXX 다. 두 번에 나눠 적은 글자는 lead 부터 한 번 더 읽는다. */
  private wide(at: number, layers: number, lead: "%" | "\\"): Unit[] {
    const percent = lead === "%";
    return this.only(at, layers, "u").flatMap((mark) =>
      this.hex(mark.end, layers, 4).flatMap(({ value, end }) => {
        if (value < 0xd800 || value > 0xdbff)
          return [{ letter: String.fromCharCode(value), end, percent }];
        return this.only(end, layers, lead)
          .flatMap((next) => this.only(next.end, layers, "u"))
          .flatMap((next) => this.hex(next.end, layers, 4))
          .map((low) => ({
            letter: String.fromCharCode(value, low.value),
            end: low.end,
            percent,
          }));
      }),
    );
  }
  /** & 뒤의 번호나 이름이다. 끝의 ; 는 없어도 된다. */
  private reference(at: number, layers: number): Unit[] {
    const found: { letters: string[]; end: number }[] = [];
    for (const { end } of this.only(at, layers, "#")) {
      const marks = this.at(end, layers).filter(({ letter }) =>
        /^x$/i.test(letter),
      );
      for (const number of [
        ...this.numbers(end, layers, 10),
        ...marks.flatMap((mark) => this.numbers(mark.end, layers, 16)),
      ])
        found.push({ letters: numbered(number.value), end: number.end });
    }
    let names = [{ name: "", end: at }];
    while (names.length) {
      names = names.flatMap(({ name, end }) =>
        this.at(end, layers)
          .map((unit) => ({
            name: name + unit.letter.toLowerCase(),
            end: unit.end,
          }))
          .filter((next) => NAME_STARTS.has(next.name)),
      );
      for (const { name, end } of names)
        if (NAMES.has(name)) found.push({ letters: [NAMES.get(name)!], end });
    }
    return found.flatMap(({ letters, end }) =>
      [end, ...this.only(end, layers, ";").map((unit) => unit.end)].flatMap(
        (to) => letters.map((letter) => ({ letter, end: to, percent: false })),
      ),
    );
  }
  /** 스크립트가 역슬래시 뒤에 적은 글자다. */
  private escape(at: number, layers: number): Unit[] {
    const units = this.wide(at, layers, "\\");
    for (const { letter, end } of this.at(at, layers)) {
      if (letter === "x")
        for (const { value, end: to } of this.hex(end, layers, 2))
          units.push({
            letter: String.fromCharCode(value),
            end: to,
            percent: false,
          });
      if (letter === "u")
        for (const open of this.only(end, layers, "{"))
          for (const number of this.numbers(open.end, layers, 16))
            for (const close of this.only(number.end, layers, "}"))
              units.push({
                letter: String.fromCodePoint(number.value),
                end: close.end,
                percent: false,
              });
      units.push({
        letter: SCRIPT_BLANKS.get(letter) ?? letter,
        end,
        percent: false,
      });
    }
    return units;
  }
}

/** 첫 바이트가 알리는 UTF-8 글자의 길이다. */
const sizeOf = (byte: number) =>
  byte < 0xc2 ? 1 : byte < 0xe0 ? 2 : byte < 0xf0 ? 3 : byte < 0xf5 ? 4 : 1;
const UTF8 = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true });
function decoded(bytes: number[]) {
  if (bytes.length < 2 || bytes.some((each) => !(each >= 0x80 && each < 0x100)))
    return undefined;
  try {
    return UTF8.decode(new Uint8Array(bytes));
  } catch {
    return undefined;
  }
}
/** 번호의 글자다. 브라우저는 128~159 를 옛 문자 집합의 글자로 읽는다. */
const numbered = (code: number) => [
  String.fromCodePoint(code),
  ...(code >= 128 && code < 160
    ? [OLD_LETTERS.decode(new Uint8Array([code]))]
    : []),
];

/** 숫자뿐인 값의 뒤에 번호나 금액이 이어지는가이다. 바꿔 적은 글자는 숫자로 시작하지 않으므로 원래 글로 본다. */
const joinedAfter = (text: string, at: number) =>
  /^(?:\d|[.,]\d)/.test(text.slice(at, at + 2));

/**
 * 글에서 값들이 적힌 자리다. 겹치는 자리는 하나로 묶어 앞에서부터 준다.
 *
 * @param bytes 바이트를 글자 하나씩으로 적은 문서 원문인가
 * @param inside 숫자뿐인 값이 더 긴 번호의 일부여도 찾는가
 */
export function find(
  values: Wanted[],
  text: string,
  { bytes = false, inside = false } = {},
): Range[] {
  const letters = new Letters(text, bytes);
  const found = values
    .flatMap((value) => one(value, text, letters, bytes, inside))
    .sort(([from], [other]) => from - other);
  const ranges: Range[] = [];
  for (const [from, to] of found) {
    const last = ranges.at(-1);
    if (last && from < last[1]) last[1] = Math.max(last[1], to);
    else ranges.push([from, to]);
  }
  return ranges;
}

function one(
  { tokens, first, last, digits, separated }: Wanted,
  text: string,
  letters: Letters,
  bytes: boolean,
  inside: boolean,
): Range[] {
  const size = tokens.length;
  const whole = digits && !inside;
  const fits = (token: Token, letter: string) =>
    token === "blank" ? letter === "+" || isBlank(letter) : token(letter);
  // 흔한 글자는 표로 거른다. 첫 글자가 아니고 바꿔 적기 시작하는 글자도 아니면 새로 시작하지 않는다
  const starts = Array.from({ length: 128 }, (_, code) => {
    const letter = String.fromCharCode(code);
    return (
      LEADS.has(letter) ||
      fits(tokens[0], letter) ||
      fits(tokens[first], letter)
    );
  });
  const ranges: Range[] = [];
  /** 자리마다 "맞춘 글자 수" 와 그 시작이다. 같은 수면 앞에서 시작한 것만 남긴다. */
  const waiting = new Map<number, Map<number, number>>();
  const reach = (count: number, at: number, from: number) => {
    if (count >= last && !(whole && joinedAfter(text, at))) {
      // 같은 숫자가 이어지면 거의 매 자리에서 겹친다. 바로 앞 구간과 겹치는 것은 정렬 전에 합친다.
      const previous = separated && ranges.at(-1);
      if (previous && from < previous[1] && previous[0] < at) {
        previous[0] = Math.min(previous[0], from);
        previous[1] = Math.max(previous[1], at);
      } else ranges.push([from, at]);
    }
    if (count === size && tokens[size - 1] !== "blank") return;
    let states = waiting.get(at);
    if (!states) {
      states = new Map<number, number>();
      waiting.set(at, states);
    }
    if (!(states.get(count)! <= from)) states.set(count, from);
  };
  // 숫자뿐인 값은 앞에 이어진 번호가 없을 때만 찾는다. 푼 글자로 본다. 원래 글로 보면 바꿔 적은 따옴표(%22)의 끝 숫자를 번호로 안다
  const after = { other: 1, apart: 2 };
  const before = new Uint8Array(whole ? text.length + 1 : 0);
  if (whole) before[0] = after.other | after.apart;
  const pass = (at: number, { letter, end }: Unit) => {
    if (/\d/.test(letter)) return;
    before[end] |= after.other;
    // 쉼표와 점은 그 앞이 숫자가 아닐 때만 번호를 끊는다
    if (!/[.,]/.test(letter) || before[at] & after.other)
      before[end] |= after.apart;
  };
  let inLetter = 0;
  // 앞에서부터 읽으므로 닫는 꺾쇠를 지날 때까지 다음 태그 후보도 같은 곳에서 끝난다.
  let tagEnd = -1;
  for (let at = 0; at < text.length; at++) {
    const code = text.charCodeAt(at);
    const states = waiting.get(at);
    const letterStart = inLetter;
    let start = at >= inLetter && (code >= 128 || starts[code]);
    if (code >= 128 && at >= inLetter && (bytes || code >= 0xd800))
      inLetter = letters.plain(at).end;
    if (whole && at >= letterStart)
      for (const unit of letters.at(at)) pass(at, unit);
    if (whole && !(before[at] & after.apart)) start = false;
    if (!start && !states) continue;
    waiting.delete(at);
    // ASCII 구분 기호는 숫자로 풀리지 않는다. 다음 자리에 다른 경로가 없으면 번호 후보를 그대로 넘긴다.
    if (
      separated &&
      states &&
      code < 128 &&
      isSeparator(text[at]) &&
      !waiting.has(at + 1)
    ) {
      waiting.set(at + 1, states);
      continue;
    }
    // 원문은 번호를 태그로 나눠 적기도 한다
    if (separated && bytes && states && code === 0x3c) {
      if (tagEnd < at) {
        const close = text.indexOf(">", at);
        tagEnd = close < 0 ? Infinity : close;
      }
      if (tagEnd < at + MAX_TAG)
        for (const [count, from] of states) reach(count, tagEnd + 1, from);
    }
    for (const unit of letters.at(at)) {
      if (start && fits(tokens[0], unit.letter)) reach(1, unit.end, at);
      if (start && first && fits(tokens[first], unit.letter))
        reach(first + 1, unit.end, at);
      if (!states) continue;
      const blank = isBlank(unit.letter);
      const separator = separated && isSeparator(unit.letter);
      for (const [count, from] of states) {
        if (count < size && fits(tokens[count], unit.letter))
          reach(count + 1, unit.end, from);
        // 화면이 글자 사이를 벌려 보이면 빈칸이 낀다. + 와 %XX 는 글자로 보이므로 값의 빈칸 옆에서만 넘긴다. 숫자는 띄어 쓴 다른 번호와 겹치기 쉬워 붙은 것만 찾는다
        if (
          tokens[count - 1] === "blank"
            ? fits("blank", unit.letter)
            : (blank && !unit.percent && !digits) || separator
        )
          reach(count, unit.end, from);
      }
    }
  }
  return ranges;
}

/** 찾은 자리를 표시로 바꾼 글이다. */
export function cover(text: string, ranges: Range[], mark: string) {
  let covered = "";
  let end = 0;
  for (const [from, to] of ranges) {
    covered += text.slice(end, from) + mark;
    end = to;
  }
  return covered + text.slice(end);
}
