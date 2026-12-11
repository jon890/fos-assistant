import assert from "node:assert/strict";
import test from "node:test";
import {
  ASK_OPEN_MS,
  askCardState,
  askDeadline,
  askQuoteOf,
  answeredFrom,
} from "../../src/lib/ask-state.ts";
import { parseAsk } from "../../src/lib/ask.ts";
import { noteServerDate, serverNow } from "../../src/lib/server-clock.ts";
import { activeAskAnswer } from "../../src/lib/todo.ts";
import {
  askReplies,
  UNKNOWN_CARD_QUOTE,
} from "../../src/components/chat/ask-replies.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";
import type { VisibleTurn } from "../../src/components/chat/visible-turns.ts";

const STORE = [
  "<ask>",
  '<question header="가게">어디서 살까요?</question>',
  "<option>마트</option>",
  "<option>시장</option>",
  "</ask>",
].join("\n");
const TRIP = [
  "<ask>",
  '<question header="날짜">언제 갈까요?</question>',
  "<option>토요일</option>",
  "<option>일요일</option>",
  "</ask>",
].join("\n");

function line(
  id: Turn["id"],
  role: Turn["role"],
  extra: Partial<Turn> = {},
): VisibleTurn {
  return {
    turn: {
      id,
      role,
      content: `${role}-${id}`,
      senderName: null,
      ...extra,
    } as Turn,
  };
}

test("카드는 답이 저장된 때부터 하루 동안 열리고 저장 시각을 모르면 기한이 없다", () => {
  assert.equal(
    askDeadline("2026-12-03T00:00:00Z"),
    Date.parse("2026-12-03T00:00:00Z") + ASK_OPEN_MS,
  );
  assert.equal(ASK_OPEN_MS, 24 * 60 * 60 * 1000);
  assert.equal(askDeadline(undefined), null);
  assert.equal(askDeadline("어제"), null);
});

test("카드 상태는 답함, 읽기 전용, 닫힘, 열림 순으로 정한다", () => {
  const answered = [["마트"]];
  assert.equal(
    askCardState({ answerable: true, expired: true, answered }),
    "answered",
  );
  assert.equal(
    askCardState({ answerable: false, expired: true, answered: null }),
    "readonly",
  );
  assert.equal(
    askCardState({ answerable: true, expired: true, answered: null }),
    "closed",
  );
  assert.equal(
    askCardState({ answerable: true, expired: false, answered: null }),
    "open",
  );
});

test("답함은 글 가운데 처음으로 카드의 답 꼴인 것에서 되찾는다", () => {
  const ask = parseAsk(STORE)!;
  assert.deepEqual(answeredFrom(ask, ["아무 말", "가게: 시장"]), [["시장"]]);
  assert.equal(answeredFrom(ask, ["날짜: 토요일"]), null);
});

test("인용 상자는 답 꼴이 맞는 카드의 첫 질문 글과 그 카드의 순번이다", () => {
  const answer = `두 가지를 물을게요.\n${STORE}\n그리고\n${TRIP}`;
  assert.deepEqual(askQuoteOf(answer, "날짜: 일요일"), {
    question: "언제 갈까요?",
    askIndex: 1,
  });
  assert.deepEqual(askQuoteOf(answer, "가게: 마트"), {
    question: "어디서 살까요?",
    askIndex: 0,
  });
  assert.equal(askQuoteOf(answer, "다른 말"), null);
});

test("서버 시각은 응답의 Date 머리와 기기 시각의 차이로 잰다", () => {
  const device = Date.now();
  noteServerDate(new Date(device + 60 * 60 * 1000).toUTCString(), device);
  assert.ok(Math.abs(serverNow() - (Date.now() + 60 * 60 * 1000)) < 2000);
  noteServerDate("깨진 값", device);
  assert.ok(Math.abs(serverNow() - (Date.now() + 60 * 60 * 1000)) < 2000);
  noteServerDate(new Date(device).toUTCString(), device);
});

test("답함을 찾을 글은 그 답을 가리킨 행과 나눈 말풍선, 대기 말풍선, 바로 다음 글이다", () => {
  const visible = [
    line(1, "USER"),
    line(2, "ASSISTANT", { content: `장보기\n${STORE}` }),
    line(3, "USER", { content: "다른 일" }),
    line(4, "ASSISTANT", { content: `여행\n${TRIP}` }),
    line(5, "SYSTEM"),
    line(6, "USER", {
      content: "가게: 마트\n\n우산",
      parts: [
        {
          pendingId: 10,
          length: 6,
          sentAt: "2026-12-03T00:00:00Z",
          replyMessageId: 2,
        },
        { pendingId: 11, length: 2, sentAt: "2026-12-03T00:00:01Z" },
      ],
    }),
    line(7, "ASSISTANT"),
    line(8, "USER", {
      content: "날짜: 토요일",
      reply: {
        messageId: 4,
        role: "ASSISTANT",
        excerpt: "여행",
        available: true,
        images: [],
      },
    }),
  ];
  const replies = askReplies(visible, [
    {
      id: 20,
      text: "가게: 시장",
      createdAt: "2026-12-03T00:00:02Z",
      read: false,
      replyMessageId: 99,
    },
  ]);
  assert.deepEqual(replies.texts.get(2), ["다른 일", "가게: 마트"]);
  // 바로 다음 내 글(알림 줄 건너뜀)은 가리킨 글이 아닌 말풍선만 본다.
  assert.deepEqual(replies.texts.get(4), ["우산", "날짜: 토요일"]);
  assert.deepEqual(
    replies.bubbleQuotes.get(6)?.map((quote) => quote?.view.excerpt ?? null),
    ["어디서 살까요?", null],
  );
  assert.equal(replies.bubbleQuotes.get(6)?.[0]?.askIndex, 0);
  assert.equal(replies.rowQuotes.get(8)?.view.excerpt, "언제 갈까요?");
  assert.deepEqual(replies.rowQuotes.get(8)?.view.images, []);
  // 원래 답이 화면에 없으면 대신 글을 보이고 카드 순번이 없다.
  assert.equal(replies.queuedQuotes.get(20)?.view.excerpt, UNKNOWN_CARD_QUOTE);
  assert.equal(replies.queuedQuotes.get(20)?.askIndex, null);
  assert.deepEqual(replies.texts.get(99), ["가게: 시장"]);
});

test("위 막대와 패널의 마지막 카드는 그 답의 저장 시각을 함께 낸다", () => {
  const found = activeAskAnswer(
    [
      { id: 1, role: "USER", content: "질문" },
      {
        id: 2,
        role: "ASSISTANT",
        content: STORE,
        createdAt: "2026-12-03T00:00:00Z",
      },
    ],
    {},
    false,
  );
  assert.equal(found?.createdAt, "2026-12-03T00:00:00Z");
  assert.equal(found?.ask.questions[0].header, "가게");
});
