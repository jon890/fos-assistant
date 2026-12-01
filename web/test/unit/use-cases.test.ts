import assert from "node:assert/strict";
import test from "node:test";
import { safeUseCases, caseKey } from "../../src/lib/use-cases.ts";

test("모양이 틀린 카드와 연결할 플러그인이 없는 아래 카드는 버린다", () => {
  const parsed = safeUseCases({
    available: [
      {
        connectorId: null,
        connectorTitle: null,
        id: "plan-day",
        title: "오늘 할 일 정리",
        prompt: "오늘 할 일을 정리해 줘",
        description: null,
      },
      { id: "broken", title: "", prompt: "글" },
    ],
    connectable: [
      {
        connectorId: "12",
        connectorTitle: "Gmail",
        id: "inbox",
        title: "받은 메일 정리",
        prompt: "이번 주 받은 메일을 정리해 줘",
      },
      { connectorId: null, id: "x", title: "제목", prompt: "글" },
    ],
  });
  assert.deepEqual(
    parsed.available.map((card) => card.id),
    ["plan-day"],
  );
  assert.deepEqual(
    parsed.connectable.map((card) => [card.connectorId, card.description]),
    [["12", null]],
  );
});

test("응답이 비었거나 객체가 아니면 두 묶음이 비어 있다", () => {
  assert.deepEqual(safeUseCases(null), { available: [], connectable: [] });
  assert.deepEqual(safeUseCases([]), { available: [], connectable: [] });
});

test("열쇠는 플러그인과 사례 번호를 함께 쓴다", () => {
  const card = {
    connectorId: null,
    connectorTitle: null,
    id: "plan-day",
    title: "t",
    prompt: "p",
    description: null,
  };
  assert.equal(caseKey(card), "general:plan-day");
  assert.equal(caseKey({ ...card, connectorId: "3" }), "3:plan-day");
});
