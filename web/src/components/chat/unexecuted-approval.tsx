"use client";

import { useEffect, useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { approvalArgs, type ConnectorAction } from "@/lib/connector-action";
import { acknowledgeConnectorAction } from "@/lib/connector-action-acknowledge";
import { actionDisplayTitle } from "@/lib/connector-action-title";
import { refusalText } from "@/lib/finished-work";
import { POLICY_DENIED } from "@/lib/work-tree";
import type { ApprovalRetry } from "./use-approval-retry";

/** 시스템이 실행하지 못하고 닫은 승인 줄의 까닭 코드다. 서버의 `ConnectorAction.UNEXECUTED_CODES` 와 같다 */
const UNEXECUTED = new Set([
  "not_executable",
  "hidden_args",
  "connection_changed",
  POLICY_DENIED,
]);

/**
 * 대화 흐름에 「실행하지 못했어요」 카드로 그릴 줄인가. 확인한 줄은 완료 열의 실패라 그리지 않는다. 원고 저장 줄은 원고 카드가 그 결과를
 * 따로 보이므로 여기 들지 않는다.
 */
export function awaitingUnexecuted(
  action: Pick<
    ConnectorAction,
    "status" | "errorCode" | "acknowledgedAt" | "contentDraft"
  >,
): boolean {
  return (
    !action.contentDraft &&
    action.status === "REJECTED" &&
    action.errorCode !== null &&
    UNEXECUTED.has(action.errorCode) &&
    !action.acknowledgedAt
  );
}

/**
 * 사람이 승인을 눌렀거나 연결이 바뀌어 시스템이 실행하지 못한 승인의 카드다(work-tree 스펙 DECISION17, 설계 「대화의 승인 카드」).
 * 제목과 대상, 까닭 한 줄, 「다시 시도」 와 「닫기」 가 있다. 정책이 막았거나 그 일이 아직 돌고 있으면 서버의 `retry` 가 거짓이라
 * 「닫기」 만 있다. 어느 쪽이든 성공하면 줄이 확인되어 흐름에서 빠지고 「할 일」 보드의 완료 열 실패로 옮겨 간다.
 */
export function UnexecutedApprovalCard({
  action,
  retry,
  onChanged,
}: {
  action: ConnectorAction;
  retry: ApprovalRetry | null;
  onChanged(next: ConnectorAction | null): void;
}) {
  const [busy, setBusy] = useState<"retry" | "close" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const target = approvalArgs(action.argsJson)?.rows.find((row) => row.core);
  useEffect(() => retry?.want(), [retry]);
  const canRetry =
    retry !== null &&
    action.errorCode !== POLICY_DENIED &&
    retry.can(action.actionId);

  async function close() {
    if (busy) return;
    setBusy("close");
    setError(null);
    const result = await acknowledgeConnectorAction(action.actionId);
    setBusy(null);
    if (result.ok) return onChanged(result.data);
    setError(result.message);
    onChanged(null);
  }

  async function again() {
    if (busy || !retry) return;
    setBusy("retry");
    setError(null);
    const result = await retry.run(action.actionId);
    setBusy(null);
    if (!result.ok) {
      setError(result.message);
      return;
    }
    onChanged(result.action);
  }

  return (
    <div
      data-testid="unexecuted-approval"
      data-action-id={action.actionId}
      data-refusal={action.errorCode ?? undefined}
      className="flow-card flex flex-col gap-2 rounded-lg border border-border bg-card p-3 text-sm"
    >
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant="outline">실행하지 못했어요</Badge>
        <span className="min-w-0 font-medium break-words whitespace-pre-wrap">
          {actionDisplayTitle(action.title, action.toolName)}
        </span>
      </div>
      {target ? (
        <p className="break-words whitespace-pre-wrap text-muted-foreground">
          {target.value}
        </p>
      ) : null}
      <p data-testid="unexecuted-reason">
        {refusalText(action.errorCode ?? "")}
      </p>
      {/* 「닫기」 를 앞에 둔다. 「다시 시도」 는 작업 트리 응답 뒤에 생겨 뒤에 붙으므로 「닫기」 자리를 밀지 않는다(rule-61). */}
      <div className="flex flex-wrap gap-x-2 gap-y-3">
        <Button
          size="sm"
          variant="ghost"
          loading={busy === "close"}
          disabled={busy !== null}
          onClick={() => void close()}
        >
          닫기
        </Button>
        {canRetry ? (
          <Button
            size="sm"
            variant="outline"
            loading={busy === "retry"}
            disabled={busy !== null}
            onClick={() => void again()}
          >
            다시 시도
          </Button>
        ) : null}
      </div>
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
    </div>
  );
}
