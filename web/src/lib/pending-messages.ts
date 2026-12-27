import type { components } from "@/lib/contracts/generated/control-plane";
import type { PlanEdit } from "./work-plan.ts";

/**
 * 답 중 보낸 글의 판단 상태다(mid-turn-message 설계 「대기 글의 판단 상태」). 판단하지 않은 글은 없다.
 * 계약 `PendingJudgment` 와 같은 값이다.
 */
export type PendingJudgment = components["schemas"]["PendingJudgment"];

/**
 * 답이 오는 동안 보내 Control Plane 이 쌓아 둔 글 하나다.
 *
 * <p>`messageId` 는 이미 대화에 steer 말풍선으로 보인 글의 그 메시지 번호다. `steering` 은 도는 실행에 끼워 넣는
 * 답을 기다리는 중이라 취소할 수 없다는 뜻이다(ADR-20261116 / run-steer).
 */
export type PendingMessage = components["schemas"]["PendingMessageView"];

/**
 * 한 대화의 대기 줄이다. `held` 가 참이면 사용자가 「보내기」 를 누를 때까지 보내지 않는다.
 *
 * <p>`added` 는 대기 저장 응답에만 있는 방금 더한 글이다. 응답의 줄에서 이미 다음 차례로 빠졌어도 화면이 그 글을 안다(instant-bubble 설계).
 */
export type PendingQueue = components["schemas"]["PendingQueueView"];

/**
 * 대기 글이 어디서 왔는지다. 입력창에 직접 쓴 글(`composer`)만 도는 실행에 끼워 넣어 본다.
 * 질문 카드 답, 넘기기의 「다 했어요」, 할 일 패널이 보낸 글은 `other` 다(ADR-20261116 / run-steer).
 */
export type QueueSource = "composer" | "other";

/** 보내기에 글을 따로 주지 않았으면 입력창의 글이다. 카드와 패널은 글을 인자로 준다. */
export function queueSourceOf(
  replacementText: string | undefined,
): QueueSource {
  return replacementText === undefined ? "composer" : "other";
}

export type PendingResult<T> =
  | { ok: true; data: T }
  | { ok: false; code: string; message: string };

const FALLBACK_CODE = "INTERNAL_ERROR";
const FALLBACK_MESSAGE = "요청을 처리하지 못했어요.";

/**
 * 대기 메시지의 서버 라우트를 부른다.
 *
 * <p>요청이 닿지 못하면 `NETWORK` 로, 실패 응답이면 본문의 `code` 와 `message` 로 돌려준다. 본문이 없는
 * 성공(204)은 `data` 가 null 이다. 문구는 부르는 화면이 정한다.
 */
async function call<T>(
  path: string,
  init: { method: string; body?: unknown; signal?: AbortSignal },
): Promise<PendingResult<T>> {
  try {
    const response = await fetch(path, {
      method: init.method,
      headers:
        init.body === undefined
          ? undefined
          : { "Content-Type": "application/json" },
      body: init.body === undefined ? undefined : JSON.stringify(init.body),
      cache: "no-store",
      signal: init.signal,
    });
    const payload: unknown = await response.json().catch(() => null);
    if (response.ok) return { ok: true, data: payload as T };
    const failure = (payload ?? {}) as { code?: unknown; message?: unknown };
    return {
      ok: false,
      code: typeof failure.code === "string" ? failure.code : FALLBACK_CODE,
      message:
        typeof failure.message === "string"
          ? failure.message
          : FALLBACK_MESSAGE,
    };
  } catch {
    return { ok: false, code: "NETWORK", message: "" };
  }
}

function pendingPath(conversationId: string): string {
  return `/api/chat/conversations/${conversationId}/pending`;
}

export function fetchPendingQueue(
  conversationId: string,
  signal?: AbortSignal,
): Promise<PendingResult<PendingQueue>> {
  return call<PendingQueue>(pendingPath(conversationId), {
    method: "GET",
    signal,
  });
}

/**
 * 카드나 단추가 만든 글의 표시다. 사용자가 직접 쓴 글이면 없다. `card` 는 카드가 만든 이어 가기 글이라 말풍선을 그리지 않고, `button` 은 제안의
 * 「시작하기」 처럼 단추가 대신 넣은 글이라 말풍선은 그대로 그린다. 요청 본문에 그대로 싣는다.
 * `originExecutionId` 는 그 카드를 띄운 실행이다. 서버가 이어 간 답을 그 카드의 일로 본다.
 */
export type PressedText =
  | { card: true; originExecutionId?: number }
  | { button: true }
  | AskAnswerMark;

/**
 * 질문 카드의 답이라는 표시다. 카드가 든 답의 번호이고, 서버가 하루 한도를 다 쓴 뒤에도 이 답을 이어 하기로 볼지 확인한다
 * (usage-daily-quota 설계 「시작 종류」). 서버가 확인한 답이면 저장한 글 조각(`SentPart.askMessageId`)에 번호가 남는다.
 */
export type AskAnswerMark = { askMessageId: number };

/** 보내기와 대기 저장 라우트가 받은 질문 카드 답의 표시다. 번호의 모양이 틀리면 뺀다. */
export function askFields(body: {
  askMessageId?: unknown;
}): Partial<AskAnswerMark> {
  const id = body.askMessageId;
  return Number.isSafeInteger(id) && (id as number) > 0
    ? { askMessageId: id as number }
    : {};
}

/** 보내기와 대기 저장 라우트가 받은 카드 글의 칸만 골라 낸다. 카드 글이 아니면 비어 있고, 실행 번호의 모양이 틀리면 뺀다. */
export function cardFields(body: {
  card?: unknown;
  originExecutionId?: unknown;
}): { card?: true; originExecutionId?: number } {
  if (body.card !== true) return {};
  const origin = body.originExecutionId;
  return Number.isSafeInteger(origin) && (origin as number) > 0
    ? { card: true, originExecutionId: origin as number }
    : { card: true };
}

/**
 * 글을 대기 줄에 더한다.
 *
 * @param steer 입력창에 직접 쓴 글이다. 참이면 서버가 도는 실행에 끼워 넣어 본다. 카드 답은 거짓이다
 * @param pressed 단추가 만든 글이면 그 표시다
 */
export function enqueuePending(
  conversationId: string,
  text: string,
  steer: boolean,
  replyMessageId: number | null = null,
  planEdit?: PlanEdit,
  pressed?: PressedText,
): Promise<PendingResult<PendingQueue>> {
  return call<PendingQueue>(pendingPath(conversationId), {
    method: "POST",
    body: {
      text,
      steer,
      ...(replyMessageId === null ? {} : { replyMessageId }),
      // 계획 카드의 「고칠게요」 를 누른 계획의 일 번호와 고르던 조건이다. 실행 입력에만 들어간다(plan-preview design 「계획 고치기」)
      ...planEdit,
      ...pressed,
    },
  });
}

/**
 * 멈춘 줄에 남은, 이미 steer 말풍선으로 보인 글이다. 그 행 말풍선이 「보내기 취소」 와 「보내기」 를 그린다
 * (mid-turn-message 설계 「화면(화면 PR)」 의 입력창 위 상자). 멈추지 않은 줄의 말풍선 글은 곧 다음 차례로 가므로 고르지 않는다.
 */
export function heldSteerItems(queue: PendingQueue): PendingMessage[] {
  return queue.held ? queue.items.filter((item) => item.messageId != null) : [];
}

/**
 * 대화 맨 아래 대기 말풍선으로 그릴 대기 글이다. 끼우는 중인 글도 「확인하는 중」 말풍선으로 그린다.
 * 이미 steer 말풍선이 있는 글은 그 말풍선이 보이므로 뺀다
 */
export function isQueuedBubbleItem(item: PendingMessage): boolean {
  return item.messageId == null;
}

/**
 * 판단을 기다리거나 멈추는 중인 글이 있다. 그동안 입력창의 새 글은 바로 보내지 않고 대기 경로로 보내, 판단을 기다리는 글보다
 * 먼저 차례를 열지 않게 한다(mid-turn-message 설계 「화면(화면 PR)」 의 보내기 경로).
 */
export function hasUnsettledJudgment(queue: PendingQueue): boolean {
  return queue.items.some(
    (item) =>
      item.steering === true ||
      item.judgment === "JUDGING" ||
      item.judgment === "STOPPING" ||
      item.judgment === "STOPPING_THEN_SEND",
  );
}

export function cancelPending(
  conversationId: string,
  pendingId: number,
): Promise<PendingResult<null>> {
  return call<null>(`${pendingPath(conversationId)}/${pendingId}`, {
    method: "DELETE",
  });
}

/**
 * 「답이 끝나면 할게요」 로 둔 글 하나를 도는 답에 넣는다(mid-turn-message 스펙 DECISION3). 결과는 `pending`, `steer` 사건으로 온다.
 * 답이 이미 끝났으면 서버가 바꾸지 않고 줄을 돌려준다.
 */
export function steerPending(
  conversationId: string,
  pendingId: number,
): Promise<PendingResult<PendingQueue>> {
  return call<PendingQueue>(
    `${pendingPath(conversationId)}/${pendingId}/steer`,
    {
      method: "POST",
    },
  );
}

export function sendPending(
  conversationId: string,
): Promise<PendingResult<PendingQueue>> {
  return call<PendingQueue>(`${pendingPath(conversationId)}/send`, {
    method: "POST",
  });
}
