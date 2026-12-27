import assert from "node:assert/strict";
import test from "node:test";
import {
  putBack,
  safeSuggestions,
  suggestionsIn,
  type SuggestionCard,
} from "../../src/lib/task-catalog.ts";
import { shownCategories } from "../../src/lib/use-cases.ts";

test("제안 응답은 READY 에 카드가 있을 때만 카드를 두고, 모르는 상태와 빈 READY 는 NONE 이다", () => {
  const card = {
    id: "a".repeat(32),
    title: "연말정산 서류 모아 드릴게요",
    description: "1월 15일 마감이에요",
    evidence: "12월 20일 연말정산 안내 메일이 왔어요",
    goal: "메일로 온 연말정산 안내를 보고 서류를 모아 줘",
    steps: ["서류 정하기", " 모으기 ", 3],
    category: "life",
  };
  assert.deepEqual(safeSuggestions({ state: "READY", cards: [card] }), {
    state: "READY",
    cards: [{ ...card, steps: ["서류 정하기", "모으기"] }],
  });
  assert.deepEqual(safeSuggestions({ state: "PREPARING", cards: [card] }), {
    state: "PREPARING",
    cards: [],
  });
  assert.deepEqual(safeSuggestions({ state: "READY", cards: [] }), {
    state: "NONE",
    cards: [],
  });
  assert.deepEqual(safeSuggestions({ state: "LATER" }), {
    state: "NONE",
    cards: [],
  });
});

test("근거가 없거나 빈 옛 제안은 근거를 null 로 읽는다", () => {
  const old = { id: "a", title: "제목", description: "설명", goal: "목표" };
  const read = safeSuggestions({
    state: "READY",
    cards: [old, { ...old, evidence: " " }],
  });
  assert.deepEqual(
    read.cards.map((card) => card.evidence),
    [null, null],
  );
});

const suggestion = (id: string, category: string): SuggestionCard => ({
  id,
  title: id,
  description: "",
  evidence: null,
  goal: id,
  steps: [],
  category,
});

test("범주 칩으로 고른 제안은 그 범주 것만이고, 모르는 범주의 제안은 그 밖으로 고른다", () => {
  const cards = [
    suggestion("a", "shopping"),
    suggestion("b", "life"),
    suggestion("c", "unknown"),
  ];
  assert.deepEqual(
    suggestionsIn(cards, "all").map((card) => card.id),
    ["a", "b", "c"],
  );
  assert.deepEqual(
    suggestionsIn(cards, "shopping").map((card) => card.id),
    ["a"],
  );
  assert.deepEqual(
    suggestionsIn(cards, "other").map((card) => card.id),
    ["c"],
  );
});

test("템플릿이 없는 범주라도 제안 카드가 있으면 칩으로 보인다", () => {
  const cases = { available: [], connectable: [] };
  assert.deepEqual(shownCategories(cases, ["health", "nope"]), [
    "health",
    "other",
  ]);
});

test("되돌린 카드는 숨기기 전 자리에 돌아가고, 이미 있으면 한 번만 둔다", () => {
  const cards = [suggestion("a", "life"), suggestion("c", "life")];
  const back = putBack(cards, suggestion("b", "life"), 1);
  assert.deepEqual(
    back.map((card) => card.id),
    ["a", "b", "c"],
  );
  assert.deepEqual(
    putBack(back, suggestion("b", "life"), 0).map((card) => card.id),
    ["a", "b", "c"],
  );
  assert.deepEqual(
    putBack([], suggestion("b", "life"), 5).map((card) => card.id),
    ["b"],
  );
});
