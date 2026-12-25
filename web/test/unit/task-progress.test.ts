import assert from "node:assert/strict";
import { test } from "node:test";
import { safeProgress } from "../../src/lib/task-progress.ts";

/** 카드 진행 줄의 브라우저 대기 칸을 본다(docs/features/browser/browser-per-subtask/spec.md 의 REQ4). */

const text = "다른 작업들이 브라우저를 모두 쓰는 중이에요 · 앞에 1건";

test("비는 브라우저를 기다리는 줄은 앞에 선 수를 읽고, 수가 아니면 0 으로 본다", () => {
  assert.deepEqual(
    safeProgress({ text, browserWait: { ahead: 1 } })?.browserWait,
    {
      ahead: 1,
    },
  );
  assert.deepEqual(
    safeProgress({ text, browserWait: { ahead: "x" } })?.browserWait,
    { ahead: 0 },
  );
});

test("기다리지 않는 줄은 대기 칸 없이 글만 남긴다", () => {
  const progress = safeProgress({ text, browserWait: null });
  assert.equal(progress?.text, text);
  assert.equal(progress?.browserWait, undefined);
});
