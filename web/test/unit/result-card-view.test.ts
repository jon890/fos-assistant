import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType, type ReactNode } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import {
  RESULT_FOLDED_PROBE,
  RESULT_LINES_PROBE,
  RESULT_LINK_ATTR,
  RESULT_LINK_NAME,
  RESULT_LINK_PROBE,
  RESULT_LINK_URL,
  RESULT_PHOTO_BROKEN_URL,
  RESULT_PHOTO_PROBE,
  RESULT_PHOTO_URL,
  RESULT_RECEIPT_PROBE,
  RESULT_SHORT_LIST_PROBE,
  specialOutputFor,
} from "../../../test/e2e/fake-hermes/scenario-fixtures.ts";
import { loadScreenModule } from "../node/avatar-sheet.ts";
import {
  byTag,
  byTestId,
  findAll,
  parseMarkup,
  textOf,
  textsOf,
  type Markup,
} from "./static-markup.ts";

/**
 * 답 글이 어떤 결과 카드로 그려지는지 실제 부품으로 본다(docs/features/chat/warm-companion/spec.md REQ7, REQ8).
 * 접고 펼치기, 크기와 색, 사진 받기는 result-card.spec.ts 가 본다.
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

/** 가짜 Hermes 가 브라우저 테스트에 주는 것과 같은 답을 저장된 답으로 그린다. */
function answer(probe: string) {
  const body = parseMarkup(
    renderToStaticMarkup(
      createElement(AnswerBody, {
        content: specialOutputFor(probe),
        streaming: false,
        photoMessage: { conversationId: "c", messageId: 7 },
      }),
    ),
  );
  const cards = byTestId(body, "result-card");
  assert.equal(cards.length, 1);
  return { body, card: cards[0]!, items: byTestId(cards[0]!, "result-item") };
}

const count = (node: Markup, id: string) => byTestId(node, id).length;

test("결제 내역 답은 결론 문장과 합계, 차이가 있는 영수증 카드이고 태그가 글로 새지 않는다", () => {
  const { body, card, items } = answer(RESULT_RECEIPT_PROBE);
  assert.match(textOf(body), /이번 달 올리브영에서 47,800원 썼어요\./);
  assert.doesNotMatch(textOf(body), /<result|<item/);
  assert.equal(card.attrs["data-layout"], "receipt");
  assert.equal(items.length, 3);
  assert.match(textOf(items[0]), /올리브영 강남점/);
  assert.match(textOf(items[0]), /23,400원/);
  assert.equal(textOf(byTestId(card, "result-total")[0]), "47,800원");
  assert.ok(textsOf(byTag(card, "span")).includes("합계"));
  assert.match(textOf(byTestId(card, "result-delta")[0]), /\+12,300원/);
  assert.match(textOf(byTestId(card, "result-delta")[0]), /지난달 대비/);
});

test("값이 있는 항목이 여섯을 넘으면 결론 금액만 보이고 내역은 접혀 초점과 화면 읽기가 닿지 않는다", () => {
  const { card, items } = answer(RESULT_FOLDED_PROBE);
  assert.equal(card.attrs["data-layout"], "folded");
  assert.equal(textOf(byTestId(card, "result-total")[0]), "132,600원");
  const toggle = byTestId(card, "result-toggle")[0]!;
  assert.match(textOf(toggle), /내역 7건/);
  assert.equal(toggle.attrs["aria-expanded"], "false");
  assert.equal(items.length, 7);
  const folded = findAll(
    card,
    ({ attrs }) => attrs.id === toggle.attrs["aria-controls"],
  )[0]!;
  assert.ok("inert" in folded.attrs);
  assert.equal(count(folded, "result-item"), 7);
});

test("내역이 5건이면 접지 않고 합계가 없으면 합계 줄을 두지 않는다", () => {
  const { card, items } = answer(RESULT_SHORT_LIST_PROBE);
  assert.equal(card.attrs["data-layout"], "list");
  assert.equal(items.length, 5);
  assert.equal(count(card, "result-toggle"), 0);
  assert.doesNotMatch(textOf(card), /합계/);
});

test("브리핑 답은 이모지와 한 문장의 줄 목록이고 합계와 접기가 없다", () => {
  const { body, card, items } = answer(RESULT_LINES_PROBE);
  assert.match(textOf(body), /좋은 아침이에요\./);
  assert.equal(card.attrs["data-layout"], "lines");
  assert.equal(items.length, 3);
  for (const text of ["💳", "가계부", "어제 카드 결제가 평소보다 많아"])
    assert.ok(textOf(items[0]).includes(text), text);
  assert.equal(count(card, "result-total"), 0);
  assert.equal(count(card, "result-toggle"), 0);
});

test("항목의 긴 주소는 잘리지 않고 이름이 새 탭으로 여는 링크이며, 웹 주소가 아니면 글로만 보인다", () => {
  const { body, card, items } = answer(RESULT_LINK_PROBE);
  assert.equal(card.attrs["data-layout"], "lines");
  assert.deepEqual(
    byTag(card, "a").map((link) => [
      textOf(link),
      link.attrs.href,
      link.attrs.target,
      link.attrs.rel,
    ]),
    [
      ["써클 발표", RESULT_LINK_ATTR, "_blank", "noopener noreferrer"],
      [RESULT_LINK_NAME, RESULT_LINK_URL, "_blank", "noopener noreferrer"],
    ],
  );
  assert.match(textOf(items[2]), /스크립트 주소/);
  assert.ok(!textOf(body).includes(`](${RESULT_LINK_URL})`));
});

test("사진 칸은 바깥 주소가 아니라 서버 경로를 부르고, 사진이 없는 항목은 이름만 보인다", () => {
  const { items } = answer(RESULT_PHOTO_PROBE);
  assert.deepEqual(
    items.map((item) => byTag(item, "img").map((image) => image.attrs.src)),
    [
      [
        `/api/chat/conversations/c/messages/7/photo?url=${encodeURIComponent(RESULT_PHOTO_URL)}`,
      ],
      [
        `/api/chat/conversations/c/messages/7/photo?url=${encodeURIComponent(RESULT_PHOTO_BROKEN_URL)}`,
      ],
      [],
    ],
  );
  assert.match(textOf(items[2]), /청소기 C/);
});
