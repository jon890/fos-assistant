import { CircleMinus, Clock } from "lucide-react";
import { closedLoginName, closedLoginText } from "@/lib/closed-login";
import type { Handoff } from "@/lib/handoff";
import { ExpiredLogin, type ReopenLogin } from "./expired-login";

/** 닫힌 로그인 카드 자리에 남는 결과 한 줄이다. 카드 틀을 두지 않고, 시간이 지나 닫힌 카드만 "다시 열기" 를 가질 수 있다. 글은 `closedLoginText` 가 정한다. */
export function ClosedLogin({
  handoff,
  onReopen,
}: {
  handoff: Handoff;
  onReopen?: ReopenLogin;
}) {
  const text = closedLoginText(handoff);
  if (text === null) return null;
  const expired = handoff.closedReason === "LOGIN_EXPIRED";
  const Icon = expired ? Clock : CircleMinus;
  return (
    <p
      data-testid="closed-login"
      data-closed-reason={handoff.closedReason}
      className="mt-2 flex items-start gap-1.5 text-sm text-muted-foreground"
    >
      <Icon aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
      <span className="min-w-0 break-words">
        {expired ? (
          <ExpiredLogin
            login={{
              handoffId: handoff.handoffId,
              siteName: closedLoginName(handoff),
              reopen: handoff.reopen ?? null,
            }}
            onReopen={onReopen}
          />
        ) : (
          text
        )}
      </span>
    </p>
  );
}
