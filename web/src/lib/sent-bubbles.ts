/**
 * 저장한 사용자 행을 보낸 대로 말풍선으로 나누는 순수 함수다. 화면과 「다시 맡기기」 가 함께 쓴다.
 * Node 테스트가 읽는 런타임 모듈이다(rule-59).
 */
import type { Turn } from "@/components/chat/message-types";

/** 행 말풍선 하나다. `pendingId` 는 경계로 나눈 말풍선에만 있다 */
export type SentBubble = {
  text: string;
  sentAt: string | undefined;
  pendingId?: number;
  /** 그 글이 가리킨 메시지 번호다. 경계로 나눈 말풍선에만 있다 */
  replyMessageId?: number | null;
  /** 질문 카드의 답이면 그 카드가 든 답의 번호다. 경계가 본문과 맞을 때만 담는다 */
  askMessageId?: number;
  /** 답 중 글 판단을 거쳐 이 차례로 온 글의 한 줄이다(mid-turn-message 설계 「다음 차례의 질문 행 조각」) */
  line?: SentPartLine | null;
  /** 카드 단추가 만든 이어 가기 글이라 그리지 않는다 */
  card?: boolean;
  /** 사람이 쓰지 않고 단추가 넣은 글이다. 여기 든 스킬 이름은 적용되지 않는다 */
  pressed?: boolean;
  /** 질문 카드의 답이다. 메시지의 맨 앞일 때 첫 글자의 스킬만 적용된다 */
  cardAnswer?: boolean;
};

/** 질문 행 조각의 판단 한 줄 값이다. 계약 `SentPart.line` 과 같다 */
export type SentPartLine = "CARRIED_OVER" | "STOPPED";

/** 경계 사이의 구분자다. 서버의 `PendingMessages.SEPARATOR` 와 같다 */
export const PART_SEPARATOR = "\n\n";

/**
 * 사용자 행을 보낸 대로 말풍선 여럿으로 나눈다. 경계가 없거나 본문과 맞지 않으면 말풍선 하나다.
 *
 * <p>길이는 UTF-16 단위라 `string.length` 로 자른다. 각 말풍선의 시각은 보낸 시각이다(스펙 DECISION20).
 */
export function sentBubbles(turn: Turn): SentBubble[] {
  const whole = [{ text: turn.content, sentAt: turn.createdAt }];
  const parts = turn.parts;
  if (!parts || parts.length === 0) return whole;
  const bubbles: SentBubble[] = [];
  let offset = 0;
  for (const [index, part] of parts.entries()) {
    if (!Number.isInteger(part.length) || part.length < 0) return whole;
    if (index > 0) {
      if (
        turn.content.slice(offset, offset + PART_SEPARATOR.length) !==
        PART_SEPARATOR
      )
        return whole;
      offset += PART_SEPARATOR.length;
    }
    const text = turn.content.slice(offset, offset + part.length);
    if (text.length !== part.length) return whole;
    bubbles.push({
      text,
      sentAt: part.sentAt,
      pendingId: part.pendingId,
      ...(part.replyMessageId != null
        ? { replyMessageId: part.replyMessageId }
        : {}),
      ...(typeof part.askMessageId === "number"
        ? { askMessageId: part.askMessageId }
        : {}),
      ...(part.line != null ? { line: part.line } : {}),
      ...(part.card ? { card: true } : {}),
      ...(part.card ||
      part.button ||
      (part.resume && part.resume.direction !== true)
        ? { pressed: true }
        : {}),
      ...(part.cardAnswer ? { cardAnswer: true } : {}),
    });
    offset += part.length;
  }
  return offset === turn.content.length ? bubbles : whole;
}

/**
 * 카드 단추가 만든 이어 가기 글만 담긴 사용자 행이다. 사람이 쓴 말이 아니라 그리지 않는다. 글이 아니라 서버에 남긴 조각의 표시로 알아본다.
 */
export function isCardOnly(turn: Turn): boolean {
  return (
    turn.role === "USER" && sentBubbles(turn).every((bubble) => bubble.card)
  );
}
