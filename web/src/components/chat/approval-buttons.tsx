"use client";

import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { approveLabel } from "@/lib/approve-label";
import type { ConnectorAction } from "@/lib/connector-action";

/** 승인 카드가 보내는 중인 요청의 종류다. */
export type Sending = "approve" | "reject" | null;

/**
 * 기다리는 줄의 단추 묶음이다. 거절이 왼쪽, 승인이 오른쪽이고 같은 높이와 폭이다. 승인을 넓히면 손이 그쪽으로
 * 쏠린다(warm-companion 스펙 DECISION5). 막힌 줄은 거절 하나가 폭을 채운다.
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
  onSend(kind: Exclude<Sending, null>): void;
}) {
  return (
    <div data-testid="approval-decision" className="grid grid-cols-2 gap-2">
      <Button
        variant="outline"
        className={cn("min-h-11", blocked && "col-span-2")}
        data-testid="approval-reject"
        disabled={busy}
        loading={sending === "reject"}
        onClick={() => onSend("reject")}
      >
        그만두기
      </Button>
      {blocked ? null : (
        <Button
          className="min-h-11"
          data-testid="approval-approve"
          disabled={busy}
          loading={sending === "approve"}
          onClick={() => onSend("approve")}
        >
          {approveLabel(action)}
        </Button>
      )}
    </div>
  );
}
