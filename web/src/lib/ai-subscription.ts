/** 넣은 토큰의 상태다. `REMOVING` 은 profile 에서 지우기를 기다리는 동안이다. */
export type AiSubscriptionState = "ACTIVE" | "REJECTED" | "REMOVING";

/**
 * 설정 「AI 구독」 의 한 줄이다(docs/features/admin/claude-subscription/spec.md 의 REQ2). 토큰 원문은 오지 않는다.
 * 이름과 안내 문구는 Hermes 쪽 provider 선언이 갖는다.
 */
export type AiSubscription = {
  provider: string;
  /** 범주 이름. 선언이 사라졌으면 `null` 이다 */
  name: string | null;
  /** 지금 넣거나 바꿀 수 있는가. 거짓이면 지우기만 된다 */
  offered: boolean;
  howTo: string | null;
  notices: string[];
  credential: {
    prefix: string | null;
    savedAt: string;
    state: AiSubscriptionState;
  } | null;
};

export function fetchAiSubscriptions(): Promise<Response> {
  return fetch("/api/ai-subscriptions", { cache: "no-store" });
}

export function saveAiSubscriptionToken(
  provider: string,
  value: string,
): Promise<Response> {
  return fetch(`/api/ai-subscriptions/${encodeURIComponent(provider)}`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ value }),
  });
}

export function removeAiSubscriptionToken(provider: string): Promise<Response> {
  return fetch(`/api/ai-subscriptions/${encodeURIComponent(provider)}`, {
    method: "DELETE",
  });
}
