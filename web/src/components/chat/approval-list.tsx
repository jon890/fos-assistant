"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { ApprovalCard } from "@/components/chat/approval-card";
import { ApprovalGroup } from "@/components/chat/approval-group";
import { ContentDraftSaveCard } from "@/components/chat/content-draft-save-card";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import {
  approveConnectorAction,
  bulkApprovable,
  readConnectorActions,
  type ConnectorAction,
} from "@/lib/connector-action";
import { useContentDraftJobs } from "@/components/chat/use-content-draft-jobs";
import {
  isContentDraftTerminal,
  type ContentDraftJobStatus,
} from "@/lib/content-draft-snapshot";

/** 카드로 보이는 상태다. 끝난 줄의 결과는 알림 줄과 답으로 이미 대화에 있다. 원고 저장 줄은 끝나도 보이되 처음부터 끝나 있던 줄은 접어 둔다. */
const SHOWN = ["PENDING", "EXECUTING", "UNKNOWN", "WAITING"];

const NONE: ReadonlySet<string> = new Set();

/** 「모두 승인」 이 다음 건으로 넘어가는 결과다. 그 밖의 결과(실패, 모름, 실행하지 않음)를 만나면 멈춘다. */
const CONTINUE = ["SUCCEEDED", "EXECUTING"];

/** `ok` 는 이 대화의 읽기에 한 번이라도 성공했는지다. 실패한 첫 읽기는 빈 목록으로 둔다. */
type Loaded = {
  conversationId: string;
  actions: ConnectorAction[];
  ok: boolean;
};

/**
 * 기다리는 줄은 같은 플러그인의 같은 도구끼리 묶는다. 묶음의 자리는 그 도구가 처음 나온 자리다.
 * 실행 중이거나 결과를 모르는 줄과 도구 이름이 없는 줄, 원고 저장 줄과 금융 줄은 한 장씩 둔다. 이름 없는 줄을 제목으로 묶으면 다른 도구가
 * 한 묶음에 섞일 수 있다.
 */
function grouped(
  actions: ConnectorAction[],
): { key: string; actions: ConnectorAction[] }[] {
  const groups = new Map<string, ConnectorAction[]>();
  const order: { key: string; actions: ConnectorAction[] }[] = [];
  for (const action of actions) {
    if (
      action.status !== "PENDING" ||
      action.toolName === null ||
      action.contentDraft ||
      action.financial != null ||
      action.limitChange != null ||
      action.risk === "FINANCIAL" ||
      action.risk === "PURCHASE"
    ) {
      order.push({ key: action.actionId, actions: [action] });
      continue;
    }
    const key = `${action.connectorId}\u0000${action.toolName}`;
    const group = groups.get(key);
    if (group) {
      group.push(action);
      continue;
    }
    const created = [action];
    groups.set(key, created);
    order.push({ key, actions: created });
  }
  return order;
}

/**
 * 묶음의 「모두 승인」 을 보낸다.
 *
 * <p>건마다 차례로 승인 요청을 보내고 기간은 싣지 않는다. 요청이 실패하거나, 실행했다고 볼 수 없는 결과가 오면
 * 거기서 멈추고 오류를 남긴다. 보내는 동안 그 묶음의 줄은 `locked` 가 참이다. 앞 건이 끝나 묶음이 한 장으로
 * 바뀌어도 남은 줄의 단추가 막혀 있다.
 */
function useBulkApproval(
  replace: (next: ConnectorAction) => void,
  reload: () => void,
) {
  const [bulk, setBulk] = useState<{ key: string; actionIds: string[] } | null>(
    null,
  );
  const [error, setError] = useState<string | null>(null);

  async function approveAll(key: string, group: ConnectorAction[]) {
    if (bulk) return;
    setBulk({ key, actionIds: group.map((action) => action.actionId) });
    setError(null);
    for (const action of group) {
      const result = await approveConnectorAction(action.actionId, null);
      if (!result.ok) {
        setError(result.message);
        reload();
        break;
      }
      replace(result.data);
      if (!CONTINUE.includes(result.data.status)) {
        setError(
          "한 건이 끝나지 않아 나머지는 승인하지 않았어요. 남은 건을 확인해 주세요.",
        );
        break;
      }
    }
    setBulk(null);
  }

  return {
    bulkKey: bulk?.key ?? null,
    locked: (actionId: string) => bulk?.actionIds.includes(actionId) ?? false,
    error,
    clearError: () => setError(null),
    approveAll,
  };
}

/**
 * 그 대화의 승인 카드를 읽고 옆 패널의 「할 일」 탭에 그릴 영역을 만든다. 동작은 `docs/features/connector-policy.md` 의 「화면」 이 갖는다.
 *
 * <p>상태(읽은 줄, 펼친 묶음, 「모두 승인」 진행, 닫은 카드, 원고 저장)는 대화 화면이 이 훅으로 든다. 패널을 닫거나 탭을 옮겨도 「모두 승인」 이 끝까지 돌고 펼친 묶음이 남는다. 같은 도구로 기다리는 줄이 여럿이면 `ApprovalGroup` 한 묶음으로 보인다.
 * <p>`attached` 의 줄은 맡긴 일 카드 안에 그리므로 이 영역과 수에서 빼고 `renderAttached` 로 그 카드에 그린다(mobile-default-chat spec DECISION19).
 * <p>대화나 `refreshKey` 가 바뀌면 다시 읽는다. 처음 성공한 읽기의 번호에 없는 `PENDING` 줄이 보이면 `onFresh` 를 부른다. 보일 줄이 없으면 `view` 가 null 이고, `executing` 은 실행 중인 줄의 플러그인이다. 읽지 못해도 대화를 막지 않게 앞 목록을 둔다.
 */
export function useApprovalList({
  conversationId,
  refreshKey,
  onFresh,
  attached = NONE,
}: {
  conversationId: string | null;
  refreshKey: number;
  onFresh: () => void;
  attached?: ReadonlySet<string>;
}): {
  view: ReactNode;
  count: number;
  ready: boolean;
  executing: string[];
  renderAttached: (actionId: string) => ReactNode;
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
  /** 처음 성공한 읽기부터 본 줄 번호다. 여기에 없는 `PENDING` 줄이 새 승인이다. */
  const seenIds = useRef<{ conversationId: string; ids: Set<string> } | null>(
    null,
  );
  const onFreshRef = useRef(onFresh);
  useEffect(() => {
    onFreshRef.current = onFresh;
  }, [onFresh]);

  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    void readConnectorActions(conversationId).then((result) => {
      const known =
        seenIds.current?.conversationId === conversationId
          ? seenIds.current.ids
          : null;
      if (stale) {
        // 다음 읽기가 앞질러 버려진 첫 읽기도 그때 이미 있던 줄을 알려 준다. 새 승인 판정의 기준이 아직 없을 때만 쓴다.
        // 그러지 않으면 첫 읽기 중에 온 승인 사건이 다음 읽기를 첫 읽기로 만들어 새 승인을 이미 있던 것으로 본다.
        if (result.ok && known === null)
          seenIds.current = {
            conversationId,
            ids: new Set(result.data.map((action) => action.actionId)),
          };
        return;
      }
      if (result.ok) {
        if (
          known &&
          result.data.some(
            (action) =>
              action.status === "PENDING" && !known.has(action.actionId),
          )
        )
          onFreshRef.current();
        seenIds.current = {
          conversationId,
          ids: new Set([
            ...(known ?? []),
            ...result.data.map((action) => action.actionId),
          ]),
        };
      }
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
            (SHOWN.includes(action.status) || action.contentDraft) &&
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
  const finishedActions = actions.filter(
    (action) =>
      action.contentDraft &&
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
  const shownActions = finishedOpen
    ? actions
    : actions.filter((action) => !finishedActions.includes(action));
  const shownJobs = finishedOpen
    ? jobOnly
    : jobOnly.filter((job) => !finishedJobs.includes(job));
  const ready =
    loaded !== null && loaded.conversationId === conversationId && loaded.ok;
  const count = shownActions.length + shownJobs.length;
  const executing = all.flatMap((a) =>
    a.status === "EXECUTING" && !a.contentDraft ? [a.connectorId] : [],
  );
  if (
    conversationId === null ||
    (actions.length === 0 && jobOnly.length === 0 && jobs.next === null)
  )
    return { view: null, count: 0, ready, executing, renderAttached };

  const view = (
    <div
      data-testid="approval-list"
      role="region"
      aria-label="승인을 기다리는 동작"
      className="flex flex-col gap-3"
    >
      {bulk.error ? (
        <Notice variant="error" role="alert" data-testid="approval-bulk-error">
          {bulk.error}
        </Notice>
      ) : null}
      {grouped(shownActions).map(({ key, actions: group }) =>
        group.length === 1 ? (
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
        ),
      )}
      {shownJobs.map((job) => (
        <ContentDraftSaveCard
          key={job.actionId}
          action={{ actionId: job.actionId, status: "PENDING" }}
          draft={{ ...job, conversationId, errorCode: null }}
          onChanged={() => changed(null)}
          onDismiss={() => dismiss(job.actionId)}
        />
      ))}
      {!finishedOpen && (hiddenCount > 0 || jobs.next !== null) ? (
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
  return { view, count, ready, executing, renderAttached };
}
