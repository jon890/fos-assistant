import type { Handoff } from "@/lib/handoff";

export const loginExpiredText =
  "로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.";

const reasons = {
  LOGIN_EXPIRED: loginExpiredText,
  INVALID: "이미 끝난 일이라 로그인 카드를 닫았어요.",
  REPLACED: "새 로그인 요청이 있어 이 카드를 닫았어요.",
  SITE_CHANGED: "다른 사이트로 바꿔 이 로그인 카드를 닫았어요.",
};

export function ClosedLogin({ handoff }: { handoff: Handoff }) {
  if (!handoff.closedReason) return null;
  return (
    <section
      data-testid="closed-login"
      className="mt-2 rounded-lg border border-border bg-card p-4 text-sm text-card-foreground"
    >
      <span className="font-medium">
        {handoff.siteName || handoff.connectorTitle} 로그인
      </span>
      <p className="mt-1 text-muted-foreground">
        {reasons[handoff.closedReason]}
      </p>
    </section>
  );
}
