import { askQuoteOf } from "../../lib/ask-state.ts";
import type { ReplyView } from "../../lib/reply.ts";
import type { Turn } from "./message-types";
import { sentBubbles, type QueuedItem } from "./queued-bubbles.ts";
import { isSteerTurn } from "./steer.ts";
import type { VisibleTurn } from "./visible-turns.ts";

/**
 * 선택 카드의 답함과 인용 상자를 정한다(open-ask-cards 설계 「화면」).
 *
 * <p>카드의 답함은 그 답을 가리키는 내 글과 알림 줄을 건너뛴 바로 다음 내 글에서 찾는다(스펙 DECISION8, DECISION14).
 * 가리키는 글은 행의 답장, 합친 행의 나눈 말풍선, 대기 말풍선이다. 인용 상자는 원래 답이 화면에 있으면 그 답 꼴에 맞는 카드의
 * 첫 질문 글을 보이고 누르면 그 카드로 간다(DECISION13).
 */

/**
 * 인용 상자 하나다. `askIndex` 가 있으면 누를 때 원래 답 안의 그 카드로 간다. 원래 답이 아직 화면에 없어 순번을 모르면
 * 원래 답을 받은 뒤 `text`(보낸 답 글)로 다시 찾는다
 */
export type ReplyQuote = {
  view: ReplyView;
  askIndex: number | null;
  text: string;
};

export type AskReplies = {
  /** 답 줄 번호마다 카드의 답함을 찾을 글이다 */
  texts: Map<Turn["id"], string[]>;
  /** 답장으로 보낸 행의 인용 상자다. 원래 답 안의 카드에 맞는 행만 있다 */
  rowQuotes: Map<Turn["id"], ReplyQuote>;
  /** 합친 행의 나눈 말풍선마다 인용 상자다. 가리킨 메시지가 없는 말풍선은 null 이다 */
  bubbleQuotes: Map<Turn["id"], (ReplyQuote | null)[]>;
  /** 대기 번호마다 대기 말풍선의 인용 상자다 */
  queuedQuotes: Map<number, ReplyQuote>;
};

/** 원래 답이 아직 화면에 없을 때 상자에 보이는 글이다 */
export const UNKNOWN_CARD_QUOTE = "지난 선택 카드에 한 답";

export function askReplies(
  visible: readonly VisibleTurn[],
  queued: readonly QueuedItem[],
): AskReplies {
  const byId = new Map<number, Turn>();
  for (const { turn } of visible)
    if (typeof turn.id === "number") byId.set(turn.id, turn);
  const texts = new Map<Turn["id"], string[]>();
  const add = (id: Turn["id"], text: string) => {
    const list = texts.get(id);
    if (list) list.push(text);
    else texts.set(id, [text]);
  };
  const quoteOf = (messageId: number, text: string): ReplyQuote => {
    const original = byId.get(messageId);
    const found =
      original?.role === "ASSISTANT"
        ? askQuoteOf(original.content, text)
        : null;
    return {
      view: {
        messageId,
        role: "ASSISTANT",
        excerpt: found?.question ?? UNKNOWN_CARD_QUOTE,
        available: true,
        images: [],
      },
      askIndex: found?.askIndex ?? null,
      text,
    };
  };
  const rowQuotes = new Map<Turn["id"], ReplyQuote>();
  const bubbleQuotes = new Map<Turn["id"], (ReplyQuote | null)[]>();

  visible.forEach(({ turn }, index) => {
    if (turn.role === "USER" && !isSteerTurn(turn)) {
      if (turn.reply) {
        add(turn.reply.messageId, turn.content);
        const original = byId.get(turn.reply.messageId);
        const found =
          original?.role === "ASSISTANT"
            ? askQuoteOf(original.content, turn.content)
            : null;
        if (found)
          rowQuotes.set(turn.id, {
            view: { ...turn.reply, excerpt: found.question, images: [] },
            askIndex: found.askIndex,
            text: turn.content,
          });
      }
      const bubbles = sentBubbles(turn);
      if (bubbles.some((bubble) => bubble.replyMessageId != null))
        bubbleQuotes.set(
          turn.id,
          bubbles.map((bubble) => {
            if (bubble.replyMessageId == null) return null;
            add(bubble.replyMessageId, bubble.text);
            return quoteOf(bubble.replyMessageId, bubble.text);
          }),
        );
      return;
    }
    if (turn.role !== "ASSISTANT") return;
    // 카드와 내 답 사이에 알림 줄(맡긴 결과 도착 같은 것)이 끼어도 답을 되찾게 알림 줄은 건너뛴다.
    const next = visible
      .slice(index + 1)
      .find((line) => line.turn.role !== "SYSTEM")?.turn;
    if (next?.role !== "USER" || isSteerTurn(next) || next.reply) return;
    for (const bubble of sentBubbles(next))
      if (bubble.replyMessageId == null) add(turn.id, bubble.text);
  });

  const queuedQuotes = new Map<number, ReplyQuote>();
  for (const item of queued) {
    if (item.replyMessageId == null) continue;
    add(item.replyMessageId, item.text);
    queuedQuotes.set(item.id, quoteOf(item.replyMessageId, item.text));
  }
  return { texts, rowQuotes, bubbleQuotes, queuedQuotes };
}
