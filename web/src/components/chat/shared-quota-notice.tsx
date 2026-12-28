import type { ModelTiers } from "@/lib/model-tiers";

/** 한도는 늘 다음 0시에 채워진다. 화면에는 날짜 대신 이 말만 보인다 */
export const SHARED_QUOTA_RESET = "내일 0시에 다시 채워져요.";

/**
 * 오늘 공용 사용량이 얼마 안 남았거나 다 썼을 때 입력창 위에 보이는 안내다.
 *
 * <p>고른 범주가 공용인 대화에만 보인다. 자기 구독으로 도는 대화는 공용 한도와 상관이 없다. 다 썼으면 새 글이 자기 구독으로 이어 가는지 멈추는지를
 * 서버가 준 대로 말한다. 보내기는 막지 않는다. 판정은 서버가 보낼 때 다시 한다.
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
        ? `오늘 공용 사용량을 다 썼어요. ${afterExhausted(data)}`
        : `오늘 공용 사용량이 ${quota.remainingPercent}% 남았어요. ${SHARED_QUOTA_RESET}`}
    </p>
  );
}

/** 다 쓴 뒤 새 글이 어떻게 되는지다. 서버가 할 일을 주지 않았으면 채워지는 때만 말한다. */
function afterExhausted(data: ModelTiers): string {
  const next = data.sharedQuota?.exhausted ?? null;
  if (next === null) return SHARED_QUOTA_RESET;
  if (next.action === "STOP") return "새 부탁은 내일 0시부터 할 수 있어요.";
  const name = data.categories.find(({ id }) => id === next.category)?.name;
  return `내일 0시까지 내 AI 구독${name ? `(${name})` : ""}으로 이어 가요.`;
}
