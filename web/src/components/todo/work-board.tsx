"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { FollowUpCard } from "@/components/chat/follow-up-card";
import { FollowUpDialog } from "@/components/chat/follow-up-dialog";
import {
  FollowUpRedirectNotices,
  useFollowUpRedirectNotices,
} from "@/components/chat/follow-up-redirect-notices";
import { useReportOpenFollowUps } from "@/components/shell/todo-dot";
import { Button } from "@/components/ui/button";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import {
  FOLLOW_UP_PROGRESS_REFRESH_MS,
  readFollowUps,
  type FollowUpView,
} from "@/lib/follow-up-api";
import { memoryRequest } from "@/lib/memory-api";
import {
  withoutFinished,
  type WorkTreeItem,
  type WorkTreeView,
} from "@/lib/work-tree";
import { FinishedColumn, useFinishedPages } from "./finished-section";
import { ResumeNoticesProvider } from "./resume-notices";
import { useReload, type Loaded } from "./use-reload";
import { WorkCard } from "./work-card";

function readWorkTree() {
  return memoryRequest<WorkTreeView>(
    "/api/work-tree",
    "작업 목록을 읽지 못했어요.",
  );
}

/** 기한이 이른 것부터, 기한이 없는 것은 뒤에 둔다. 같으면 서버 순서(만든 순)다. */
function dueOrder(a: FollowUpView, b: FollowUpView): number {
  const due = (row: FollowUpView) =>
    row.dueAt === null ? Number.POSITIVE_INFINITY : Date.parse(row.dueAt);
  return due(a) - due(b);
}

/**
 * 「할 일」 보드다(work-tree 스펙 REQ5, 설계 「보드 화면(PR2)」). 대기, 진행 중, 완료 세 열이고 1024px 미만은 위에서 아래로 놓는다.
 *
 * <p>대기와 진행 중은 작업 트리와 할 일 목록, 완료는 완료한 일 응답을 쓴다. 할 일 카드는 서버가 진행 중인 대화를 주면 진행 중 열에 둔다.
 * 순서는 멈추거나 진행 중인 작업 먼저, 그 뒤 할 일을 기한 이른 것부터다.
 * 요청은 따로 실패하고 실패한 열에만 다시 읽기 안내를 보인다. 두 응답을 읽는 사이에 같은 열쇠가 완료에도 오면 완료 열 것만 그린다.
 * 카드는 끌어 옮기지 않는다(스펙 REQ8).
 *
 * <p>대기 열의 수는 `onWaitingCount` 로 할 일 화면에 올려 「진행 상황」 탭 이름 옆에 보인다(task-catalog spec REQ32). 두 요청을 다 읽기 전이나
 * 하나라도 실패하면 null 이다.
 */
export function WorkBoard({
  onWaitingCount,
  onSettled,
}: {
  onWaitingCount?: (count: number | null) => void;
  /** 세 열을 모두 읽었거나 읽지 못했다. 보드의 높이가 정해져 아래 묶음의 자리가 더 밀리지 않는다 */
  onSettled?: () => void;
}) {
  const reportOpen = useReportOpenFollowUps();
  const notices = useFollowUpRedirectNotices();
  const tree = useReload(readWorkTree);
  const pages = useFinishedPages();
  const finished = useReload(pages.read);
  const refreshFinished = finished.refresh;
  const previouslyRunning = useRef(new Set<string>());
  const onFollowUps = useCallback(
    (rows: FollowUpView[] | null) => {
      const open = (rows ?? []).filter((row) => row.status === "OPEN");
      reportOpen(open.length);
      const openIds = new Set(open.map((row) => row.id));
      if (
        Array.from(previouslyRunning.current).some((id) => !openIds.has(id))
      ) {
        refreshFinished();
      }
      previouslyRunning.current = new Set(
        open.filter((row) => row.runningConversationId).map((row) => row.id),
      );
    },
    [reportOpen, refreshFinished],
  );
  const followUps = useReload(readFollowUps, {
    onReady: onFollowUps,
    keepOnRefreshFailure: true,
  });
  const { loaded: loadedFollowUps, refresh: refreshFollowUps } = followUps;
  useEffect(() => {
    if (
      loadedFollowUps.status !== "ready" ||
      !loadedFollowUps.data?.some((row) => row.runningConversationId)
    )
      return;
    const timer = window.setTimeout(() => {
      if (document.visibilityState === "visible") refreshFollowUps();
    }, FOLLOW_UP_PROGRESS_REFRESH_MS);
    return () => window.clearTimeout(timer);
  }, [loadedFollowUps, refreshFollowUps]);

  const finishedKeys = new Set(
    finished.loaded.status === "ready"
      ? finished.loaded.data.flatMap((page) => page.items.map((i) => i.key))
      : [],
  );
  const view =
    tree.loaded.status === "ready" ? (tree.loaded.data ?? null) : null;
  const waiting = withoutFinished(
    (view?.waiting ?? []).filter((item) => item.kind !== "FOLLOW_UP"),
    finishedKeys,
  );
  const running = withoutFinished(view?.running ?? [], finishedKeys);
  const open =
    followUps.loaded.status === "ready"
      ? (followUps.loaded.data ?? [])
          // 두 응답 사이에 끝낸 할 일은 완료 열에만 그린다.
          .filter(
            (row) =>
              row.status === "OPEN" && !finishedKeys.has(`follow-up:${row.id}`),
          )
          .sort(dueOrder)
      : [];
  const waitingFollowUps = open.filter((row) => !row.runningConversationId);
  const runningFollowUps = open.filter((row) => row.runningConversationId);
  const waitingState = columnState(tree.loaded, followUps.loaded);
  const waitingCount =
    waitingState === "ready" ? waiting.length + waitingFollowUps.length : null;
  useEffect(() => {
    onWaitingCount?.(waitingCount);
  }, [onWaitingCount, waitingCount]);
  const settled = [tree.loaded, followUps.loaded, finished.loaded].every(
    (loaded) => loaded.status !== "loading",
  );
  useEffect(() => {
    if (settled) onSettled?.();
  }, [settled, onSettled]);

  return (
    <FollowUpRedirectNotices.Provider value={notices}>
      <ResumeNoticesProvider>
        <div
          data-testid="work-board"
          className="flex flex-col gap-8 lg:grid lg:grid-cols-3 lg:items-start lg:gap-4"
        >
          <WaitingColumn
            tree={tree.loaded}
            onRetryTree={tree.retry}
            followUps={followUps.loaded}
            onRetryFollowUps={
              followUps.loaded.status === "ready"
                ? followUps.refresh
                : followUps.retry
            }
            state={waitingState}
            items={waiting}
            open={waitingFollowUps}
          />
          <Column
            id="todo-running"
            title="진행 중"
            state={waitingState}
            count={running.length + runningFollowUps.length}
            empty="진행 중인 일이 없어요"
          >
            {tree.loaded.status === "failed" ? (
              <LoadFailure message={tree.loaded.message} onRetry={tree.retry} />
            ) : null}
            {running.map((item) => (
              <WorkCard key={item.key} item={item} />
            ))}
            {runningFollowUps.map((row) => (
              <FollowUpCard key={row.id} followUp={row} />
            ))}
          </Column>
          <FinishedColumn
            loaded={finished.loaded}
            retry={finished.retry}
            more={pages.more}
            wanted={pages.wanted}
          />
        </div>
      </ResumeNoticesProvider>
    </FollowUpRedirectNotices.Provider>
  );
}

/**
 * 대기와 진행 중 열 하나다. 머리에 이름과 수, 읽는 중이면 뼈대, 다 읽었는데 비면 비었다는 문구다. 실패 안내는 부르는 쪽이 `children` 에 넣는다.
 */
function Column({
  id,
  title,
  state,
  count,
  empty,
  action,
  children,
}: {
  id: string;
  title: string;
  /** `ready` 면 수와 빈 문구를 보인다. `failed` 는 수와 빈 문구를 숨긴다 */
  state: "loading" | "ready" | "failed";
  count: number;
  empty: string;
  action?: ReactNode;
  children: ReactNode;
}) {
  return (
    <section
      aria-labelledby={`${id}-heading`}
      data-testid={id}
      className="flex min-w-0 flex-col gap-3 lg:max-h-[calc(100dvh-12rem-var(--menu-top))] lg:overflow-y-auto"
    >
      <div className="flex flex-wrap items-center justify-between gap-2 lg:min-h-11">
        <h2 id={`${id}-heading`} className="text-base font-semibold">
          {title}
          {state === "ready" && count > 0 ? (
            <span
              className="ml-1 text-muted-foreground"
              data-testid="column-count"
            >
              {count}
            </span>
          ) : null}
        </h2>
        {action}
      </div>
      {state === "loading" ? <ListSkeleton rows={2} /> : null}
      {state === "ready" && count === 0 ? (
        <p className="text-sm text-muted-foreground">{empty}</p>
      ) : null}
      {children}
    </section>
  );
}

/** 대기 열의 읽기 상태다. 두 요청이 모두 끝나야 `ready` 이고 하나라도 실패하면 `failed` 다 */
function columnState(
  tree: Loaded<WorkTreeView>,
  followUps: Loaded<FollowUpView[] | null>,
): "loading" | "ready" | "failed" {
  if (
    tree.status === "failed" ||
    followUps.status === "failed" ||
    (followUps.status === "ready" && followUps.refreshFailure !== undefined)
  )
    return "failed";
  return tree.status === "ready" && followUps.status === "ready"
    ? "ready"
    : "loading";
}

/**
 * 대기 열이다. 머리에 「할 일 더하기」 가 있고, 사람이 답해야 멈춘 작업 뒤에 열린 할 일을 둔다. 작업 트리와 할 일 목록은 따로 실패한다.
 */
function WaitingColumn({
  tree,
  onRetryTree,
  followUps,
  onRetryFollowUps,
  state,
  items,
  open,
}: {
  tree: Loaded<WorkTreeView>;
  onRetryTree: () => void;
  followUps: Loaded<FollowUpView[] | null>;
  onRetryFollowUps: () => void;
  /** 두 요청이 모두 끝나야 수와 빈 문구를 보인다. 하나라도 실패하면 수를 숨기고 그 안내만 보인다 */
  state: "loading" | "ready" | "failed";
  items: WorkTreeItem[];
  open: FollowUpView[];
}) {
  const [adding, setAdding] = useState(false);
  const followUpError =
    followUps.status === "failed"
      ? followUps.message
      : followUps.status === "ready"
        ? followUps.refreshFailure
        : undefined;
  return (
    <Column
      id="todo-waiting"
      title="대기"
      state={state}
      count={items.length + open.length}
      empty="기다리는 일이 없어요"
      action={
        <Button variant="outline" size="sm" onClick={() => setAdding(true)}>
          할 일 더하기
        </Button>
      }
    >
      {tree.status === "failed" ? (
        <LoadFailure message={tree.message} onRetry={onRetryTree} />
      ) : null}
      {items.map((item) => (
        <WorkCard key={item.key} item={item} />
      ))}
      {followUpError ? (
        <LoadFailure message={followUpError} onRetry={onRetryFollowUps} />
      ) : null}
      {open.map((row) => (
        <FollowUpCard key={row.id} followUp={row} />
      ))}
      <FollowUpDialog
        open={adding}
        onOpenChange={setAdding}
        onSaved={() => setAdding(false)}
      />
    </Column>
  );
}
