"use client";

import { Smartphone } from "lucide-react";
import { Button } from "@/components/ui/button";
import { approvalActionText, type LoginApproval } from "@/lib/handoff-login";
import { BRAND_BUTTON, LARGE_OUTLINE } from "./login-card-parts";

/** 초를 `m:ss` 로 적는다. */
function clock(seconds: number) {
  const minutes = Math.floor(seconds / 60);
  return `${minutes}:${String(seconds % 60).padStart(2, "0")}`;
}

/** 휴대폰 그림이다. 서비스 색 고리가 퍼지며 기다리는 중임을 보인다. 줄인 움직임 설정이면 고리를 그리지 않는다. */
function PhonePulse() {
  return (
    <span
      aria-hidden="true"
      className="relative mx-auto grid size-18 place-items-center"
    >
      <span className="absolute inset-0 animate-ping rounded-full border-2 border-(--mark-ring) opacity-40 motion-reduce:hidden" />
      <span className="grid size-16 place-items-center rounded-full bg-muted text-(--mark-ring)">
        <Smartphone className="size-8" />
      </span>
    </span>
  );
}

/**
 * 휴대폰 앱 승인을 기다리는 로그인 카드의 승인 부분이다. 서버가 승인 화면에서 읽은 안내 글과 단추 글을 글자 그대로(Markdown 이나 HTML 로
 * 해석하지 않고) 보이고, 남은 시간을 줄여 보인다. 시간이 지나면 「시간이 지났어요」 와 「다시 요청」 을 보인다. 동작은
 * `docs/features/browser/in-chat-login/design.md` 의 「PR6 승인 화면 읽기」 가, 모양은 「로그인 카드 모양(시안 B)」 이 갖는다. 승인 화면을
 * 읽지 못했으면(`approval` 이 없으면) 휴대폰 그림과 기본 안내만 보인다. 누르기를 받지 않으면 카드 단추와 「다시 요청」 을 그리지 않는다. 누를 수
 * 없는 단추를 보이지 않으려는 것이다.
 */
export function ApprovalPanel({
  approval,
  remainingSeconds,
  expired,
  busy,
  onAction,
  onRetry,
}: {
  approval: LoginApproval | null;
  remainingSeconds: number | null;
  expired: boolean;
  busy: boolean;
  onAction?: (id: string) => void;
  onRetry?: () => void;
}) {
  const testId = approval ? "login-approval" : undefined;
  if (approval && expired)
    return (
      <div data-testid={testId} className="space-y-3 text-center">
        <p className="text-lg font-bold">시간이 지났어요</p>
        <p className="text-sm text-muted-foreground">
          다시 요청하면 휴대폰에 승인 알림이 다시 가요.
        </p>
        {onRetry ? (
          <Button
            type="button"
            className={BRAND_BUTTON}
            disabled={busy}
            onClick={onRetry}
          >
            다시 요청
          </Button>
        ) : null}
      </div>
    );
  const [heading, ...rest] = approval?.guide.length
    ? approval.guide
    : ["휴대폰에서 승인해 주세요"];
  return (
    <div data-testid={testId} className="space-y-3">
      <div className="space-y-1.5 text-center">
        <PhonePulse />
        <p className="pt-1 text-lg font-bold">{heading}</p>
        {rest.map((line) => (
          <p key={line} className="text-sm text-foreground-soft">
            {line}
          </p>
        ))}
        {approval ? null : (
          <p className="text-sm text-foreground-soft">
            승인했으면 「로그인을 마쳤어요」를 눌러 주세요.
          </p>
        )}
        {remainingSeconds !== null ? (
          <p
            data-testid="login-approval-remaining"
            className="inline-flex items-center gap-1.5 pt-1 text-base font-bold tabular-nums text-muted-foreground"
          >
            남은 시간 {clock(remainingSeconds)}
          </p>
        ) : null}
      </div>
      {onAction && approval && approval.actions.length > 0 ? (
        <div className="space-y-2">
          {approval.actions.map((action) => (
            <Button
              key={action.id}
              type="button"
              variant="outline"
              // 화면 글은 자르지 않고 줄을 바꿔 다 보인다
              className={`${LARGE_OUTLINE} h-auto min-h-12 justify-center py-2.5 text-center whitespace-normal`}
              disabled={busy}
              onClick={() => onAction(action.id)}
            >
              {approvalActionText(action)}
            </Button>
          ))}
        </div>
      ) : null}
    </div>
  );
}
