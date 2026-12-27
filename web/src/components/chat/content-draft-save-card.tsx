"use client";

import { useCallback, useEffect, useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import type {
  ConnectorAction,
  ConnectorActionStatus,
} from "@/lib/connector-action";
import {
  CONTENT_DRAFT_GONE_CODES,
  isContentDraftTerminal,
  readContentDraftJob,
  type ContentDraftJobStatus,
  type ContentDraftSummary,
} from "@/lib/content-draft-snapshot";
import {
  UNKNOWN_DRAFT_NOTICE,
  UnknownAcknowledge,
  awaitingAcknowledge,
} from "@/components/chat/unknown-acknowledge";
import { FAILURE_REASONS } from "@/lib/content-draft-failure";

/** 화면이 열린 동안 저장 중인 job 을 다시 읽는 간격이다. */
const POLL_MS = 3000;

/** job 이 아직 시작 전이면 저장 줄의 상태로 카드를 정한다. */
const FROM_ACTION: Record<ConnectorActionStatus, ContentDraftJobStatus> = {
  PENDING: "PREVIEW_READY",
  EXECUTING: "DISPATCHED",
  SUCCEEDED: "SUCCEEDED",
  FAILED: "FAILED",
  UNKNOWN: "UNKNOWN",
  // 원고 저장은 사람 기다림이 되지 않는다. 생기면 결과를 모르는 것으로 둔다.
  WAITING: "UNKNOWN",
  REJECTED: "STALE",
  EXPIRED: "STALE",
};

const SAVING = ["info", "임시저장하는 중이에요."] as const;
const RESULTS: Partial<
  Record<
    ContentDraftJobStatus,
    readonly ["info" | "success" | "warning" | "error", string]
  >
> = {
  // 브라우저 차례를 기다리거나 브라우저를 쓸 수 없어 아직 시작하지 못한 상태다.
  PREVIEW_READY: [
    "info",
    "아직 임시저장을 시작하지 않았어요. 계속 이 상태라면 잠시 뒤 같은 원고를 다시 저장해 달라고 해 주세요.",
  ],
  DISPATCHED: SAVING,
  SAVING,
  SUCCEEDED: [
    "success",
    "임시저장했어요. 블로그의 임시저장 글에서 확인해 주세요.",
  ],
  FAILED: ["error", "지금은 저장할 수 없어요. 원고는 그대로 남아 있어요."],
  // 결과를 모를 때 다시 저장하면 같은 글이 두 번 남을 수 있다. 확인할 곳만 알린다.
  UNKNOWN: [
    "warning",
    "임시저장했는지 확인하지 못했어요. 블로그의 임시저장 글에서 직접 확인해 주세요.",
  ],
  STALE: [
    "warning",
    "원고가 바뀌었거나 볼 수 없어요. 새 미리보기를 만들어 주세요.",
  ],
};

/** 저장 기능이 꺼져 실행 없이 거절된 줄이다. 새 미리보기를 만들어도 같은 거절이라 다시 만들라고 하지 않는다. */
const UNSUPPORTED = [
  "warning",
  "지금은 저장할 수 없어요. 원고는 그대로 남아 있어요.",
] as const;

/**
 * 저장 중인 job 을 화면이 열린 동안 GET 으로만 다시 읽는다. 끝난 상태가 오면 `polling` 이 거짓이 되어 멈춘다.
 * 원고가 바뀌었거나 남의 것이면 STALE 로 본다.
 */
function useJobPolling(
  polling: boolean,
  { conversationId, draftId, snapshotId }: ContentDraftSummary,
  /** `useCallback([])` 로 만들어 바뀌지 않는다 */
  setJob: (status: ContentDraftJobStatus, errorReason: string | null) => void,
) {
  useEffect(() => {
    if (!polling) return;
    let stopped = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    async function tick() {
      const result = await readContentDraftJob({
        conversationId,
        draftId,
        snapshotId,
      });
      if (stopped) return;
      if (result.ok) setJob(result.data.status, result.data.errorReason);
      else if (CONTENT_DRAFT_GONE_CODES.includes(result.code))
        setJob("STALE", null);
      timer = setTimeout(() => void tick(), POLL_MS);
    }
    void tick();
    return () => {
      stopped = true;
      clearTimeout(timer);
    };
  }, [polling, conversationId, draftId, snapshotId, setJob]);
}

/**
 * 원고 임시저장의 진행과 결과를 보이는 카드다. 저장은 승인 없이 시작하므로 승인과 거절 단추가 없다.
 *
 * <p>job 을 GET 으로만 읽고 끝난 상태가 되면 멈춘다. 저장을 다시 보내는 단추는 어느 상태에도 없다. jobId, 오류 code,
 * snapshotHash 같은 내부 값은 그리지 않는다.
 */
export function ContentDraftSaveCard({
  action: { actionId, status: actionStatus, acknowledgedAt },
  draft,
  onChanged,
  onDismiss,
}: {
  /** job 만 있는 줄은 job 상태가 카드를 정하므로 `status` 에 `PENDING` 을 넘긴다. */
  action: Pick<ConnectorAction, "actionId" | "status" | "acknowledgedAt">;
  draft: ContentDraftSummary;
  onChanged(next: ConnectorAction | null): void;
  onDismiss(): void;
}) {
  const [job, setJobStatus] = useState<ContentDraftJobStatus | null>(null);
  const [jobReason, setJobReason] = useState<string | null>(null);
  const setJob = useCallback(
    (next: ContentDraftJobStatus, reason: string | null) => {
      setJobStatus(next);
      setJobReason(reason);
    },
    [],
  );
  const base =
    draft.status === "PREVIEW_READY" ? FROM_ACTION[actionStatus] : draft.status;
  const status = job && !isContentDraftTerminal(base) ? job : base;
  useJobPolling(!isContentDraftTerminal(status), draft, setJob);

  // 폴링으로 끝난 상태는 그 응답의 사유를, 처음부터 끝난 줄은 요약의 사유를 쓴다.
  const errorReason =
    job && !isContentDraftTerminal(base) ? jobReason : draft.errorReason;
  const reason =
    status === "FAILED" && errorReason
      ? FAILURE_REASONS[errorReason]
      : undefined;
  // 결과를 모르는 승인 줄은 확인할 때까지 기다림으로 센다. job 이 뒤늦게 끝났으면 그 결과 글을 그대로 둔다.
  const ackable = awaitingAcknowledge({ status: actionStatus, acknowledgedAt });
  const notice =
    status === "STALE" && draft.errorCode === "not_executable"
      ? UNSUPPORTED
      : ackable && status === "UNKNOWN"
        ? (["warning", UNKNOWN_DRAFT_NOTICE] as const)
        : RESULTS[status];
  const result =
    notice && reason
      ? ([notice[0], `${notice[1]} ${reason}`] as const)
      : notice;

  return (
    <section
      data-testid="content-draft-card"
      data-status={status}
      className="flow-card flex min-w-0 flex-col gap-3 rounded-lg border border-border bg-card p-4 shadow-card"
    >
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="text-sm font-medium">블로그 임시저장</h3>
        {status === "STALE" ? null : (
          <Badge variant="outline" data-testid="content-draft-revision">
            원고 {draft.revision}번째 버전
          </Badge>
        )}
      </div>
      {result ? (
        <Notice
          variant={result[0]}
          role="status"
          data-testid="content-draft-result"
        >
          {result[1]}
        </Notice>
      ) : null}
      {ackable ? (
        <UnknownAcknowledge
          actionId={actionId}
          testId="content-draft-acknowledge"
          onChanged={(next) => {
            // 바뀐 줄을 넘겨 기본 대화가 기다림 셈을 다시 읽게 하고, 이 화면에서는 카드를 닫는다.
            onChanged(next);
            if (next) onDismiss();
          }}
        />
      ) : isContentDraftTerminal(status) ? (
        <div>
          <Button
            size="sm"
            variant="outline"
            data-testid="content-draft-dismiss"
            onClick={onDismiss}
          >
            닫기
          </Button>
        </div>
      ) : null}
    </section>
  );
}
