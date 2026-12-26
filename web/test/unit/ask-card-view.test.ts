import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType, type ReactNode } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import {
  ASK_CARD_PROBE,
  ASK_CHIPS_PROBE,
  ASK_QUICK_PROBE,
  ASK_ROWS_MULTI_PROBE,
  ASK_ROWS_PROBE,
  specialOutputFor,
} from "../../../test/e2e/fake-hermes/scenario-fixtures.ts";
import { loadScreenModule } from "../node/avatar-sheet.ts";
import {
  byTag,
  byTestId,
  parseMarkup,
  textOf,
  textsOf,
} from "./static-markup.ts";

/**
 * 답 글이 어떤 선택 카드로 그려지는지 실제 부품으로 본다(docs/features/chat/warm-companion/design.md 의 REQ3 부터 REQ5).
 * 고르고 보내기, 크기와 색, 다시 열기는 ask-card.spec.ts 가 본다.
 */

const { AnswerBody } = loadScreenModule<{
  AnswerBody: ComponentType<Record<string, unknown>>;
}>(join(import.meta.dirname, "../../src/components/chat/answer-body.tsx"), {
  // 마크다운 부품은 글을 그대로 낸다. 태그가 글로 새는지는 조각 나누기가 정한다.
  "@fos/shared/components/chat/markdown.tsx": {
    Markdown: ({ children }: { children?: ReactNode }) => children,
  },
  "./answer-links": { answerLinks: {} },
});

/** 가짜 Hermes 가 브라우저 테스트에 주는 것과 같은 답을 그린다. `replies` 는 그 카드의 답함을 찾을 내 글이다. */
function answer(probe: string, replies?: string[]) {
  const body = parseMarkup(
    renderToStaticMarkup(
      createElement(AnswerBody, {
        content: specialOutputFor(probe),
        streaming: false,
        replies,
        onAnswer() {},
      }),
    ),
  );
  const cards = byTestId(body, "ask-card");
  assert.equal(cards.length, 1);
  return { body, card: cards[0]! };
}

const layoutOf = (card: ReturnType<typeof answer>["card"]) =>
  byTestId(card, "ask-options")[0]!.attrs["data-layout"];

test("설명이 있는 선택지는 목록 행이고 이름과 설명을 함께 보인다", () => {
  const { card } = answer(ASK_ROWS_PROBE);
  assert.equal(layoutOf(card), "rows");
  const first = textOf(byTestId(card, "ask-option")[0]);
  assert.match(first, /점심 먹고/);
  assert.match(first, /느긋하게 준비해요/);
});

test("이모지가 모두 있는 하나 고르기는 타일이고 추천을 맨 앞에 골라 두며 보내기 단추가 없다", () => {
  const { card } = answer(ASK_QUICK_PROBE);
  assert.equal(layoutOf(card), "tiles");
  const options = byTestId(card, "ask-option");
  assert.equal(options.length, 3);
  assert.match(textOf(options[0]), /돈가스/);
  assert.match(textOf(options[0]), /추천/);
  assert.deepEqual(
    options.map((option) => option.attrs["aria-pressed"]),
    ["true", "false", "false"],
  );
  assert.deepEqual(
    options.map((option) => byTestId(option, "ask-option-check").length),
    [1, 0, 0],
  );
  assert.equal(byTestId(card, "ask-submit").length, 0);
});

test("여러 개 고르기는 칩이나 목록 행이고 고르기 전에는 0개로 막혀 있다", () => {
  for (const [probe, layout] of [
    [ASK_CHIPS_PROBE, "chips"],
    [ASK_ROWS_MULTI_PROBE, "rows"],
  ] as const) {
    const { card } = answer(probe);
    assert.equal(layoutOf(card), layout);
    const submit = byTestId(card, "ask-submit")[0]!;
    assert.equal(textOf(submit), "다 골랐어요 (0개)");
    assert.ok("disabled" in submit.attrs);
    assert.equal(byTestId(card, "ask-option-check").length, 0);
  }
});

test("질문 둘 카드는 앞 글을 남기고 태그를 글로 내지 않으며 고르기 전에는 보내지 못한다", () => {
  const { body, card } = answer(ASK_CARD_PROBE);
  assert.match(textOf(body), /두 가지만 알려 줘/);
  assert.doesNotMatch(textOf(body), /<question/);
  assert.equal(card.attrs["data-state"], "open");
  assert.ok("disabled" in byTestId(card, "ask-submit")[0]!.attrs);
});

test("답한 카드는 이름과 고른 답 한 줄이고 원래 질문과 누를 것을 그리지 않는다", () => {
  for (const [probe, replies, name, chosen] of [
    [ASK_QUICK_PROBE, ["점심: 김치찌개"], "점심", "김치찌개"],
    [ASK_ROWS_PROBE, ["출발: 저녁에"], "출발", "저녁에"],
    [
      ASK_CARD_PROBE,
      ["식당 이름: 행복담\n먹은 메뉴: 국밥, 만두"],
      "식당 이름, 먹은 메뉴",
      "행복담 / 국밥, 만두",
    ],
  ] as const) {
    const { card } = answer(probe, [...replies]);
    assert.equal(card.attrs["data-state"], "answered");
    assert.equal(textOf(byTestId(card, "ask-answered-name")[0]), name);
    // 접힌 카드에는 이 한 줄뿐이라 원래 질문과 선택지가 없다.
    assert.equal(textOf(card), `${name}선택했어요${chosen}`);
    assert.equal(
      byTestId(card, "ask-answered")[0]!.attrs["aria-expanded"],
      "false",
    );
    assert.deepEqual(byTag(card, "input", "label", "fieldset"), []);
    assert.equal(byTestId(card, "ask-submit").length, 0);
  }
});

test("카드의 답 꼴이 아닌 다음 글이 있으면 고르지 않은 채 열려 있다", () => {
  const { card } = answer(ASK_CARD_PROBE, ["잘 모르겠어"]);
  assert.equal(card.attrs["data-state"], "open");
  const inputs = byTag(card, "input");
  assert.equal(inputs.length, 6);
  assert.ok(inputs.every((input) => !("checked" in input.attrs)));
  assert.equal(textsOf(byTestId(card, "ask-option"))[0], "행복담");
});
