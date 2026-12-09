import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { parseResult } from "../../src/lib/result-block.ts";

/**
 * 결과 블록을 화면(`parseResult`)과 서버(backend `AnswerBlocks.parseResult`)가 같은 사례 표로 읽는지 본다.
 * 서버는 같은 규칙으로 아침 브리핑의 멈춘 일 줄을 고치므로, 두 쪽이 다르게 읽으면 서버가 둔 줄이 화면에서 코드 블록이 된다.
 */
type Item = {
  label: string;
  note: string | null;
  value: string | null;
  href: string | null;
};
type Expected = {
  title: string;
  total: string | null;
  delta: string | null;
  since: string | null;
  items: Item[];
};
type Case = { name: string; raw: string; expected: Expected | null };

const cases = (
  JSON.parse(
    readFileSync(
      new URL("../../../test/fixtures/result-block.json", import.meta.url),
      "utf8",
    ),
  ) as { cases: Case[] }
).cases;

test("결과 블록 해석이 서버와 함께 읽는 사례 표와 같다", () => {
  assert.ok(cases.length > 0);
  for (const row of cases) {
    const parsed = parseResult(row.raw);
    const actual = parsed && {
      title: parsed.title,
      total: parsed.total,
      delta: parsed.delta,
      since: parsed.since,
      items: parsed.items.map(({ label, note, value, href }) => ({
        label,
        note,
        value,
        href,
      })),
    };
    assert.deepEqual(actual, row.expected, row.name);
  }
});
