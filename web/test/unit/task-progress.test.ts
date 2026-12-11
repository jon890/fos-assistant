import assert from "node:assert/strict";
import { test } from "node:test";
import { safeProgress } from "../../src/lib/task-progress.ts";

/** 카드 진행 줄의 브라우저 대기 칸을 본다(docs/features/browser/browser-single-screen/spec.md 의 REQ6). */

const chat = "0190f5b4-0000-7000-8000-0000000000aa";
const text = "다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요";

test("붙잡힌 브라우저를 기다리는 줄은 까닭 HELD 와 그 대화를 읽고, 대화 번호 모양이 아니면 대화를 비운다", () => {
  assert.deepEqual(
    safeProgress({
      text,
      toolName: null,
      connector: null,
      browserWait: { reason: "HELD", ahead: 0, conversationId: chat },
    })?.browserWait,
    { reason: "HELD", ahead: 0, conversationId: chat },
  );
  assert.equal(
    safeProgress({
      text,
      browserWait: { reason: "HELD", ahead: 0, conversationId: "../admin" },
    })?.browserWait?.conversationId,
    null,
  );
  assert.equal(
    safeProgress({ text, browserWait: { reason: "HELD", ahead: 0 } })
      ?.browserWait?.conversationId,
    null,
  );
});

test("모르는 까닭의 대기 칸은 버리고 줄의 글만 남긴다", () => {
  const progress = safeProgress({
    text,
    browserWait: { reason: "LATER", ahead: 0, conversationId: chat },
  });
  assert.equal(progress?.text, text);
  assert.equal(progress?.browserWait, undefined);
});
