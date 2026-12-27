import assert from "node:assert/strict";
import { test } from "node:test";
import { find, wanted } from "../../service/act/find-value.ts";
import { covered } from "./value-reference.ts";
import { differences } from "./value-samples.ts";

test("짧은 글을 모든 방법으로 끝까지 푼 기준과 같은 자리를 가린다", () => {
  const { compared, found, wrong } = differences(7, 1500);
  assert.deepEqual(wrong, []);
  // 견줄 것이 거의 없는 표본이면 통과해도 뜻이 없다
  assert.ok(compared > 1000 && found > 500, `${compared} ${found}`);
});

test("바꿔 적은 글자 바로 옆의 숫자 비밀번호는 가리고, 바꿔 적은 숫자나 금액에 이어진 것은 두는 기준이 같다", () => {
  for (const [value, text, expected] of [
    ["1234", "\\u00221234", true],
    ["1234", "%25221234", true],
    ["1234", "\\u00351234", false],
    ["1234 ", "12345", false],
    ["1234 ", "(1234)", true],
    ["1234", "5,1234", false],
    // 앞의 번호가 글자 그대로인지 바꿔 적은 숫자인지 알 수 없으면 가리는 쪽을 고른다
    ["1234", "&#48;1234", true],
    ["1234", "\\u{30}1234", true],
  ] as const) {
    assert.equal(find([wanted(value)], text).length > 0, expected, text);
    assert.equal(covered(value, text)!.includes(true), expected, text);
  }
});

test("어떤 글자가 되풀이돼도 걸리는 시간이 글의 길이에 비례한다", () => {
  const atoms = [
    ...[" ", "*", "1", "0", "+", ",", ";", "&", "%", "\\", "%20", "%25"],
    ...["\u200b", "&nbsp;", "&#32;", "&#49", "&#48", "&#x31", "&am", "\\u{31"],
  ];
  const values = ["1111", "a 1;; b"].map(wanted);
  const time = (unit: string, length: number) => {
    const text = "a1" + unit.repeat(Math.ceil(length / unit.length));
    const at = performance.now();
    find(values, text, { bytes: true });
    return performance.now() - at;
  };
  for (const one of atoms)
    for (const other of atoms) {
      const unit = one + (one === other ? "" : other);
      // 짧은 시간은 비율이 흔들린다. 다른 일에 밀려 느려진 것은 다시 재면 사라진다
      const slow = () => {
        const long = time(unit, 8000);
        return long > 40 && long > 3 * time(unit, 4000);
      };
      assert.ok(!(slow() && slow() && slow() && slow()), JSON.stringify(unit));
    }
});

test("값이 자리마다 맞는 긴 글도 걸리는 시간이 글의 길이에 비례하고 모두 가린다", () => {
  for (const [value, units] of [
    ["aaaaaaaa", ["a", "%61", "%2561", "&#97", "&amp;#97;", "\\\\u0061", "a "]],
    ["a".repeat(64), ["a", "%2561", "&#97"]],
    ["a a a a a", ["a ", "a%20", "a&nbsp;"]],
    ["\\".repeat(8), ["\\", "%5C", "&#92;"]],
  ] as const)
    for (const unit of units) {
      const time = (length: number) => {
        const text = unit.repeat(length / unit.length);
        const at = performance.now();
        const ranges = find([wanted(value)], text, { bytes: true });
        const took = performance.now() - at;
        assert.equal(ranges.length, 1, unit);
        assert.ok(ranges[0][1] - ranges[0][0] > text.length - 8, unit);
        return took;
      };
      const slow = () => {
        const long = time(48_000);
        return long > 40 && long > 3 * time(24_000);
      };
      assert.ok(!(slow() && slow() && slow() && slow()), JSON.stringify(unit));
    }
});
