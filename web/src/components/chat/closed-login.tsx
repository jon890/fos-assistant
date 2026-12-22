import { CircleCheck, CircleMinus, Clock } from "lucide-react";
import { closedLoginText } from "@/lib/closed-login";
import type { Handoff } from "@/lib/handoff";

/** 닫힌 로그인 카드 자리에 남는 결과 한 줄이다. 누를 것이 없고 카드 틀을 두지 않는다. 글은 `closedLoginText` 가 정한다. */
export function ClosedLogin({ handoff }: { handoff: Handoff }) {
  const text = closedLoginText(handoff);
  if (text === null) return null;
  const done = handoff.closedReason === "DONE";
  const Icon = done
    ? CircleCheck
    : handoff.closedReason === "LOGIN_EXPIRED"
      ? Clock
      : CircleMinus;
  return (
    <p
      data-testid="closed-login"
      data-closed-reason={handoff.closedReason}
      className="mt-2 flex items-start gap-1.5 text-sm text-muted-foreground"
    >
      <Icon
        aria-hidden="true"
        className={
          done
            ? "mt-0.5 size-4 shrink-0 text-success"
            : "mt-0.5 size-4 shrink-0"
        }
      />
      <span className="min-w-0 break-words">{text}</span>
    </p>
  );
}
