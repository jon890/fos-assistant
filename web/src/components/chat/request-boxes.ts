import { PART_SEPARATOR, sentBubbles } from "../../lib/sent-bubbles.ts";
import {
  roomResultOf,
  roomTransferOf,
  scheduledStartOf,
} from "../../lib/room.ts";
import type { Turn } from "./message-types";
import type { QueuedItem } from "./queued-bubbles.ts";
import { isSteerTurn } from "./steer.ts";
import type { VisibleTurn } from "./visible-turns.ts";

/**
 * 대화를 부탁마다 상자 하나로 묶는 규칙이다(docs/features/chat/chat/flow.md 의 「부탁 상자」).
 *
 * <p>내가 보낸 말이 상자를 열고, 다음에 내가 보낸 말 전까지가 그 상자다. 앞 부탁을 이어 가는 말인지는 서버가 준 칸으로만 보고, 글의 뜻으로
 * 짐작하지 않는다. 칸이 없으면 새 상자다. 화면은 줄을 상자 요소로 감싸지 않고 줄마다 상자의 어디인지(`BoxPlace`)만 칠한다. 상자가 나뉘거나
 * 합쳐져도 카드가 새로 만들어지지 않는다(rule-61).
 */

/** 줄 하나가 상자의 어디인지다 */
export type BoxPlace = {
  /** 상자를 연 줄의 열쇠다. 같은 상자의 줄은 값이 같다 */
  box: string;
  /** 상자의 첫 줄이다 */
  start: boolean;
  /** 첫 줄이면 머리에 적을 시각이다. 아직 모르면 null 이고, 머리를 두지 않는 상자(답에 붙지 않은 카드만 든 상자)면 없다 */
  sentAt?: string | null;
  /** 상자의 마지막 줄이다 */
  end: boolean;
};

/** 메시지 줄과 그 뒤에 그리는 것의 자리다. 그리지 않는 것은 null 이다 */
export type RequestBoxes = {
  lines: BoxPlace[];
  /** 첨부를 올리는 중인 내 말이다 */
  outgoing: BoxPlace | null;
  /** 기다림 줄, 답에 붙지 않은 카드, 턴 오류 줄이다 */
  tail: BoxPlace | null;
  /** 답이 도는 중 보낸 대기 말풍선이다 */
  queued: BoxPlace | null;
};

/**
 * 대기 말풍선이 상자를 정할 때 보는 값이다. `replyMessageId` 는 답장과 계획 수정도 쓰고, `askMessageId` 는 질문 카드의 답만 쓴다.
 */
type QueuedMark = Pick<QueuedItem, "createdAt" | "replyMessageId"> & {
  text?: string;
  askMessageId?: number | null;
};

type Box = {
  key: string;
  /** 상자 안 메시지의 번호다. 답장이 이 상자를 가리키는지 본다 */
  ids: Set<number>;
  /** 예약 작업이 연 상자다. 그 답이 들어온다 */
  scheduled: boolean;
  /** 예약 작업의 시작 알림까지만 왔다. 이어 저장된 사용자 줄 하나는 내 말이 아니라 그 지시다 */
  awaitsInstruction: boolean;
  /** 결과 메시지처럼 혼자 서는 상자다. 내가 그 상자의 메시지에 답장할 때만 이어진다 */
  alone: boolean;
};

export function requestBoxes({
  visible,
  sending,
  gapAfter,
  outgoing,
  tail,
  queued,
}: {
  visible: readonly VisibleTurn[];
  /** 답이 도는 중이다. 도는 답 앞에 끼어든 결과는 그 부탁의 상자를 끊지 않는다 */
  sending: boolean;
  /** 그 자리 뒤에 받지 않은 기록이 있다. 사이를 모르므로 상자를 끊는다 */
  gapAfter: ReadonlyMap<number, unknown>;
  outgoing: boolean;
  tail: boolean;
  queued: readonly QueuedMark[];
}): RequestBoxes {
  const boxes: Box[] = [];
  const places: BoxPlace[] = [];
  /** 이어지면 지금 상자에, 아니면 새 상자에 놓는다 */
  const put = (
    joins: boolean,
    key: string,
    sentAt: string | null | undefined,
    kind: Partial<Pick<Box, "scheduled" | "alone">> = {},
  ): BoxPlace => {
    const open = boxes.at(-1);
    const joined = joins && open !== undefined;
    if (!joined)
      boxes.push({
        key,
        ids: new Set(),
        scheduled: false,
        awaitsInstruction: false,
        alone: false,
        ...kind,
      });
    else places[places.length - 1].end = false;
    const place: BoxPlace = joined
      ? { box: open.key, start: false, end: true }
      : { box: key, start: true, sentAt, end: true };
    places.push(place);
    return place;
  };
  const running = sending ? runningFrom(visible) : visible.length;
  const lines = visible.map(({ turn, interjected }, index) => {
    const open = gapAfter.has(index - 1) ? undefined : boxes.at(-1);
    const alone = stands(turn) && index < running;
    const place = put(
      open !== undefined && !alone && joinsBox(open, turn),
      String(turn.id),
      sentAtOf(turn),
      { alone, scheduled: opensSchedule(turn) || isScheduledAnswer(turn) },
    );
    const box = boxes[boxes.length - 1];
    if (typeof turn.id === "number") box.ids.add(turn.id);
    // 끼어든 알림 줄은 시작 알림과 지시 사이를 끊지 않는다
    if (!interjected) box.awaitsInstruction = opensSchedule(turn);
    if (turn.role === "USER") box.alone = false;
    return place;
  });
  return {
    lines,
    outgoing: outgoing ? put(false, "outgoing", null) : null,
    tail: tail ? put(boxes.at(-1)?.alone === false, "tail", undefined) : null,
    queued:
      queued.length > 0
        ? put(
            queuedFollows(boxes.at(-1), queued),
            "queued",
            queued[0].createdAt,
          )
        : null,
  };
}

/**
 * 도는 차례를 연 줄 바로 뒤의 자리다. 저장된 결과 메시지는 그 차례의 답 뒤에 놓이므로, 여기부터의 결과는 도는 답과 기다림 줄, 끼워 넣은 글을
 * 상자에서 떼어 내지 않는다. 로그인을 마치고 이어 가는 답은 차례를 여는 줄이 없고 첫 글이 오기 전에는 흐르는 줄도 없으므로, 앞 답이 저장됐는지로
 * 가르지 않는다.
 */
function runningFrom(visible: readonly VisibleTurn[]): number {
  return (
    visible.findLastIndex(
      ({ turn, interjected }) =>
        !interjected && turn.role !== "ASSISTANT" && !isSteerTurn(turn),
    ) + 1
  );
}

/** 이 줄이 열린 상자를 이어 가는가. */
function joinsBox(open: Box, turn: Turn): boolean {
  if (turn.role === "USER") {
    // 이 창이 방금 띄운 줄(임시 번호)은 예약 작업의 지시가 아니다
    if (open.awaitsInstruction && typeof turn.id === "number") return true;
    return isSteerTurn(turn) ? !open.alone : followsBox(open, turn);
  }
  if (opensSchedule(turn)) return false;
  // 예약 작업의 답은 그 예약이 연 상자에만 들어간다
  if (isScheduledAnswer(turn) && !open.scheduled) return false;
  return !open.alone;
}

/**
 * 내 말이 이 상자의 부탁을 이어 가는가. 카드 단추가 만든 글, 서버가 도는 답에 딸린 글로 판단했지만 답이 끝나 넘어온 글, 이 상자의 메시지를 가리킨
 * 글이면 그렇다. 질문 카드의 답은 경계가 맞은 말풍선의 카드 번호로 본다. 합쳐 보낸 글은 답장과 같이 모든 글이 이 상자를 이어야 한다.
 */
function followsBox(open: Box, turn: Turn): boolean {
  return sentBubbles(turn).every(
    (bubble) =>
      // 결과 메시지의 상자는 가리킨 글만 잇는다. 카드와 넘어온 글은 그 앞 부탁의 것이다
      (!open.alone &&
        (bubble.card === true || bubble.line === "CARRIED_OVER")) ||
      pointsInto(open, bubble.replyMessageId ?? turn.reply?.messageId) ||
      pointsInto(open, bubble.askMessageId),
  );
}

/** 대기 말풍선도 저장된 글과 같은 함수로 지금 상자를 잇는지 본다 */
function queuedFollows(
  open: Box | undefined,
  items: readonly QueuedMark[],
): boolean {
  return open !== undefined && followsBox(open, queuedTurn(items));
}

/** 한꺼번에 저장될 대기 글을 합친 사용자 줄로 만든다. 구분자는 `sentBubbles` 와 같다 */
function queuedTurn(items: readonly QueuedMark[]): Turn {
  const texts = items.map((item) => item.text ?? "");
  return {
    id: "queued",
    role: "USER",
    content: texts.join(PART_SEPARATOR),
    senderName: null,
    createdAt: items[0]?.createdAt,
    parts: items.map((item, index) => {
      const text = texts[index] ?? "";
      return {
        pendingId: index,
        length: text.length,
        sentAt: item.createdAt,
        ...(item.replyMessageId != null
          ? { replyMessageId: item.replyMessageId }
          : {}),
        ...(typeof item.askMessageId === "number"
          ? { askMessageId: item.askMessageId }
          : {}),
      };
    }),
  };
}

function pointsInto(
  open: Box | undefined,
  messageId: number | null | undefined,
): boolean {
  return open !== undefined && messageId != null && open.ids.has(messageId);
}

function opensSchedule(turn: Turn): boolean {
  return turn.role === "SYSTEM" && scheduledStartOf(turn.content) !== null;
}

function isScheduledAnswer(turn: Turn): boolean {
  return turn.role === "ASSISTANT" && turn.taskRunId != null;
}

/** 내가 부탁하지 않은 결과를 기본 대화에 남긴 줄이다. 알림 한 줄은 결과가 아니라 지금 상자에 둔다 */
function stands(turn: Turn): boolean {
  return (
    turn.role === "SYSTEM" &&
    (roomResultOf(turn.content) !== null ||
      roomTransferOf(turn.content) !== null)
  );
}

/** 상자 머리에 적을 시각이다. 대기 줄에서 온 글은 차례가 열린 때가 아니라 보낸 때다 */
function sentAtOf(turn: Turn): string | null {
  if (turn.role !== "USER") return turn.createdAt ?? null;
  const shown = sentBubbles(turn).find((bubble) => !bubble.card);
  return shown?.sentAt ?? turn.createdAt ?? null;
}
