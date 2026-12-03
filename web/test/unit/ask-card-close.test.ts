import assert from "node:assert/strict";
import test from "node:test";
import {
  lastSavedAnswerIndex,
  type VisibleTurn,
} from "../../src/components/chat/visible-turns.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";

function line(id: number | string, role: Turn["role"], interjected = false): VisibleTurn {
  return { turn: { id, role, content: "", senderName: null } as Turn, interjected };
}

test("선택 카드를 닫는 기준은 마지막으로 저장된 정규 비서 답이다", () => {
  const saved = [line(1, "USER"), line(2, "ASSISTANT"), line(3, "USER"), line(4, "ASSISTANT")];
  assert.equal(lastSavedAnswerIndex(saved), 3);
  // 흐르는 답(아직 저장되지 않아 문자열 id)은 저장된 뒤에 센다. 흐르는 동안 앞 줄을 다시 그리지 않는다.
  assert.equal(lastSavedAnswerIndex([...saved, line(5, "USER"), line("assistant-1", "ASSISTANT")]), 3);
  // 끼어든 옮긴 줄은 새 답으로 세지 않는다.
  assert.equal(lastSavedAnswerIndex([...saved, line(5, "ASSISTANT", true)]), 3);
  assert.equal(lastSavedAnswerIndex([line(1, "USER")]), -1);
});
