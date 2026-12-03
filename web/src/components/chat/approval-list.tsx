"use client";

import { useEffect, useState, type ReactNode } from "react";
import { ApprovalCard } from "@/components/chat/approval-card";
import { ApprovalGroup } from "@/components/chat/approval-group";
import { grouped } from "@/components/chat/approval-grouping";
import { ContentDraftSaveCard } from "@/components/chat/content-draft-save-card";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  bulkApprovable,
  readConnectorActions,
  type ConnectorAction,
} from "@/lib/connector-action";
import { useBulkApproval } from "@/components/chat/approval-bulk";
import { awaitingAcknowledge } from "@/components/chat/unknown-acknowledge";
import { useContentDraftJobs } from "@/components/chat/use-content-draft-jobs";
import {
  isContentDraftTerminal,
  type ContentDraftJobStatus,
} from "@/lib/content-draft-snapshot";

/** 카드로 보이는 상태다. 끝난 줄의 결과는 알림 줄과 답으로 이미 대화에 있다. 원고 저장 줄은 끝나도 보이되 처음부터 끝나 있던 줄은 접어 둔다. */
const SHOWN = ["PENDING", "EXECUTING", "UNKNOWN", "WAITING"];

const NONE: ReadonlySet<string> = new Set();
const NO_ANSWERS: ReadonlySet<number> = new Set();

/** `ok` 는 이 대화의 읽기에 한 번이라도 성공했는지다. 실패한 첫 읽기는 빈 목록으로 둔다. */
type Loaded = {
  conversationId: string;
  actions: ConnectorAction[];
  ok: boolean;
};

/**
 * 그 대화의 승인 카드를 읽고 대화 흐름에 그릴 영역을 만든다. 동작은 `docs/features/connectors/connector-policy/README.md` 의 「화면」 이 갖는다.
 *
 * <p>상태(읽은 줄, 펼친 묶음, 「모두 승인」 진행, 닫은 카드, 원고 저장)는 대화 화면이 이 훅으로 든다. 패널을 닫거나 탭을 옮겨도 「모두 승인」 이 끝까지 돌고 펼친 묶음이 남는다. 같은 도구로 기다리는 줄이 여럿이면 `ApprovalGroup` 한 묶음으로 보인다.
 * <p>승인 카드는 늘 대화 흐름에 보인다(사용자 2026-12-03). `attached` 의 줄은 맡긴 일 카드 안에 `renderAttached` 로, 그 줄을 띄운 답(`rootExecutionId`)이 `shownAnswers` 에 있으면 그 답 아래에 `renderForAnswer` 로, 나머지는 대화 맨 아래 `view` 로 그린다. 옆 패널에는 지난 저장(`history`)만 남는다.
 * <p>대화나 `refreshKey` 가 바뀌면 다시 읽는다. 새 승인 줄이 보여도 옆 패널을 열지 않는다(user-browser spec REQ9 개정, 사용자 2026-12-02). 그릴 것이 없으면 `view` 와 `history` 가 null 이고, `executing` 은 실행 중인 줄의 플러그인이다. 읽지 못해도 대화를 막지 않게 앞 목록을 둔다.
 */
export function useApprovalList({
  conversationId,
  refreshKey,
  attached = NONE,
  shownAnswers = NO_ANSWERS,
  onChanged,
}: {
  conversationId: string | null;
  refreshKey: number;
  attached?: ReadonlySet<string>;
  /** 지금 대화 안에 보이는 답의 실행 번호다. 그 답이 띄운 줄은 그 답 아래에 그린다 */
  shownAnswers?: ReadonlySet<number>;
  /** 승인이나 거절이 성공해 줄이 바뀌면 부른다. 기본 대화가 다른 대화의 기다리는 수를 다시 읽는다 */
  onChanged?: () => void;
}): {
  /** 답에도 맡긴 일 카드에도 붙지 않은 줄이다. 대화 맨 아래에 그린다 */
  view: ReactNode;
  /** 처음부터 끝나 있던 원고 저장과 그 펼치기 단추다. 옆 패널이 지난 작업으로 보인다 */
  history: ReactNode;
  count: number;
  ready: boolean;
  executing: string[];
  /** 보이는 승인 줄 전부다. 브라우저 카드와 상태 줄이 답마다 기다림을 정할 때 읽는다 */
  actions: ConnectorAction[];
  renderAttached: (actionId: string) => ReactNode;
  renderForAnswer: (executionId: number | null | undefined) => ReactNode;
  /** 대화 흐름에 그린 줄이 바뀌면 바뀌는 값이다. 맨 아래 따라가기가 카드의 높이도 본다 */
  version: string;
} {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  /** 이미 처리된 요청을 만난 카드가 다시 읽기를 청한 횟수다 */
  const [reloads, setReloads] = useState(0);
  /** 사용자가 닫은 카드다. 서버 상태를 바꾸지 않으므로 새로 고치면 다시 보인다 */
  const [dismissed, setDismissed] = useState<string[]>([]);
  /** 펼친 묶음의 key 다. 묶음이 다시 그려지거나 한 장이 됐다가 다시 묶여도 펼친 상태가 남는다 */
  const [expanded, setExpanded] = useState<string[]>([]);
  /** 카드가 혼자 승인이나 거절을 보내는 중인 줄이다. 그 줄이 든 묶음의 「모두 승인」 을 막는다 */
  const [sending, setSending] = useState<string[]>([]);
  /** 이 화면에서 끝나지 않은 상태로 본 원고 줄이다. 그 줄은 끝나도 결과를 보이게 펼쳐 둔다 */
  const [live, setLive] = useState<string[]>([]);
  /** 처음부터 끝나 있던 원고 카드를 펼친 대화다. 대화를 열 때마다 지난 저장 카드가 쌓이지 않게 접어 둔다 */
  const [openedFor, setOpenedFor] = useState<string | null>(null);
  const jobs = useContentDraftJobs(conversationId, refreshKey + reloads);
  const bulk = useBulkApproval(replace, () => setReloads((count) => count + 1));
  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    void readConnectorActions(conversationId).then((result) => {
      if (stale) return;
      // 한 번 못 읽었다고 떠 있던 카드를 치우지 않는다. 같은 대화의 앞선 목록을 그대로 둔다.
      setLoaded((current) =>
        result.ok
          ? { conversationId, actions: result.data, ok: true }
          : current?.conversationId === conversationId
            ? current
            : { conversationId, actions: [], ok: false },
      );
    });
    return () => {
      stale = true;
    };
  }, [conversationId, refreshKey, reloads]);

  function replace(next: ConnectorAction) {
    onChanged?.();
    setLoaded(
      (current) =>
        current && {
          ...current,
          // 승인과 거절 응답은 대화를 몰라 요청한 에이전트를 싣지 않는다. 앞 값을 지킨다.
          actions: current.actions.map((action) =>
            action.actionId === next.actionId
              ? { ...next, requestedBy: next.requestedBy ?? action.requestedBy }
              : action,
          ),
        },
    );
  }

  function changed(next: ConnectorAction | null) {
    bulk.clearError();
    if (next) replace(next);
    else setReloads((count) => count + 1);
    if (!next) onChanged?.();
  }

  // 진행 중으로 본 원고 줄을 그리는 동안 더한다. 받은 목록에서 바로 정해지는 값이라 effect 를 거치지 않는다.
  const running = [
    ...(loaded?.actions ?? []).flatMap((action) =>
      action.contentDraft && !isContentDraftTerminal(action.contentDraft.status)
        ? [action.actionId]
        : [],
    ),
    ...jobs.items.flatMap((job) =>
      isContentDraftTerminal(job.status) ? [] : [job.actionId],
    ),
  ];
  if (running.some((id) => !live.includes(id)))
    setLive([...new Set([...live, ...running])]);
  const finishedOpen = openedFor === conversationId;

  /** 처음 본 때부터 끝나 있던 원고 줄이다. 펼치기 전에는 그리지 않는다. */
  function finished(actionId: string, status: ContentDraftJobStatus) {
    return isContentDraftTerminal(status) && !live.includes(actionId);
  }

  function dismiss(actionId: string) {
    setDismissed((current) => [...current, actionId]);
  }

  /**
   * 「모두 승인」 이 보내는 줄과 카드가 혼자 보내는 중인 줄을 막는다. 카드의 「보내는 중」 은 카드 안의 상태라 패널을 닫거나
   * 탭을 옮겨 카드가 다시 만들어지면 사라지므로, 이 훅이 든 목록으로도 막아 같은 줄을 두 번 보내지 않게 한다.
   */
  function locked(actionId: string) {
    return bulk.locked(actionId) || sending.includes(actionId);
  }

  function sendingChange(actionId: string, on: boolean) {
    setSending((current) =>
      on
        ? [...current, actionId]
        : current.filter((value) => value !== actionId),
    );
  }

  // 앞선 대화에서 읽은 줄을 다른 대화에 그리지 않는다.
  const all =
    loaded !== null && loaded.conversationId === conversationId
      ? loaded.actions.filter(
          (action) =>
            // 주인이 확인한 결과를 모르는 일반 줄은 끝난 줄처럼 그리지 않는다. 원고 줄은 끝난 저장으로 남는다.
            !(action.acknowledgedAt && !action.contentDraft) &&
            (SHOWN.includes(action.status) ||
              action.contentDraft ||
              // 그만둔 맡긴 일 카드는 거절된 승인을 그 카드 안에 남긴다(single-chat-ui spec REQ9).
              (action.status === "REJECTED" &&
                attached.has(action.actionId))) &&
            !dismissed.includes(action.actionId),
        )
      : [];
  const actions = all.filter((action) => !attached.has(action.actionId));
  /** 맡긴 일 카드 안에 그 줄 하나를 그린다. 보일 줄이 아니면 null 이다. */
  const renderAttached = (actionId: string): ReactNode => {
    const action = all.find((row) => row.actionId === actionId);
    return action ? (
      <ApprovalCard
        key={action.actionId}
        action={action}
        locked={locked(action.actionId)}
        onSendingChange={(on) => sendingChange(action.actionId, on)}
        onChanged={changed}
        onDismiss={() => dismiss(action.actionId)}
      />
    ) : null;
  };
  // 확인하지 않은 결과를 모르는 원고 줄은 기다림으로 세므로 접지 않는다.
  const finishedActions = actions.filter(
    (action) =>
      action.contentDraft &&
      !awaitingAcknowledge(action) &&
      finished(action.actionId, action.contentDraft.status),
  );
  // 승인 줄 목록에 없는 원고 job 만 카드로 더한다. 같은 actionId 는 한 장만 그린다.
  const seen = new Set([
    ...dismissed,
    ...(loaded?.conversationId === conversationId
      ? loaded.actions.map((action) => action.actionId)
      : []),
  ]);
  const jobOnly = jobs.items.filter(
    (job) => !seen.has(job.actionId) && (seen.add(job.actionId), true),
  );
  const finishedJobs = jobOnly.filter((job) =>
    finished(job.actionId, job.status),
  );
  const hiddenCount = finishedActions.length + finishedJobs.length;
  // 끝난 원고는 대화에서 빼고 옆 패널의 지난 저장으로 둔다. 나머지 줄은 그 줄을 띄운 답 아래나 대화 맨 아래에 그린다.
  const flowActions = actions.filter(
    (action) => !finishedActions.includes(action),
  );
  const flowJobs = jobOnly.filter((job) => !finishedJobs.includes(job));
  const answerOf = (action: ConnectorAction) =>
    typeof action.rootExecutionId === "number" &&
    shownAnswers.has(action.rootExecutionId)
      ? action.rootExecutionId
      : null;
  const looseActions = flowActions.filter(
    (action) => answerOf(action) === null,
  );
  const ready =
    loaded !== null && loaded.conversationId === conversationId && loaded.ok;
  const count = flowActions.length + flowJobs.length;
  const executing = all.flatMap((a) =>
    a.status === "EXECUTING" && !a.contentDraft ? [a.connectorId] : [],
  );
  const version = flowActions
    .map((action) => `${action.actionId}:${action.status}:${answerOf(action)}`)
    .concat(flowJobs.map((job) => `${job.actionId}:${job.status}`))
    .join(",");

  /** 줄을 묶음으로 그린다. 묶음 key 앞에 그린 자리를 붙여 다른 답 아래의 같은 도구 묶음과 펼침, 「모두 승인」 이 섞이지 않게 한다. */
  const cards = (place: string, rows: ConnectorAction[]) =>
    grouped(rows).map(({ key: groupKey, actions: group }) => {
      const key = `${place}:${groupKey}`;
      return group.length === 1 ? (
        <ApprovalCard
          key={group[0].actionId}
          action={group[0]}
          locked={locked(group[0].actionId)}
          onSendingChange={(on) => sendingChange(group[0].actionId, on)}
          onChanged={changed}
          onDismiss={() => dismiss(group[0].actionId)}
        />
      ) : (
        <ApprovalGroup
          key={key}
          actions={group}
          open={expanded.includes(key)}
          onOpenChange={(open) =>
            setExpanded((current) =>
              open
                ? [...current, key]
                : current.filter((value) => value !== key),
            )
          }
          bulk={group.every(bulkApprovable)}
          approvingAll={bulk.bulkKey === key}
          approveAllDisabled={
            bulk.bulkKey !== null ||
            group.some((action) => sending.includes(action.actionId))
          }
          onApproveAll={() => void bulk.approveAll(key, group)}
          locked={locked}
          onSendingChange={sendingChange}
          onChanged={changed}
          onDismiss={dismiss}
        />
      );
    });
  const bulkError = bulk.error ? (
    <Notice variant="error" role="alert" data-testid="approval-bulk-error">
      {bulk.error}
    </Notice>
  ) : null;
  // 「모두 승인」 의 오류는 그 묶음이 있는 자리에 보인다. 묶음이 사라졌으면 맨 아래에 보인다.
  const errorPlace = bulk.errorKey?.split(":")[0] ?? null;
  const errorAnswer =
    errorPlace !== null &&
    flowActions.some((action) => String(answerOf(action)) === errorPlace)
      ? errorPlace
      : null;

  /** 그 답이 띄운 줄을 답 아래에 그린다. 없으면 null 이다. */
  const renderForAnswer = (executionId: number | null | undefined) => {
    if (typeof executionId !== "number") return null;
    const mine = flowActions.filter(
      (action) => answerOf(action) === executionId,
    );
    if (mine.length === 0) return null;
    return (
      <div
        key="answer-approvals"
        data-testid="answer-approvals"
        data-approvals-in-flow="true"
        role="region"
        aria-label="이 답이 승인을 기다리는 동작"
        className="mt-2 flex flex-col gap-3"
      >
        {errorAnswer === String(executionId) ? bulkError : null}
        {cards(String(executionId), mine)}
      </div>
    );
  };

  const looseError = bulkError !== null && errorAnswer === null;
  const view =
    conversationId === null ||
    (looseActions.length === 0 &&
      flowJobs.length === 0 &&
      !looseError) ? null : (
      <div
        key="approval-list"
        data-testid="approval-list"
        data-approvals-in-flow="true"
        role="region"
        aria-label="승인을 기다리는 동작"
        className="flex flex-col gap-3"
      >
        {looseError ? bulkError : null}
        {cards("loose", looseActions)}
        {flowJobs.map((job) => draftJobCard(job))}
      </div>
    );

  function draftJobCard(job: (typeof jobOnly)[number]) {
    return (
      <ContentDraftSaveCard
        key={job.actionId}
        action={{ actionId: job.actionId, status: "PENDING" }}
        draft={{
          ...job,
          conversationId: conversationId ?? "",
          errorCode: null,
        }}
        onChanged={() => changed(null)}
        onDismiss={() => dismiss(job.actionId)}
      />
    );
  }

  const history =
    conversationId === null ||
    (hiddenCount === 0 && jobs.next === null) ? null : (
      <div data-testid="content-draft-history" className="flex flex-col gap-3">
        {finishedOpen ? cards("history", finishedActions) : null}
        {finishedOpen ? finishedJobs.map((job) => draftJobCard(job)) : null}
        {!finishedOpen ? (
          <div>
            <Button
              size="sm"
              variant="ghost"
              data-testid="content-draft-finished"
              onClick={() => setOpenedFor(conversationId)}
            >
              {hiddenCount > 0
                ? `끝난 저장 ${hiddenCount}건 보기`
                : "이전 저장 보기"}
            </Button>
          </div>
        ) : null}
        {finishedOpen && jobs.next !== null ? (
          <div>
            <Button
              size="sm"
              variant="ghost"
              data-testid="content-draft-more"
              loading={jobs.loadingMore}
              onClick={() => void jobs.loadMore()}
            >
              이전 저장 더 보기
            </Button>
          </div>
        ) : null}
      </div>
    );
  return {
    view,
    history,
    count,
    ready,
    executing,
    actions: all,
    renderAttached,
    renderForAnswer,
    version,
  };
}
