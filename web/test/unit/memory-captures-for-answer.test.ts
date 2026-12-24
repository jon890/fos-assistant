import assert from "node:assert/strict";
import { test } from "node:test";
import { memoryCapturesForAnswer } from "../../src/components/chat/memory-captures-for-answer.ts";
import type { MemoryCapture } from "../../src/lib/memory-capture-api.ts";

test("맡긴 일의 기억은 결과를 받은 답에만 붙고 대화가 바로 남긴 기억은 그 답에 붙는다", () => {
  const direct: MemoryCapture = {
    id: 1,
    memoryId: 1,
    executionId: 10,
    answerExecutionId: 10,
    kind: "PROPOSED",
    status: "PROPOSED",
    title: "좋아하는 과일",
    content: "사과를 좋아해요.",
    alwaysInject: false,
    revision: 1,
    createdAt: "2026-12-01T12:00:00Z",
  };
  const delegation = { ...direct, id: 2, answerExecutionId: 20 };

  assert.deepEqual(memoryCapturesForAnswer([direct, delegation], 10), [direct]);
  assert.deepEqual(memoryCapturesForAnswer([direct, delegation], 20), [
    delegation,
  ]);
});
