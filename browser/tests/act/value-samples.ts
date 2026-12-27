// find-value.ts 와 기준 구현을 비교할 무작위 값과 글을 만든다. 숫자뿐인 값, 앞뒤 빈칸, 표기 바로 옆의 값, 겹친 표기를 섞는다.

import { find, wanted } from "../../service/act/find-value.ts";
import { covered } from "./value-reference.ts";

const VALUES = [
  ...["1234", "1234 ", " 1234", "12 34", "0022", "123 ", "5,12"],
  ...["a&b1", 'x"%2', "a\\b1", "a b1", " ab+1", "%22a", "&#34", "é1 b", "k;;1"],
];
const NEAR = [
  ...["", "", " ", "5", "0", ",", ".", ";", "x", "+", "%", "&", "\\", "한"],
  ...["%22", "%35", "%2522", "&#34;", "&#34", "&#x35;", "&quot;", "&nbsp;"],
  ...["\\u0022", "\\x22", '\\"', "\\n", "\\u0035", "&#50", "%2C", "5&#44;"],
];

/** 글자 사이에 끼우는 빈칸이다. 화면이 벌려 보인 것과 글자로 보이는 것이 섞여 있다. */
const GAPS = [" ", "%20", "+", "&nbsp;", "\u200b"];

function ways(letter: string) {
  const code = letter.charCodeAt(0);
  const hex = code.toString(16);
  const percent = [...Buffer.from(letter)]
    .map((byte) => "%" + byte.toString(16).padStart(2, "0"))
    .join("");
  return [
    ...[letter, letter, letter, letter, letter, letter],
    ...[percent, percent.toUpperCase(), percent.replaceAll("%", "%25")],
    ...[`&#${code};`, `&#${code}`, `&#x${hex};`, `&#0${code};`],
    ...["\\u" + hex.padStart(4, "0"), `\\u{${hex}}`, "\\" + letter],
    ...[`&amp;#${code};`, "\\\\u" + hex.padStart(4, "0")],
  ];
}

/** 답이 다른 표본이다. compared 는 비교한 수, found 는 그 가운데 값이 있던 수다. */
export function differences(from: number, count: number) {
  // 같은 시작값이면 같은 표본이 나오는 작은 난수다
  let seed = from;
  const roll = (size: number) => (seed = (seed * 48271) % 2147483647) % size;
  const pick = <T>(all: T[]) => all[roll(all.length)];
  const wrong: string[] = [];
  let compared = 0;
  let found = 0;
  for (let turn = 0; turn < count; turn++) {
    const value = pick(VALUES);
    const plain = roll(3) === 0;
    const body = Array.from(value, (each) => {
      const gap = roll(12) === 0 ? pick(GAPS) : "";
      if (roll(12) === 0) return gap + pick(NEAR);
      return gap + (plain ? each : pick(ways(each)));
    }).join("");
    const text = pick(NEAR) + pick(NEAR) + body + pick(NEAR) + pick(NEAR);
    const bytes = roll(2) === 0;
    const marks = covered(value, text, { bytes, most: 400 });
    if (!marks) continue;
    compared++;
    if (marks.includes(true)) found++;
    const given = bytes ? Buffer.from(text).toString("latin1") : text;
    const mine = marks.map(() => false);
    for (const [at, to] of find([wanted(value)], given, { bytes }))
      mine.fill(true, at, to);
    if (mine.join() !== marks.join())
      wrong.push(
        JSON.stringify({
          value,
          text,
          bytes,
          answer: mine.map(Number).join(""),
          reference: marks.map(Number).join(""),
        }),
      );
  }
  return { compared, found, wrong };
}
