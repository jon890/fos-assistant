import type { ModelTiers } from "@/lib/model-tiers";

/** 한도는 늘 다음 0시에 채워진다. 화면에는 날짜 대신 이 말만 보인다 */
export const SHARED_QUOTA_RESET = "내일 0시에 다시 채워져요.";

/**
 * 오늘 공용 사용량이 얼마 안 남았거나 다 썼을 때 입력창 위에 보이는 안내다.
 *
 * <p>고른 범주가 공용인 대화에만 보인다. 자기 구독으로 도는 대화는 공용 한도와 상관이 없다.
 */
export function SharedQuotaNotice({ data }: { data: ModelTiers | null }) {
  const quota = data?.sharedQuota ?? null;
  if (quota === null || data?.selectedCategory !== null) return null;
  if (quota.status === "AVAILABLE") return null;
  return (
    <p
      role="status"
      data-testid="shared-quota-notice"
      className="mb-2 text-xs text-muted-foreground"
    >
      {quota.status === "EXHAUSTED"
        ? "오늘 공용 사용량을 다 썼어요."
        : `오늘 공용 사용량이 ${quota.remainingPercent}% 남았어요.`}{" "}
      {SHARED_QUOTA_RESET}
    </p>
  );
}
