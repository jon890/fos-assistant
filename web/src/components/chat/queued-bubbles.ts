import {
  isQueuedBubbleItem,
  type PendingJudgment,
  type PendingMessage,
  type PendingQueue,
} from "../../lib/pending-messages.ts";
import type { MessagePage, PageCursor } from "../../lib/message-pages.ts";
import type { Turn } from "./message-types";
import { isSteerTurn } from "./steer.ts";

/**
 * 답이 도는 중 보낸 글을 대화 맨 아래 대기 말풍선으로 그리고, 차례가 열리면 행 말풍선으로 바꾸는 규칙이다(instant-bubble 설계 「화면」).
 *
 * <p>대기 말풍선은 화면이 아는 대기 글(`QueuedItem`)이다. 대기 줄 읽기, 사건, 대기 저장 응답의 `added` 로 알게 되고, 그 대기 번호가 화면의
 * 행 `parts` 에 나타나거나 이 창의 취소가 성공했을 때만 사라진다. 대기 줄에서 빠진 것만으로는 지우지 않고 확인 읽기로 행이 있는지 본다.
 * 화면이 사건을 미루거나 다시 붙을 때 이력을 읽지 않는 길이 있어, 사건 순서에 기대면 말풍선이 잠깐 사라진다.
 */

/** 화면이 아는 대기 글 하나다. `read` 는 확인 읽기로 행이 있다고 알았지만 아직 그 행을 화면에 넣지 않은 글이다 */
export type QueuedItem = {
  id: number;
  text: string;
  createdAt: string;
  read: boolean;
  /** 지난 선택 카드에 한 답이면 그 카드가 든 답의 번호다(open-ask-cards 설계) */
  replyMessageId?: number | null;
  /** 답 중 글 판단 상태다. 마지막으로 본 대기 줄의 값이다(mid-turn-message 설계 「대기 글의 판단 상태」) */
  judgment?: PendingJudgment | null;
  /** 도는 답에 넣는 응답을 기다리는 중이다 */
  steering?: boolean;
};

/** 대기 말풍선과 행 말풍선의 React key 다. 보통 보내기가 띄우는 말풍선의 `pending-` 접두어와 겹치지 않는다 */
export function queuedKey(pendingId: number): string {
  return `queued-${pendingId}`;
}

/** 받은 대기 글을 번호 순서로 더한다. 이미 아는 글과 steer 상자가 그리는 글은 더하지 않는다 */
export function learn(
  items: QueuedItem[],
  incoming: (PendingMessage | null | undefined)[],
): QueuedItem[] {
  const known = new Set(items.map((item) => item.id));
  const added = incoming.filter(
    (item): item is PendingMessage =>
      item != null && isQueuedBubbleItem(item) && !known.has(item.id),
  );
  if (added.length === 0) return items;
  const unique = new Map<number, QueuedItem>();
  for (const item of added)
    unique.set(item.id, {
      id: item.id,
      text: item.text,
      createdAt: item.createdAt,
      read: false,
      ...(item.replyMessageId != null
        ? { replyMessageId: item.replyMessageId }
        : {}),
      ...stateOf(item),
    });
  return [...items, ...unique.values()].sort((a, b) => a.id - b.id);
}

function stateOf(
  item: PendingMessage,
): Pick<QueuedItem, "judgment" | "steering"> {
  return {
    ...(item.judgment != null ? { judgment: item.judgment } : {}),
    ...(item.steering === true ? { steering: true } : {}),
  };
}

/**
 * 화면이 아는 대기 글에 지금 대기 줄의 판단 상태를 입힌다. 판단 상태는 판단이 끝나거나 「지금 반영」 을 누를 때마다 바뀐다.
 * 대기 줄에서 이미 빠진 글은 마지막으로 본 상태 그대로 둔다. 행이나 확인 읽기가 그 말풍선을 정리할 때까지 한 줄이 흔들리지 않는다.
 */
export function withLiveState(
  items: QueuedItem[],
  queue: PendingQueue,
): QueuedItem[] {
  if (items.length === 0) return items;
  const live = new Map(queue.items.map((item) => [item.id, item]));
  return items.map((item) => {
    const current = live.get(item.id);
    if (!current) return item;
    const next: QueuedItem = { ...item, ...stateOf(current) };
    if (current.judgment == null) delete next.judgment;
    if (current.steering !== true) delete next.steering;
    return next;
  });
}

/** 대기 말풍선 아래 판단 한 줄의 종류다. 화면 글은 `QUEUED_LINE_TEXT` 가 갖는다 */
export type QueuedLine = "CHECKING" | "LATER" | "CARRY" | "STOPPED";

export const QUEUED_LINE_TEXT: Record<QueuedLine, string> = {
  CHECKING: "확인하는 중",
  LATER: "답이 끝나면 할게요",
  CARRY: "답이 끝나서 이어서 할게요",
  STOPPED: "멈췄어요",
};

/**
 * 그 대기 글 아래 판단 한 줄이다(mid-turn-message 설계 「대기 글의 판단 상태」 표). 판단하지 않은 글은 null 이고, 그런 글끼리는
 * 지금처럼 마지막 하나에만 「답이 끝나면 읽어요」 가 붙는다.
 *
 * <p>멈춘 줄의 `LATER` 는 넣을 답이 없으므로 판단하지 않은 글처럼 「멈춰 뒀어요」 쪽으로 둔다.
 */
export function queuedLine(
  item: Pick<QueuedItem, "judgment" | "steering">,
  held: boolean,
): QueuedLine | null {
  if (item.steering === true) return "CHECKING";
  switch (item.judgment) {
    case "JUDGING":
      return "CHECKING";
    case "LATER":
      return held ? null : "LATER";
    case "CARRY":
      return "CARRY";
    case "STOPPING":
    case "STOPPING_THEN_SEND":
    case "SEND_FIRST":
      return "STOPPED";
    default:
      return null;
  }
}

/** 보내기를 취소할 수 있는 글이다. 판단 중, 도는 답에 넣는 중, 멈추는 중인 글은 서버도 거절한다(스펙 DECISION13) */
export function cancellable(
  item: Pick<QueuedItem, "judgment" | "steering">,
): boolean {
  return !(
    item.steering === true ||
    item.judgment === "JUDGING" ||
    item.judgment === "STOPPING" ||
    item.judgment === "STOPPING_THEN_SEND"
  );
}

/** 화면의 행 `parts` 에 있는 대기 번호다. 이 번호의 글은 이미 행 말풍선으로 보인다 */
export function rowPendingIds(turns: Turn[]): Set<number> {
  const ids = new Set<number>();
  for (const turn of turns)
    for (const part of turn.parts ?? []) ids.add(part.pendingId);
  return ids;
}

/** 그릴 대기 말풍선이다. 행 말풍선으로 보이는 글은 뺀다. 두 읽기 사이에 차례가 열려도 같은 글이 두 번 보이지 않는다 */
export function visibleQueued(
  items: QueuedItem[],
  rowIds: Set<number>,
): QueuedItem[] {
  return items.filter((item) => !rowIds.has(item.id));
}

/** 서버 대기 줄에서 빠졌지만 화면의 행에도 없는 글이다. 확인 읽기로 행이 있는지 본다 */
export function missingFrom(
  items: QueuedItem[],
  serverIds: Set<number>,
  rowIds: Set<number>,
): number[] {
  return items
    .filter(
      (item) => !item.read && !serverIds.has(item.id) && !rowIds.has(item.id),
    )
    .map((item) => item.id);
}

/** 행 말풍선 하나다. `pendingId` 는 경계로 나눈 말풍선에만 있다 */
export type SentBubble = {
  text: string;
  sentAt: string | undefined;
  pendingId?: number;
  /** 그 글이 가리킨 메시지 번호다. 경계로 나눈 말풍선에만 있다 */
  replyMessageId?: number | null;
  /** 답 중 글 판단을 거쳐 이 차례로 온 글의 한 줄이다(mid-turn-message 설계 「다음 차례의 질문 행 조각」) */
  line?: SentPartLine | null;
  /** 카드 단추가 만든 이어 가기 글이라 그리지 않는다 */
  card?: boolean;
};

/** 질문 행 조각의 판단 한 줄 값이다. 계약 `SentPart.line` 과 같다 */
export type SentPartLine = "CARRIED_OVER" | "STOPPED";

/** 조각의 한 줄 화면 글이다. 모르는 값이면 한 줄을 그리지 않는다 */
export function partLineText(line: string | null | undefined): string | null {
  if (line === "CARRIED_OVER") return QUEUED_LINE_TEXT.CARRY;
  if (line === "STOPPED") return QUEUED_LINE_TEXT.STOPPED;
  return null;
}

/** 경계 사이의 구분자다. 서버의 `PendingMessages.SEPARATOR` 와 같다 */
const SEPARATOR = "\n\n";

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
      if (turn.content.slice(offset, offset + SEPARATOR.length) !== SEPARATOR)
        return whole;
      offset += SEPARATOR.length;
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
      ...(part.line != null ? { line: part.line } : {}),
      ...(part.card ? { card: true } : {}),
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

/** 한 번의 확인 읽기가 넘길 수 있는 페이지 수다. 다시 붙기 전에 쌓인 줄이 이보다 많을 일은 없다 */
const MAX_CONFIRM_PAGES = 20;

/**
 * 그 대기 번호를 `parts` 에 가진 사용자 행을 찾는다. 찾으면 그 행, 마지막 페이지까지 없으면 null, 읽지 못하면 undefined 다.
 *
 * <p>화면의 마지막 저장 줄 뒤를 `after` 커서로 읽고 `hasNewer` 를 따라 넘긴다. 한 페이지는 단위 30개까지라 다시 붙기 전에 많이 쌓였어도
 * 뒤쪽 페이지의 행을 놓치지 않는다. 저장 줄이 없으면 최근 페이지를 읽는다. 받은 페이지를 화면에 합치지 않는다.
 */
export async function findRowAcrossPages(
  fetchPage: (cursor: PageCursor) => Promise<MessagePage<Turn> | null>,
  afterId: number | null,
  pendingId: number,
): Promise<Turn | null | undefined> {
  let cursor: PageCursor = afterId === null ? null : { after: afterId };
  for (let read = 0; read < MAX_CONFIRM_PAGES; read++) {
    const page = await fetchPage(cursor);
    if (page === null) return undefined;
    const row = page.messages.find(
      (turn) =>
        turn.role === "USER" &&
        (turn.parts ?? []).some((part) => part.pendingId === pendingId),
    );
    if (row) return row;
    const saved = page.messages.flatMap((turn) =>
      typeof turn.id === "number" ? [turn.id] : [],
    );
    if (cursor === null || !page.hasNewer || saved.length === 0) return null;
    cursor = { after: Math.max(...saved) };
  }
  return undefined;
}

/** 화면의 마지막 저장 줄 번호다. 확인 읽기가 이 뒤를 읽는다 */
export function lastSavedId(turns: Turn[]): number | null {
  const saved = turns.flatMap((turn) =>
    typeof turn.id === "number" ? [turn.id] : [],
  );
  return saved.length > 0 ? Math.max(...saved) : null;
}

/**
 * 확인 읽기의 결과를 화면에 반영한다.
 *
 * <p>행이 없으면 다른 창에서 취소된 글이라 말풍선을 지운다. 행이 있고 화면에 저장되지 않은 줄이 없으면 그 행 하나만 번호 순서 자리에 넣는다.
 * 저장되지 않은 줄(흐르는 답, 띄운 질문)이 있으면 줄은 그대로 두고 말풍선을 읽음으로 표시한다. 그 줄을 정리하는 차례 끝의 이력 읽기가
 * 행을 가져오면 `visibleQueued` 가 말풍선을 뺀다. 페이지를 통째로 합치면 흐르는 답을 버리거나 임시 질문과 답이 두 번 보인다.
 */
export function applyConfirm(
  turns: Turn[],
  items: QueuedItem[],
  pendingId: number,
  row: Turn | null,
): { turns: Turn[]; items: QueuedItem[] } {
  if (row === null)
    return { turns, items: items.filter((item) => item.id !== pendingId) };
  if (turns.some((turn) => turn.id === row.id)) return { turns, items };
  if (turns.some((turn) => typeof turn.id === "string"))
    return {
      turns,
      items: items.map((item) =>
        item.id === pendingId ? { ...item, read: true } : item,
      ),
    };
  const at = turns.findIndex(
    (turn) => typeof turn.id === "number" && turn.id > (row.id as number),
  );
  const next =
    at < 0 ? [...turns, row] : [...turns.slice(0, at), row, ...turns.slice(at)];
  return { turns: next, items };
}

/**
 * 보통 보내기가 대화가 바쁘다는 응답을 받아 대기로 넘어갔다. 띄운 말풍선과 기다림 줄을 뺀다.
 *
 * <p>대기 줄 훅이 방금 더한 글을 대기 말풍선으로 더하는 같은 렌더에서 부른다(`PendingQueueControl.enqueue` 의 `onAccepted`).
 * 말풍선이 사라졌다 다시 생기지 않는다(스펙 DECISION18).
 */
export function adoptQueued(turns: Turn[], tempIds: Turn["id"][]): Turn[] {
  return turns.filter((turn) => !tempIds.includes(turn.id));
}

/** "읽음" 을 붙일 자리다. 행이면 그 줄, 대기 말풍선이면 그 대기 번호다 */
export type ReadMarker =
  | { kind: "turn"; id: Turn["id"] }
  | { kind: "queued"; id: number };

/**
 * "읽음" 을 붙일 자리를 고른다. 비서가 읽은 내 말 가운데 가장 최근 것이다(스펙 DECISION2, DECISION16).
 *
 * <p>확인 읽기로 읽음 표시한 대기 말풍선이 있으면 그 가운데 마지막 것이다. 없으면 보이는 줄 가운데 마지막 사용자 행이다. steer 말풍선은
 * 끼워 넣은 글이라 빼고, 카드 글만 담긴 행은 그리지 않으므로 뺀다. 보통 보내기의 띄운 말풍선(`pending-`)은 차례가 열린 뒤(`tempStarted`)에만 고른다. 나눠 받은 기록은 맨 끝
 * 범위를 늘 갖고 있어 목록의 마지막 사용자 행이 가장 최근 내 말이다.
 */
export function readMarkerTarget(
  turns: Turn[],
  queued: QueuedItem[],
  { tempStarted }: { tempStarted: boolean },
): ReadMarker | null {
  const readQueued = queued.filter((item) => item.read).at(-1);
  if (readQueued) return { kind: "queued", id: readQueued.id };
  for (let index = turns.length - 1; index >= 0; index--) {
    const turn = turns[index];
    if (turn.role !== "USER" || isSteerTurn(turn) || isCardOnly(turn)) continue;
    if (
      typeof turn.id === "string" &&
      turn.id.startsWith("pending-") &&
      !tempStarted
    )
      continue;
    return { kind: "turn", id: turn.id };
  }
  return null;
}
