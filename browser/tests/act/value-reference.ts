// find-value.ts 의 답을 비교할 기준이다. 느려도 뜻이 분명하게, 바꿔 적은 것을 한 번에 하나씩 푼 글을 모두 만들고 그 글마다 값을 찾는다.
// 짧은 글에만 쓴다. find-value.ts 의 코드를 가져다 쓰지 않는다. 같은 잘못을 함께 할 수 있기 때문이다.

import { NAMES } from "../../service/act/character-names.ts";

type Letter = {
  letter: string;
  from: number;
  to: number;
  layer: number;
  percent: boolean;
};
const LAYERS = 3;
const BLANK = "\\s\\u00ad\\u200b-\\u200d\\u2060";
/** %XX 로 적은 빈칸을 정규식에서 가리키는 글자다. */
const PERCENT_BLANK = "\ue000";

const utf8 = (hex: string) => {
  const bytes = Buffer.from(hex.replaceAll("%", ""), "hex");
  const text = bytes.toString("utf8");
  return [...text].length === 1 && Buffer.from(text).equals(bytes)
    ? [text]
    : [];
};
const old = (code: number) =>
  code >= 128 && code < 160
    ? [new TextDecoder("windows-1252").decode(new Uint8Array([code]))]
    : [];

/** 글의 맨 앞에서 풀 수 있는 것과 그 길이다. */
function decodings(text: string) {
  const found: { size: number; letter: string; percent: boolean }[] = [];
  const add = (size: number, letters: string[], percent = false) =>
    letters.forEach((letter) => found.push({ size, letter, percent }));
  const byte = /^%([\da-f]{2})/i.exec(text);
  if (byte) add(3, [String.fromCharCode(parseInt(byte[1], 16))], true);
  for (const size of [2, 3, 4]) {
    const bytes = new RegExp(`^(?:%[\\da-f]{2}){${size}}`, "i").exec(text);
    if (bytes) add(bytes[0].length, utf8(bytes[0]), true);
  }
  for (const [mark, percent] of [
    ["%", true],
    ["\\\\", false],
  ] as const) {
    const unit = new RegExp(`^${mark}u([\\da-f]{4})`, "i").exec(text);
    if (unit) add(6, [String.fromCharCode(parseInt(unit[1], 16))], percent);
  }
  for (const [form, base] of [
    [/^&#(\d+)(?!\d)/, 10],
    [/^&#x([\da-f]+)(?![\da-f])/i, 16],
  ] as const) {
    const number = form.exec(text);
    const code = number && parseInt(number[1], base);
    if (code === null || code > 0x10ffff) continue;
    const letters = [String.fromCodePoint(code), ...old(code)];
    add(number![0].length, letters);
    if (text[number![0].length] === ";") add(number![0].length + 1, letters);
  }
  for (const [name, letter] of NAMES)
    if (
      text.slice(1, name.length + 1).toLowerCase() === name &&
      text[0] === "&"
    ) {
      add(name.length + 1, [letter]);
      if (text[name.length + 1] === ";") add(name.length + 2, [letter]);
    }
  const script = /^\\(?:x([\da-f]{2})|u\{([\da-f]+)\})/i.exec(text);
  const code = script && parseInt(script[1] ?? script[2], 16);
  if (code !== null && code <= 0x10ffff)
    add(script![0].length, [String.fromCodePoint(code)]);
  if (text[0] === "\\" && text[1])
    add(2, [
      { t: "\t", n: "\n", v: "\v", f: "\f", r: "\r", b: "\b" }[text[1]] ??
        text[1],
    ]);
  return found;
}

/** 바꿔 적은 것을 어디까지 푸는지에 따라 나오는 모든 글이다. */
function readings(text: string, bytes: boolean, most: number) {
  let at = 0;
  const first = Array.from(text, (letter): Letter => {
    const from = at;
    at += bytes ? Buffer.byteLength(letter) : letter.length;
    return { letter, from, to: at, layer: 0, percent: false };
  });
  const seen = new Map<string, Letter[]>();
  const visit = (letters: Letter[]) => {
    const key = letters
      .map((one) => [one.letter, one.from, one.layer, +one.percent])
      .join("\0");
    if (seen.has(key) || seen.size > most) return;
    seen.set(key, letters);
    const whole = letters.map(({ letter }) => letter).join("");
    letters.forEach(({ letter, from, percent }, index) => {
      if (!"&%\\".includes(letter)) return;
      for (const one of decodings(whole.slice(index))) {
        const used = letters.slice(index, index + one.size);
        const layer = 1 + Math.max(...used.map((each) => each.layer));
        if (layer > LAYERS) continue;
        visit([
          ...letters.slice(0, index),
          {
            // 두 단위 글자는 값에 없으므로 아무 글자 하나로 둔다
            letter: one.letter.length > 1 ? "\ue001" : one.letter,
            from,
            to: used.at(-1)!.to,
            layer,
            percent: percent || one.percent,
          },
          ...letters.slice(index + one.size),
        ]);
      }
    });
  };
  visit(first);
  return seen.size > most ? undefined : [...seen.values()];
}

/**
 * 값이 적힌 자리마다 참이다. 푸는 방법이 most 를 넘게 많은 글이면 비교하지 않게 undefined 다. 글과 값의 글자는 모두 한 단위(BMP)여야 한다.
 */
export function covered(
  value: string,
  text: string,
  { bytes = false, most = 3000 } = {},
): boolean[] | undefined {
  const all = readings(text, bytes, most);
  if (!all) return undefined;
  const blank = new RegExp(`[${BLANK}]`);
  const core = value.replace(new RegExp(`^[${BLANK}]+|[${BLANK}]+$`, "g"), "");
  // 빈칸을 뺀 글자가 너무 적으면 빈칸까지 있어야 한다. 이어진 빈칸은 하나로 센다
  const loose = core.replace(new RegExp(`[${BLANK}]+`, "g"), " ").length >= 4;
  const digits = /^\d+$/.test(loose ? core : value);
  const run = `[${BLANK}+${PERCENT_BLANK}]+`;
  const inside = (loose ? core : value)
    .split(new RegExp(`[${BLANK}]+`))
    .map((word) =>
      Array.from(word, (letter) => {
        const same = [letter, letter.toLowerCase(), letter.toUpperCase()]
          .filter((one) => one.length === 1)
          .concat(letter === "\\" ? ["/"] : []);
        return `[${same.map((one) => "\\u" + one.charCodeAt(0).toString(16).padStart(4, "0")).join("")}]`;
      }).join(digits ? "" : `[${BLANK}]*`),
    )
    .join(run);
  const outer = (there: boolean) => (loose && there ? `(?:${run})?` : "");
  const form = new RegExp(
    `^${outer(blank.test(value[0]))}${inside}${outer(blank.test(value.at(-1)!))}$`,
    "u",
  );
  const size = bytes ? Buffer.byteLength(text) : text.length;
  const marks = Array.from({ length: size }, () => false);
  for (const letters of all) {
    const read = letters
      .map(({ letter, percent }) =>
        percent && blank.test(letter) ? PERCENT_BLANK : letter,
      )
      .join("");
    // 대소문자를 바꾼 꼴은 값의 글자마다 넣었고, 글의 글자를 바꾼 꼴은 여기서 본다
    const folded = [
      read,
      ...["toLowerCase", "toUpperCase"].map((to) =>
        Array.from(read, (one) => {
          const next = one[to as "toLowerCase"]();
          return next.length === 1 ? next : one;
        }).join(""),
      ),
    ];
    for (let from = 0; from < read.length; from++)
      for (let to = from + 1; to <= read.length; to++) {
        if (
          digits &&
          (/(?:\d|\d[.,])$/.test(read.slice(0, from)) ||
            /^(?:\d|[.,]\d)/.test(read.slice(to)))
        )
          continue;
        if (folded.some((one) => form.test(one.slice(from, to))))
          marks.fill(true, letters[from].from, letters[to - 1].to);
      }
  }
  return marks;
}
