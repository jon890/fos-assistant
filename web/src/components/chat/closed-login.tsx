import { CircleMinus, Clock } from "lucide-react";
import { cn } from "cn";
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
  const pressable =
    expired && handoff.reopen === "AVAILABLE" && onReopen !== undefined;
  const Icon = expired ? Clock : CircleMinus;
  return (
    <p
      data-testid="closed-login"
      data-closed-reason={handoff.closedReason}
      className={cn(
        "flex items-start gap-1.5 text-sm text-muted-foreground",
        // 단추의 누르는 자리(44px)가 위의 답 단추나 이웃한 줄의 단추와 겹치지 않게 벌린다
        pressable ? "mt-5" : "mt-2",
      )}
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
