import type { ModelTiers } from "@/lib/model-tiers";
import { ConnectSubscription } from "./connect-subscription";

/** 한도는 늘 다음 0시에 채워진다. 화면에는 날짜 대신 이 말만 보인다 */
export const SHARED_QUOTA_RESET = "내일 0시에 다시 채워져요.";

/**
 * 공용 사용량을 다 쓴 뒤 새 글이 어떻게 되는지를 알리는 문장이다(하루 한도 스펙 REQ5). 입력창 위 안내와 모델 목록이 함께 쓴다.
 *
 * <p>이어 갈지 멈출지는 서버의 `whenExhausted` 만 따른다. 값이 없으면 아무것도 그리지 않는다. 멈춤의 연결 안내는 넣을 수 있는 구독이 있을
 * 때만 보인다. 자기 구독으로 도는 대화에는 그리지 않는다.
 */
export function SharedQuotaNext({ data }: { data: ModelTiers | null }) {
  if (data === null || data.selectedCategory !== null) return null;
  const quota = data.sharedQuota;
  if (quota?.status !== "EXHAUSTED" || !quota.whenExhausted) return null;
  const { action, category } = quota.whenExhausted;
  if (action === "STOP")
    return (
      <ConnectSubscription lead="지금 쓰려면 내 AI 구독을 연결해 주세요." />
    );
  const name = data.categories.find((item) => item.id === category)?.name;
  return name ? ` 새 글은 내 ${name} 구독으로 답해요.` : null;
}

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
      <SharedQuotaNext data={data} />
    </p>
  );
}
