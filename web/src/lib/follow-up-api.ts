import type { components } from "@/lib/contracts/generated/control-plane";
import { memoryRequest, type MemoryApiResult } from "@/lib/memory-api";

/**
 * 할 일이 바뀌었을 수 있다는 브라우저 사건이다. 기본 대화의 할 일 카드와 옆 패널 「할 일」 절, 「할 일」 화면과 메인 내비게이션의 점이 받아 다시 읽는다.
 * 할 일 창 안의 동작은 경로를 바꾸지 않아, 화면을 옮길 때 다시 읽는 효과가 돌지 않기 때문이다.
 */
export const ATTENTION_CHANGED_EVENT = "attention-changed";

export type FollowUpView = components["schemas"]["FollowUpView"];
type CreateFollowUpRequest = components["schemas"]["CreateFollowUpRequest"];
export type FollowUpInput = Required<
  Pick<CreateFollowUpRequest, "title" | "dueAt">
> & { waiting: NonNullable<CreateFollowUpRequest["waiting"]> };

const SAVE_FAILED = "할 일을 저장하지 못했어요. 다시 시도해 주세요.";

async function followUpRequest(
  path: string,
  init: { method: string; body?: unknown },
): Promise<MemoryApiResult<FollowUpView>> {
  const result = await memoryRequest<FollowUpView>(path, SAVE_FAILED, init);
  if (result.ok) window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
  return result;
}

/** 할 일을 직접 더한다. 바로 열린 할 일이 된다. */
export function createFollowUp(
  input: FollowUpInput,
): Promise<MemoryApiResult<FollowUpView>> {
  return followUpRequest("/api/follow-ups", { method: "POST", body: input });
}

/** 폼의 값을 그대로 보낸다. 기한 칸을 비웠으면 `dueAt: null` 이라 기한이 지워진다. */
export function updateFollowUp(
  id: string,
  patch: FollowUpInput,
): Promise<MemoryApiResult<FollowUpView>> {
  return followUpRequest(`/api/follow-ups/${id}`, {
    method: "PATCH",
    body: patch,
  });
}

export function acceptFollowUp(
  id: string,
): Promise<MemoryApiResult<FollowUpView>> {
  return followUpRequest(`/api/follow-ups/${id}/accept`, { method: "POST" });
}

export function rejectFollowUp(
  id: string,
): Promise<MemoryApiResult<FollowUpView>> {
  return followUpRequest(`/api/follow-ups/${id}/reject`, { method: "POST" });
}

/** 열린 할 일을 끝낸다(`done`). */
export function finishFollowUp(
  id: string,
): Promise<MemoryApiResult<FollowUpView>> {
  return followUpRequest(`/api/follow-ups/${id}/done`, { method: "POST" });
}

/**
 * 결제 할 일의 「지금 하기」 다. 서버가 그 결제를 주문 내역 읽기부터 이어 간다. 성공하면 본문이 없어 `data` 가 null 이다
 * (payment-handoff 설계 「화면(PR3)」).
 */
export async function resumePaymentFollowUp(
  id: string,
): Promise<MemoryApiResult<null>> {
  const result = await memoryRequest<null>(
    `/api/follow-ups/${id}/resume-payment`,
    "결제를 이어 가지 못했어요. 다시 눌러 주세요.",
    { method: "POST" },
  );
  if (result.ok) window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
  return result;
}

export type FollowUpStart = components["schemas"]["FollowUpStartView"];

/**
 * 시작 글이 있는 할 일의 「지금 하기」 와 제안의 「지금 바로 진행하기」 다. 서버가 저장한 글을 기본 대화에 한 번만 넣고 그 대화를 알려 준다. 이미 시작했어도 같은 모양으로
 * 답한다(card-statement 설계 「두 번 누르기 막기」). 챙기는 할 일은 바뀌지 않아 변경 사건을 내지 않는다. 제안은
 * 받아들인 할 일이 되므로 카드가 그 대화로 옮긴 뒤 사건을 낸다.
 *
 * @param proposal 제안 카드로 보이던 것을 눌렀는가. 다른 기기에서 이미 받아들인 제안이면 서버가 409 로 답해 끝난 일을 다시 시작하지 않는다
 */
export function startFollowUp(
  id: string,
  proposal: boolean,
): Promise<MemoryApiResult<FollowUpStart>> {
  return memoryRequest<FollowUpStart>(
    `/api/follow-ups/${id}/start`,
    "시작하지 못했어요. 다시 눌러 주세요.",
    { method: "POST", body: { proposal } },
  );
}

export function dropFollowUp(
  id: string,
): Promise<MemoryApiResult<FollowUpView>> {
  return followUpRequest(`/api/follow-ups/${id}/drop`, { method: "POST" });
}

/** 사용자의 받아들이기 전 제안과 열린 할 일을 모두 읽는다. 「할 일」 화면과 메인 내비게이션의 점이 읽는다 */
export function readFollowUps(): Promise<MemoryApiResult<FollowUpView[]>> {
  return memoryRequest<FollowUpView[]>(
    "/api/follow-ups",
    "할 일을 읽지 못했어요.",
  );
}

/** 기본 대화가 보일 할 일 한 줄이다. `answerExecutionId` 가 있으면 그 답 아래에 카드로 보인다. */
export type RoomFollowUp = components["schemas"]["RoomFollowUpView"];

/** 기본 대화가 그릴 할 일과 제안을 읽는다. 기본 대화가 아니면 빈 목록이다. */
export function readRoomFollowUps(
  conversationId: string,
): Promise<MemoryApiResult<RoomFollowUp[]>> {
  return memoryRequest<RoomFollowUp[]>(
    `/api/chat/conversations/${conversationId}/follow-ups`,
    "할 일을 읽지 못했어요.",
  );
}

/** 할 일 끝내기 확인 카드 한 장이다. 제목과 기한은 읽는 때의 할 일 값이다(follow-up-confirm-card 스펙 REQ4). */
export type FollowUpConfirm = components["schemas"]["FollowUpConfirmView"];

/** 대화의 확인 카드를 만든 순으로 읽는다. 대화의 목적은 가리지 않는다. */
export function readFollowUpConfirms(
  conversationId: string,
): Promise<MemoryApiResult<FollowUpConfirm[]>> {
  return memoryRequest<FollowUpConfirm[]>(
    `/api/chat/conversations/${conversationId}/follow-up-confirms`,
    "할 일 확인 카드를 읽지 못했어요.",
  );
}

/** 확인 카드에서 「아직이에요」 를 누른다. 할 일은 바뀌지 않는다. 성공하면 변경 사건을 내 카드를 다시 읽게 한다. */
export async function keepFollowUpConfirm(
  followUpId: string,
  answerExecutionId: number,
): Promise<MemoryApiResult<FollowUpConfirm>> {
  const result = await memoryRequest<FollowUpConfirm>(
    `/api/follow-ups/${followUpId}/confirms/${answerExecutionId}/keep`,
    SAVE_FAILED,
    { method: "POST" },
  );
  if (result.ok) window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
  return result;
}

/** 대화에서 시작해 답이 내린 제안 한 줄이다. 제목은 읽는 때의 할 일 값이다(attention flow 「대화에서 시작한 제안」). */
export type FollowUpChatStart = components["schemas"]["FollowUpChatStartView"];

/** 대화의 답이 내린 제안을 내린 순으로 읽는다. 되돌린 것은 없다. 대화의 목적은 가리지 않는다. */
export function readFollowUpChatStarts(
  conversationId: string,
): Promise<MemoryApiResult<FollowUpChatStart[]>> {
  return memoryRequest<FollowUpChatStart[]>(
    `/api/chat/conversations/${conversationId}/follow-up-chat-starts`,
    "대화에서 시작한 제안을 읽지 못했어요.",
  );
}

/** 잘못 내린 제안을 다시 띄운다. 이미 시작한 일은 멈추지 않는다. */
export function undoFollowUpChatStart(
  followUpId: string,
  answerExecutionId: number,
): Promise<MemoryApiResult<FollowUpView>> {
  return followUpRequest(
    `/api/follow-ups/${followUpId}/chat-starts/${answerExecutionId}/undo`,
    { method: "POST" },
  );
}
