import type { ReadResult } from "@/lib/card-list";
import { callConnectorApi } from "@/lib/connector-action";
import type { ContractData } from "@/lib/control-plane-contract";

type ServerCard = ContractData<
  "/api/v1/chat/conversations/{conversationId}/account-cards",
  "get"
>[number];

/**
 * 대화의 저장한 계좌 카드다. 계약은 `contracts/control-plane/chat/account-card.yaml` 의 `account-cards` 가 갖는다. 카드에는 번호의 뒤 네 자리만 오고, 답을 기다리는 새
 * 번호 전체는 {@link revealCardNumber} 로만 받는다. 저장한 번호는 `@/lib/saved-accounts` 의 `revealAccountNumber` 로 받는다.
 * 저장할지 묻는 카드(`ASK_SAVE`)는 아직 그리지 않아 뺀다. 도구를 켜는 PR3b-2 가 더한다.
 */
export type AccountCard = Omit<ServerCard, "kind"> & {
  kind: Exclude<ServerCard["kind"], "ASK_SAVE">;
};

/** 답을 기다리는 카드에서 하지 않은 일이다. 여기에 없는 종류의 카드는 화면이 그리지 않는다. */
const NOT_DONE: Record<AccountCard["kind"], string> = {
  ENTER_NUMBER: "저장하지 않았어요.",
  CHANGE_NUMBER: "번호를 바꾸지 않았어요.",
  DELETE: "계좌를 지우지 않았어요.",
  SHOW: "번호를 더 보이지 않아요.",
  SAVED: "",
};
const STATES: Record<AccountCard["state"], true> = {
  OPEN: true,
  WORKING: true,
  DONE: true,
  ALREADY_SAVED: true,
  CLOSED: true,
  EXPIRED: true,
  CHANGED: true,
  UNKNOWN: true,
};

const path = (conversationId: string, rest = "") =>
  `/api/chat/conversations/${conversationId}/account-cards${rest}`;

/** 이 화면이 모르는 종류나 상태의 카드는 뺀다. 서버가 카드를 더해도 대화가 깨지지 않는다. */
export async function readAccountCards(
  conversationId: string,
): Promise<ReadResult<AccountCard[]>> {
  const result = await callConnectorApi<AccountCard[]>(path(conversationId));
  if (!result.ok || !Array.isArray(result.data)) return { ok: false };
  return {
    ok: true,
    data: result.data.filter(
      ({ kind, state }) =>
        Object.hasOwn(NOT_DONE, kind) && Object.hasOwn(STATES, state),
    ),
  };
}

/** 카드의 동작을 한다. 번호 넣기 카드만 `input` 을 보낸다. */
export function confirmAccountCard(
  conversationId: string,
  cardId: string,
  input: Record<string, string> | null,
): Promise<Response> {
  return fetch(path(conversationId, `/${cardId}/confirm`), {
    method: "POST",
    cache: "no-store",
    ...(input && {
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(input),
    }),
  });
}

export function closeAccountCard(
  conversationId: string,
  cardId: string,
): Promise<Response> {
  return fetch(path(conversationId, `/${cardId}/close`), {
    method: "POST",
    cache: "no-store",
  });
}

export function revealCardNumber(
  conversationId: string,
  cardId: string,
  signal: AbortSignal,
): Promise<Response> {
  return fetch(path(conversationId, `/${cardId}/number`), {
    method: "POST",
    cache: "no-store",
    signal,
  });
}

/** 답을 더 기다리지 않는 카드의 결과 한 줄이다. 저장한 줄은 결과가 아니라 카드라 쓰지 않는다. */
export function accountCardResult(card: AccountCard): string {
  const notDone = NOT_DONE[card.kind];
  // 저장하기 전에 닫힌 카드에는 뒤 네 자리가 없다
  const account = card.last4
    ? `${[card.bank, card.nickname && `「${card.nickname}」`].filter(Boolean).join(" ")} 계좌(뒤 네 자리 ${card.last4})`
    : "계좌";
  switch (card.state) {
    case "OPEN":
    case "WORKING":
      return "처리하고 있어요.";
    case "ALREADY_SAVED":
      return `이미 저장한 번호예요. ${account}를 그대로 두었어요.`;
    case "CLOSED":
      return notDone;
    case "EXPIRED":
      return `시간이 지나 ${notDone} 필요하면 비서에게 다시 부탁해 주세요.`;
    case "CHANGED":
      return `그사이 저장한 계좌가 바뀌거나 없어져 ${notDone} 비서에게 다시 부탁해 주세요.`;
    case "UNKNOWN":
      return "끝까지 됐는지 확인하지 못했어요. 설정의 「저장한 계좌」 에서 확인해 주세요.";
    case "DONE":
      return {
        ENTER_NUMBER: `${account}를 저장했어요.`,
        CHANGE_NUMBER: `번호를 바꿨어요. 이제 ${account}예요.`,
        DELETE: `${account}를 지웠어요.`,
        SHOW: notDone,
        SAVED: "",
      }[card.kind];
  }
}
