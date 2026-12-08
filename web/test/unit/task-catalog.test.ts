import assert from "node:assert/strict";
import test from "node:test";
import {
  putBack,
  resumeDescription,
  safeResumeCards,
  safeSuggestions,
  stopDay,
  suggestionsIn,
  type SuggestionCard,
} from "../../src/lib/task-catalog.ts";
import { shownCategories } from "../../src/lib/use-cases.ts";

// 2026-12-08 10:00 한국 시간
const NOW = Date.parse("2026-12-08T01:00:00Z");

test("멈춘 날 말은 한국 시간 달력으로 오늘, 어제, 그저께, 그 앞은 월과 일이다", () => {
  assert.equal(stopDay("2026-12-08T00:30:00+09:00", NOW), "오늘");
  // UTC 로는 7일이지만 한국 시간으로 8일 새벽이라 오늘이다.
  assert.equal(stopDay("2026-12-07T16:00:00Z", NOW), "오늘");
  assert.equal(stopDay("2026-12-07T23:59:00+09:00", NOW), "어제");
  assert.equal(stopDay("2026-12-06T09:00:00+09:00", NOW), "그저께");
  assert.equal(stopDay("2026-12-02T09:00:00+09:00", NOW), "12월 2일에");
});

test("이어서 하기 설명은 멈춘 자리에 맞는 조사를 붙이고, 자리를 모르면 날만 말한다", () => {
  const card = {
    id: "action:1",
    title: "연말정산 서류 모으기",
    waitingFor: "네이버 로그인",
    stoppedAt: "2026-12-07T20:00:00+09:00",
  };
  assert.equal(
    resumeDescription(card, NOW),
    "네이버 로그인을 기다리다 어제 멈췄어요",
  );
  assert.equal(
    resumeDescription({ ...card, waitingFor: "Gmail 승인" }, NOW),
    "Gmail 승인을 기다리다 어제 멈췄어요",
  );
  assert.equal(
    resumeDescription({ ...card, waitingFor: "메뉴 고르기" }, NOW),
    "메뉴 고르기를 기다리다 어제 멈췄어요",
  );
  assert.equal(
    resumeDescription({ ...card, waitingFor: "" }, NOW),
    "어제 멈췄어요",
  );
});

test("이어서 하기 응답에서 모양이 틀리거나 멈춘 때를 읽지 못하는 카드는 버린다", () => {
  const cards = safeResumeCards({
    cards: [
      {
        id: "action:1",
        title: "일",
        waitingFor: null,
        stoppedAt: "2026-12-07T20:00:00Z",
      },
      { id: "action:2", title: "일", stoppedAt: "어제" },
      { id: "", title: "일", stoppedAt: "2026-12-07T20:00:00Z" },
      "카드",
    ],
  });
  assert.deepEqual(cards, [
    {
      id: "action:1",
      title: "일",
      waitingFor: "",
      stoppedAt: "2026-12-07T20:00:00Z",
    },
  ]);
  assert.deepEqual(safeResumeCards(null), []);
});

test("제안 응답은 READY 에 카드가 있을 때만 카드를 두고, 모르는 상태와 빈 READY 는 NONE 이다", () => {
  const card = {
    id: "a".repeat(32),
    title: "연말정산 서류 모아 드릴게요",
    description: "1월 15일 마감이에요",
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

const suggestion = (id: string, category: string): SuggestionCard => ({
  id,
  title: id,
  description: "",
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
