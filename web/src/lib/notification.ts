import type { components } from "./contracts/generated/control-plane.ts";
import { isPublicId } from "./conversation-id.ts";

export type NotificationView = components["schemas"]["NotificationView"];
export type NotificationPage = components["schemas"]["NotificationPageView"];

/**
 * 알림에서 들어와 화면 넘기기 카드로 가라는 주소 검색어다. 값은 넘기기가 생긴 대화의 번호이고, 번호를 모르는 옛 주소는 `open` 이다.
 * 기본 대화는 자기 넘기기면 가장 최근 넘기기 카드로 가서 그 자리에 원격 화면을 펼치고, 보관함 대화의 넘기기면 대화 맨 아래 그 대화 줄로 간다(`handoffEntry`).
 */
export const HANDOFF_ENTRY_PARAM = "handoff";
export const HANDOFF_ENTRY_OPEN = "open";
/** 승인 알림에서 들어와 대화 흐름의 맨 위 카드로 가라는 주소 검색어다. 값은 `HANDOFF_ENTRY_OPEN` 과 같은 `open` 이다. */
export const TODO_ENTRY_PARAM = "todo";
/** 결과 메시지 알림에서 들어와 그 메시지로 가라는 주소 검색어다. 값은 그 결과를 낸 루트 실행 번호다. */
export const RESULT_ENTRY_PARAM = "result";
/** 계좌 카드의 알림에서 들어와 그 카드로 가라는 주소 검색어다. 값은 카드 번호다(`useAccountEntry`). */
export const ACCOUNT_ENTRY_PARAM = "account";
const EXECUTION_NUMBER = /^\d{1,15}$/;

/**
 * 알림을 누르면 갈 주소다. 갈 곳이 없으면 null 이다.
 *
 * <p>대화가 갈 곳인 알림은 모두 기본 대화(`/`)로 간다(single-chat-ui design DECISION7). 서버의 갈 곳 칸은 원래 대화를 그대로
 * 적어 두지만 그 대화는 보관함에서 읽기만 하고, 승인과 넘기기는 기본 대화의 대화 흐름에서 처리한다.
 */
export function notificationHref(
  view: Pick<NotificationView, "kind" | "targetType" | "targetId">,
): string | null {
  if (view.targetType === "ADMIN_CONNECTIONS") return "/admin/connections";
  if (view.targetType === "CONNECTIONS") return "/connections";
  if (view.targetType === "ADMIN_SECRETS") return "/admin/secrets";
  if (view.targetType === "PUSH_SETTINGS") return "/settings/notifications";
  if (view.targetType === "ADMIN_QUALITY")
    return "/admin/quality/deploy-checks";
  if (view.targetType === "AI_SUBSCRIPTION") return "/settings/ai-subscription";
  if (view.targetType === "ADMIN_MODELS") return "/admin/models";
  // 저장한 로그인은 「외부 서비스 연결」 화면에 있다(chat-service-connection spec DECISION17).
  if (view.targetType === "SAVED_LOGINS") return "/connections";
  if (view.targetType === "EXECUTION")
    return view.targetId && /^\d+$/.test(view.targetId)
      ? `/executions/${view.targetId}`
      : null;
  if (view.targetType === "RESULT_MESSAGE")
    return view.targetId && EXECUTION_NUMBER.test(view.targetId)
      ? `/?${RESULT_ENTRY_PARAM}=${view.targetId}`
      : "/";
  if (view.targetType === "ACCOUNT_CARD")
    return view.targetId && isPublicId(view.targetId)
      ? `/?${ACCOUNT_ENTRY_PARAM}=${view.targetId}`
      : "/";
  if (view.targetType === "CONVERSATION") {
    // 화면 넘기기 알림은 그 넘기기 카드로, 승인 알림은 대화 흐름의 맨 위 카드로 간다. `/` 가 기본 대화 주소로 옮기고 대화 화면이 읽고 지운다.
    if (view.kind === "HANDOFF_REQUESTED") {
      const target =
        view.targetId && isPublicId(view.targetId) ? view.targetId : null;
      return `/?${HANDOFF_ENTRY_PARAM}=${target ?? HANDOFF_ENTRY_OPEN}`;
    }
    if (view.kind === "APPROVAL_REQUESTED")
      return `/?${TODO_ENTRY_PARAM}=${HANDOFF_ENTRY_OPEN}`;
    return "/";
  }
  if (view.targetType === "TASK" && view.targetId) {
    return `/tasks/${view.targetId}`;
  }
  return null;
}

/** 「할 일」 보드 카드의 「다시 시도」 가 기본 대화에 넘기는 승인 공개 번호다(work-tree 설계 「실행하지 못한 승인」) */
export const RETRY_ENTRY_PARAM = "retry";

/**
 * `/` 가 기본 대화 주소로 넘길 때 옮길 검색어다. 탭을 여는 두 값, 보드의 「다시 시도」 값, 결과 메시지의 실행 번호, 계좌 카드의 번호만 옮기고 나머지는 버린다. 옮길 것이 없으면 빈 글이다.
 */
export function roomEntryQuery(
  params: Record<string, string | string[] | undefined>,
): string {
  const kept = new URLSearchParams();
  const handoff = params[HANDOFF_ENTRY_PARAM];
  if (
    typeof handoff === "string" &&
    (handoff === HANDOFF_ENTRY_OPEN || isPublicId(handoff))
  )
    kept.set(HANDOFF_ENTRY_PARAM, handoff);
  if (params[TODO_ENTRY_PARAM] === HANDOFF_ENTRY_OPEN)
    kept.set(TODO_ENTRY_PARAM, HANDOFF_ENTRY_OPEN);
  // 「할 일」 보드의 「다시 시도」 다. 기본 대화가 처음 읽기를 마친 뒤 그 승인을 다시 해 달라는 글을 보낸다(work-tree 설계 「실행하지 못한 승인」).
  const retry = params[RETRY_ENTRY_PARAM];
  if (typeof retry === "string" && isPublicId(retry))
    kept.set(RETRY_ENTRY_PARAM, retry);
  const result = params[RESULT_ENTRY_PARAM];
  if (typeof result === "string" && EXECUTION_NUMBER.test(result))
    kept.set(RESULT_ENTRY_PARAM, result);
  const account = params[ACCOUNT_ENTRY_PARAM];
  if (typeof account === "string" && isPublicId(account))
    kept.set(ACCOUNT_ENTRY_PARAM, account);
  const query = kept.toString();
  return query ? `?${query}` : "";
}

/**
 * 주소의 넘기기 진입 값(`HANDOFF_ENTRY_PARAM`)이 보고 있는 대화의 넘기기인지(`here`), 다른 대화의 넘기기인지(`elsewhere`)다.
 * 진입 값이 없거나 모양이 틀리면 null 이다. `open` 은 어느 대화인지 모르는 옛 주소라 보고 있는 대화로 본다.
 */
export function handoffEntry(
  value: string | null,
  conversationId: string | null,
): "here" | "elsewhere" | null {
  if (value === null) return null;
  if (value === HANDOFF_ENTRY_OPEN || value === conversationId) return "here";
  return isPublicId(value) ? "elsewhere" : null;
}

/** 단추의 배지 글자다. 읽지 않은 알림이 없으면 null 이다 */
export function unreadBadge(count: number): string | null {
  if (count <= 0) return null;
  return count > 99 ? "99+" : String(count);
}
