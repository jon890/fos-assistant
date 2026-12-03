"use client";

import { cn } from "cn";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { approveLabel } from "@/lib/approve-label";
import type { ConnectorAction, GrantPeriod } from "@/lib/connector-action";

/** 승인 카드가 보내는 중인 요청의 종류다. */
export type Sending = "approve" | "reject" | "grant" | "conversation" | null;

const GRANT_CHOICES: { period: GrantPeriod; label: string }[] = [
  { period: "HOUR", label: "1시간 동안" },
  { period: "TODAY", label: "오늘 하루" },
  { period: "DAYS_30", label: "30일 동안" },
];

/** 「승인하고 묻지 않기」 단추와 기간 메뉴다. */
function GrantMenu({
  disabled,
  loading,
  onPick,
}: {
  disabled: boolean;
  loading: boolean;
  onPick(period: GrantPeriod): void;
}) {
  return (
    // 모달로 두면 열린 동안 메뉴 바깥을 누른 첫 클릭이 그 자리에 닿지 않는다.
    <DropdownMenu modal={false}>
      <DropdownMenuTrigger asChild>
        <Button
          size="sm"
          variant="ghost"
          className="min-h-11"
          data-testid="approval-grant"
          disabled={disabled}
          loading={loading}
        >
          승인하고 묻지 않기
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="start" aria-label="묻지 않을 기간">
        {GRANT_CHOICES.map((choice) => (
          <DropdownMenuItem
            key={choice.period}
            onSelect={() => onPick(choice.period)}
          >
            {choice.label}
          </DropdownMenuItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

/**
 * 기다리는 줄의 단추 묶음이다. 거절이 왼쪽, 승인이 오른쪽이고 같은 높이와 폭이다. 승인을 넓히면 손이 그쪽으로
 * 쏠린다(warm-companion 스펙 DECISION5). 막힌 줄은 거절 하나가 폭을 채우고, 계속 허용과 묻지 않기는 그 아래에 남는다.
 */
export function ApprovalButtons({
  action,
  blocked,
  busy,
  sending,
  onSend,
}: {
  action: ConnectorAction;
  blocked: boolean;
  busy: boolean;
  sending: Sending;
  onSend(kind: Exclude<Sending, null>, grant: GrantPeriod | null): void;
}) {
  return (
    <>
      <div data-testid="approval-decision" className="grid grid-cols-2 gap-2">
        <Button
          variant="outline"
          className={cn("min-h-11", blocked && "col-span-2")}
          data-testid="approval-reject"
          disabled={busy}
          loading={sending === "reject"}
          onClick={() => onSend("reject", null)}
        >
          그만두기
        </Button>
        {blocked ? null : (
          <Button
            className="min-h-11"
            data-testid="approval-approve"
            disabled={busy}
            loading={sending === "approve"}
            onClick={() => onSend("approve", null)}
          >
            {approveLabel(action)}
          </Button>
        )}
      </div>
      {(action.conversationGrantAllowed || action.grantAllowed) && !blocked ? (
        <div className="flex flex-wrap items-center gap-2">
          {action.conversationGrantAllowed ? (
            // 밖으로 나가는 도구와 금융 도구는 서버가 이 칸을 거짓으로 내서 단추가 없다.
            <Button
              size="sm"
              variant="ghost"
              className="min-h-11"
              data-testid="approval-conversation-grant"
              disabled={busy}
              loading={sending === "conversation"}
              onClick={() => onSend("conversation", null)}
            >
              이 대화에서 계속 허용 (24시간)
            </Button>
          ) : null}
          {action.grantAllowed ? (
            <GrantMenu
              disabled={busy}
              loading={sending === "grant"}
              onPick={(period) => onSend("grant", period)}
            />
          ) : null}
        </div>
      ) : null}
    </>
  );
}
