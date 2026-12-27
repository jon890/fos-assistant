import { SERVICE_TIME_ZONE } from "../../packages/shared/src/lib/service-time.ts";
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

/** 카드에 보일 상태다. `tone` 은 점의 색을 고르고, 뜻은 `text` 가 모두 전한다. */
export type SubscriptionStatus = {
  tone: "on" | "warning" | "off";
  text: string;
};

/** 넣은 날이다. 올해가 아니면 해까지 적는다. */
function savedDay(savedAt: string, now: Date): string {
  const saved = new Date(savedAt);
  const yearOf = (date: Date) =>
    date.toLocaleDateString("ko-KR", {
      year: "numeric",
      timeZone: SERVICE_TIME_ZONE,
    });
  return saved.toLocaleDateString("ko-KR", {
    year: yearOf(saved) === yearOf(now) ? undefined : "numeric",
    month: "long",
    day: "numeric",
    timeZone: SERVICE_TIME_ZONE,
  });
}

export function subscriptionStatus(
  row: Pick<AiSubscription, "offered" | "credential">,
  now: Date,
): SubscriptionStatus {
  if (!row.credential) return { tone: "off", text: "연결하지 않음" };
  if (row.credential.state === "REMOVING")
    return { tone: "off", text: "지우는 중" };
  const day = `${savedDay(row.credential.savedAt, now)}에 넣음`;
  // 관리자가 끈 구독은 다시 넣을 수도, 쓸 수도 없어 토큰의 상태를 보이지 않는다.
  if (!row.offered) return { tone: "off", text: `꺼져 있음, ${day}` };
  return row.credential.state === "REJECTED"
    ? { tone: "warning", text: `다시 넣어 주세요, ${day}` }
    : { tone: "on", text: `연결됨, ${day}` };
}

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
