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
  // 흐른 시간이 아니라 이 프로세스가 쓴 CPU 시간을 잰다. 바쁜 runner 에서 다른 일에 밀린 시간은 세지 않는다
  const cost = (unit: string, length: number) => {
    const text = "a1" + unit.repeat(Math.ceil(length / unit.length));
    const before = process.cpuUsage();
    find(values, text, { bytes: true });
    const { user, system } = process.cpuUsage(before);
    return (user + system) / 1000;
  };
  // 되풀이하면 앞뒤를 바꾼 짝은 같은 글이라 한 번만 잰다
  for (const [index, one] of atoms.entries())
    for (const other of atoms.slice(index)) {
      const unit = one + (one === other ? "" : other);
      // 길이를 8배로 늘리면 비례할 때 8배, 제곱이면 64배가 든다. 비례할 때도 쓰레기 수집으로 16배까지 흔들려 그 사이로 가른다.
      // 짧은 시간은 비율이 흔들려 세지 않는다
      const slow = () => {
        const long = cost(unit, 16_000);
        return long > 40 && long > 28 * cost(unit, 2_000);
      };
      assert.ok(!(slow() && slow() && slow() && slow()), JSON.stringify(unit));
    }
});
