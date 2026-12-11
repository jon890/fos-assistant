import assert from "node:assert/strict";
import { test } from "node:test";
import { memoryCapturesForAnswer } from "../../src/components/chat/memory-captures-for-answer.ts";
import type { MemoryCapture } from "../../src/lib/memory-capture-api.ts";

test("맡긴 일의 기억은 결과를 받은 답에만 붙고 옛 응답은 기록 실행에 붙는다", () => {
  const legacy: MemoryCapture = {
    id: 1,
    memoryId: 1,
    executionId: 10,
    kind: "PROPOSED",
    status: "PROPOSED",
    title: "좋아하는 과일",
    content: "사과를 좋아해요.",
    alwaysInject: false,
    createdAt: "2026-12-01T12:00:00Z",
  };
  const delegation = { ...legacy, id: 2, answerExecutionId: 20 };

  assert.deepEqual(memoryCapturesForAnswer([legacy, delegation], 10), [legacy]);
  assert.deepEqual(memoryCapturesForAnswer([legacy, delegation], 20), [
    delegation,
  ]);
});
