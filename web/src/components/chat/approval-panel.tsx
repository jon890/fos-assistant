"use client";

import { Button } from "@/components/ui/button";
import type { LoginApproval } from "@/lib/handoff-login";

/** 초를 `m:ss` 로 적는다. */
function clock(seconds: number) {
  const minutes = Math.floor(seconds / 60);
  return `${minutes}:${String(seconds % 60).padStart(2, "0")}`;
}

/**
 * 휴대폰 앱 승인을 기다리는 로그인 카드의 승인 부분이다. 서버가 승인 화면에서 읽은 안내 글과 단추 글을 글자 그대로(Markdown 이나 HTML 로
 * 해석하지 않고) 보이고, 남은 시간을 줄여 보인다. 시간이 지나면 「시간이 지났어요」 와 「다시 요청」 을 보인다. 동작은
 * `docs/features/browser/in-chat-login/design.md` 의 「PR6 승인 화면 읽기」 가 갖는다. 누르기를 받지 않으면 카드 단추와 「다시 요청」 을 그리지
 * 않는다. 누를 수 없는 단추를 보이지 않으려는 것이다.
 */
export function ApprovalPanel({
  approval,
  remainingSeconds,
  expired,
  busy,
  onAction,
  onRetry,
}: {
  approval: LoginApproval;
  remainingSeconds: number | null;
  expired: boolean;
  busy: boolean;
  onAction?: (id: string) => void;
  onRetry?: () => void;
}) {
  if (expired)
    return (
      <div data-testid="login-approval" className="space-y-2">
        <p className="text-sm font-medium">시간이 지났어요</p>
        {onRetry ? (
          <Button size="sm" type="button" disabled={busy} onClick={onRetry}>
            다시 요청
          </Button>
        ) : null}
      </div>
    );
  return (
    <div data-testid="login-approval" className="space-y-2">
      {approval.guide.map((line) => (
        <p key={line} className="text-sm text-muted-foreground">
          {line}
        </p>
      ))}
      {remainingSeconds !== null ? (
        <p
          data-testid="login-approval-remaining"
          className="text-sm tabular-nums"
        >
          남은 시간 {clock(remainingSeconds)}
        </p>
      ) : null}
      {onAction && approval.actions.length > 0 ? (
        <div className="flex flex-wrap gap-2">
          {approval.actions.map((action) => (
            <Button
              key={action.id}
              size="sm"
              type="button"
              variant="outline"
              disabled={busy}
              onClick={() => onAction(action.id)}
            >
              {action.label}
            </Button>
          ))}
        </div>
      ) : null}
    </div>
  );
}
