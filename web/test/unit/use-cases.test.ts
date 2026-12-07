import assert from "node:assert/strict";
import test from "node:test";
import {
  ALL_CATEGORIES,
  caseKey,
  categoryOf,
  iconOf,
  inCategory,
  safeUseCases,
  shownCategories,
  startText,
  type UseCaseCard,
} from "../../src/lib/use-cases.ts";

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
  const card = sample("plan-day", null, null);
  assert.equal(caseKey(card), "general:plan-day");
  assert.equal(caseKey({ ...card, connectorId: "3" }), "3:plan-day");
});

function sample(
  id: string,
  category: string | null,
  icon: string | null,
  connectorId: string | null = null,
): UseCaseCard {
  return {
    connectorId,
    connectorTitle: connectorId === null ? null : "플러그인",
    id,
    title: "t",
    prompt: "p",
    description: null,
    category,
    icon,
    steps: [],
  };
}

test("범주와 아이콘 칸을 읽고, 없거나 문자열이 아니면 null 이다", () => {
  const parsed = safeUseCases({
    available: [
      { id: "a", title: "t", prompt: "p", category: "mail", icon: "inbox" },
      { id: "b", title: "t", prompt: "p", category: 3, icon: "" },
    ],
  });
  assert.deepEqual(
    parsed.available.map((card) => [card.category, card.icon]),
    [
      ["mail", "inbox"],
      [null, null],
    ],
  );
});

test("모르는 범주는 「그 밖」, 모르는 아이콘은 기본 아이콘(null)으로 읽는다", () => {
  assert.equal(categoryOf(sample("a", "money", null)), "money");
  assert.equal(categoryOf(sample("a", "future-kind", null)), "other");
  assert.equal(categoryOf(sample("a", null, null)), "other");
  assert.equal(iconOf(sample("a", null, "cloud-sun")), "cloud-sun");
  assert.equal(iconOf(sample("a", null, "rocket")), null);
  assert.equal(iconOf(sample("a", null, null)), null);
});

test("칩은 카드가 있는 범주만 정한 순서대로, 거르기는 두 묶음에 함께 쓴다", () => {
  const cases = {
    available: [
      sample("weather", "daily", "cloud-sun"),
      sample("odd", "unknown", null),
      sample("reply", "mail", "inbox", "1"),
    ],
    connectable: [sample("stock", "money", "trending-up", "2")],
  };
  assert.deepEqual(shownCategories(cases), ["daily", "mail", "money", "other"]);
  assert.equal(inCategory(cases, ALL_CATEGORIES), cases);
  const money = inCategory(cases, "money");
  assert.deepEqual(money.available, []);
  assert.deepEqual(
    money.connectable.map((card) => card.id),
    ["stock"],
  );
  assert.deepEqual(
    inCategory(cases, "other").available.map((card) => card.id),
    ["odd"],
  );
});

test("단계 칸은 문자열만 앞뒤 빈칸을 빼고 읽고, 없거나 배열이 아니면 빈 목록이다", () => {
  const parsed = safeUseCases({
    available: [
      {
        id: "a",
        title: "t",
        prompt: "p",
        steps: [" 물건과 예산 정하기 ", "", 3, "찾고 비교하기"],
      },
      { id: "b", title: "t", prompt: "p" },
      { id: "c", title: "t", prompt: "p", steps: "한 단계" },
    ],
  });
  assert.deepEqual(
    parsed.available.map((card) => card.steps),
    [["물건과 예산 정하기", "찾고 비교하기"], [], []],
  );
});

test("시작 글은 목표 글 아래 「이렇게 해 줘」 와 번호 단계를 붙이고, 단계가 없으면 목표 글만이다", () => {
  assert.equal(
    startText("네이버 쇼핑에서 살 물건을 찾아 비교해 줘", [
      "물건과 예산 정하기",
      "찾고 비교하기",
      "고를 만한 세 개 알려 드리기",
    ]),
    "네이버 쇼핑에서 살 물건을 찾아 비교해 줘\n\n이렇게 해 줘\n1) 물건과 예산 정하기\n2) 찾고 비교하기\n3) 고를 만한 세 개 알려 드리기",
  );
  assert.equal(startText("오늘 할 일 정리해 줘", []), "오늘 할 일 정리해 줘");
});
