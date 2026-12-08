import type { components } from "@/lib/contracts/generated/control-plane";
/** 넣은 토큰의 상태다. `REMOVING` 은 profile 에서 지우기를 기다리는 동안이다. */
export type AiSubscriptionState = NonNullable<
  components["schemas"]["Credential"]
>["state"];

/**
 * 설정 「AI 구독」 의 한 줄이다(docs/features/admin/claude-subscription/spec.md 의 REQ2). 토큰 원문은 오지 않는다.
 * 이름과 안내 문구는 Hermes 쪽 provider 선언이 갖는다.
 */
export type AiSubscription = components["schemas"]["AiSubscription"];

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
