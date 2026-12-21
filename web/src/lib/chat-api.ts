/**
 * 대화 화면이 부르는 요청이다. 응답을 읽고 오류를 보이는 일은 화면이 맡는다.
 *
 * <p>화면이 상태 코드와 오류 본문의 `code` 로 분기하고 스트림 본문을 직접 읽으므로 `Response` 를 그대로 돌려준다.
 */

import { noteServerDate } from "./server-clock";

const JSON_HEADERS = { "Content-Type": "application/json" };

function conversationPath(conversationId: string): string {
  return `/api/chat/conversations/${conversationId}`;
}

/** 대화를 시작할 때 고를 수 있는 에이전트 목록을 읽는다. */
export function fetchChatAgents(): Promise<Response> {
  return fetch("/api/agents");
}

/** `/` 명령으로 부를 수 있는 그 에이전트의 스킬 목록을 읽는다. */
export function fetchCommandSkills(agentCode: string): Promise<Response> {
  return fetch(`/api/agents/${agentCode}/skills`);
}

/** 비서 대화의 `/` 목록에 함께 보일 맡길 스킬을 읽는다(docs/features/chat/assistant-hub/spec.md 의 REQ10). */
export function fetchSkillDelegationTargets(): Promise<Response> {
  return fetch("/api/chat/skill-delegations/targets", { cache: "no-store" });
}

/** 고른 전문 에이전트의 스킬을 맡긴다. 대화 turn 을 열지 않고, 결과는 대화에 따로 온다. */
export function startSkillDelegation(body: {
  conversationId: string;
  agentCode: string;
  text: string;
}): Promise<Response> {
  return fetch("/api/chat/skill-delegations", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

/** 시작 화면에 띄울 그 에이전트의 추천 질문을 읽는다. */
export function fetchAgentStarters(agentCode: string): Promise<Response> {
  return fetch(`/api/agents/${agentCode}/starters`, { cache: "no-store" });
}

/** 빈 대화를 만든다. */
export function createConversation(agentCode: string): Promise<Response> {
  return fetch("/api/chat/conversations", {
    method: "POST",
    headers: JSON_HEADERS,
    body: JSON.stringify({ agentCode }),
  });
}

export function deleteConversation(conversationId: string): Promise<Response> {
  return fetch(conversationPath(conversationId), { method: "DELETE" });
}

/** 그 대화에서 지금 도는 turn 이 있는지 묻는다. */
export function fetchRunningTurn(conversationId: string): Promise<Response> {
  return fetch(`${conversationPath(conversationId)}/running`, {
    cache: "no-store",
  });
}

/** 아직 답에 묶이지 않은 그림 경로를 저장한 순서대로 읽는다(generated-image 설계의 PR7). */
export function fetchLiveImages(conversationId: string): Promise<Response> {
  return fetch(`${conversationPath(conversationId)}/live-images`, {
    cache: "no-store",
  });
}

/**
 * 그 대화의 저장된 기록을 30개 단위로 읽는다. `query` 는 `cursorQuery` 가 만든 인자다(chat-paging 설계).
 * 응답의 `Date` 머리로 서버 시각을 맞춘다. 선택 카드의 하루 기한을 서버 시각으로 잰다(open-ask-cards 설계).
 */
export async function fetchMessagePage(
  conversationId: string,
  query: string,
): Promise<Response> {
  const response = await fetch(
    `${conversationPath(conversationId)}/messages/page${query}`,
    { cache: "no-store" },
  );
  noteServerDate(response.headers.get("Date"));
  return response;
}

/** 대화 단위 SSE 를 연다. 본문은 화면이 스트림으로 읽는다. */
export function openConversationEvents(
  conversationId: string,
  signal: AbortSignal,
): Promise<Response> {
  return fetch(`${conversationPath(conversationId)}/events`, {
    cache: "no-store",
    signal,
  });
}

/** 스트림 없이 메시지를 보내고 완성된 답을 한 번에 받는다. */
export function sendChatMessage(body: unknown): Promise<Response> {
  return fetch("/api/chat", {
    method: "POST",
    headers: JSON_HEADERS,
    body: JSON.stringify(body),
  });
}

/** 메시지를 보내고 답을 SSE 로 받는다. 본문은 화면이 스트림으로 읽는다. */
export function startChatStream(body: unknown): Promise<Response> {
  return fetch("/api/chat/stream", {
    method: "POST",
    headers: JSON_HEADERS,
    body: JSON.stringify(body),
  });
}

/** 답 없는 마지막 질문을 다시 시도하고 그 답을 SSE 로 받는다. */
export function retryUnansweredQuestion(
  conversationId: string,
): Promise<Response> {
  return fetch(`${conversationPath(conversationId)}/regenerate`, {
    method: "POST",
  });
}

/** 실패하거나 중지한 결과 전달을 저장된 결과만으로 다시 전달하고 그 답을 SSE 로 받는다. */
export function retryDelivery(
  conversationId: string,
  deliveryId: number,
): Promise<Response> {
  return fetch(
    `${conversationPath(conversationId)}/deliveries/${deliveryId}/retry`,
    { method: "POST" },
  );
}

/** 도는 실행을 멈춰 달라고 요청한다. 받아들이면 202 를 준다. */
export function stopExecution(executionId: number): Promise<Response> {
  return fetch(`/api/chat/executions/${executionId}/stop`, {
    method: "POST",
  });
}

export function uploadConversationAttachment(
  conversationId: string,
  form: FormData,
): Promise<Response> {
  return fetch(`${conversationPath(conversationId)}/attachments`, {
    method: "POST",
    body: form,
  });
}

export function deleteConversationAttachment(
  conversationId: string,
  attachmentId: number,
): Promise<Response> {
  return fetch(
    `${conversationPath(conversationId)}/attachments/${attachmentId}`,
    { method: "DELETE" },
  );
}
