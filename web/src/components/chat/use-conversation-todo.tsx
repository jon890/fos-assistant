"use client";

import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  type Dispatch,
  type ReactNode,
  type SetStateAction,
} from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { Button } from "@/components/ui/button";
import { HANDOFF_ENTRY_OPEN, TODO_ENTRY_PARAM } from "@/lib/notification";
import { activeAsk, todoLabel } from "@/lib/todo";
import {
  attentionNoticeText,
  originalRequest,
  taskActive,
  type TaskCard,
} from "@/lib/task-card";
import { useApprovalList } from "./approval-list";
import { jumpToMessage } from "./use-reply-target";
import { visibleTurns } from "./visible-turns";
import { AskCard } from "./ask-card";
import type { SidePanelTarget } from "./conversation-session-types";
import type { Turn } from "./message-types";
import { TodoPanel, type TodoTab } from "./todo-panel";
import { useConversationHandoffs } from "./use-conversation-handoffs";
import { AgentBrowser, useAgentBrowserButton } from "./agent-browser";
import type { ActivityState } from "./activity/activity-state";
import { TaskCardView, type TaskCardActions } from "./task-card";
import { useConversationTasks } from "./use-conversation-tasks";

/** 대화 안의 그 맡긴 일 카드로 간다. 옆 패널과 위쪽 안내가 부른다. */
function scrollToTask(taskId: number) {
  const element = document.querySelector<HTMLElement>(
    `[data-testid="task-card"][data-task-id="${taskId}"]:not([data-in-panel])`,
  );
  element?.scrollIntoView({ block: "center" });
}

/**
 * 맡긴 일 카드와, 어느 맡긴 일에도 딸리지 않은 묻는 카드, 화면 넘기기, 승인을 옆 패널의 「맡긴 일」 탭에 모으고 입력창 위에
 * 「맡긴 일 N건」 한 줄을 둔다. 맡긴 일 카드는 그 일을 맡긴 답 아래에도 그린다(`tasksFor`). 동작은
 * `docs/features/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 과 `docs/features/user-browser/design.md` 의
 * 「PR3 할 일 탭」 이 갖는다.
 *
 * <p>새 승인 줄이 보이거나 주소의 `todo=open`(승인 알림 진입)이 오면 「할 일」 탭을 연다. 「할 일」 탭을 보는 중에
 * 카드가 모두 사라지면 패널을 닫는다. 넘기기와 「내 브라우저」 탭은 `useConversationHandoffs` 가 갖는다.
 */
export function useConversationTodo({
  conversationId,
  refreshKey,
  panelTarget,
  setPanelTarget,
  submit,
  turns,
  selectedVersions,
  sending,
  activity,
  readOnly = false,
  taskRefresh,
  setDraft,
  onVersionChange,
  liveExecutionId,
}: {
  conversationId: string | null;
  refreshKey: number;
  panelTarget: SidePanelTarget | null;
  setPanelTarget: Dispatch<SetStateAction<SidePanelTarget | null>>;
  submit: (text: string) => void;
  turns: Turn[];
  selectedVersions: Record<number, number>;
  sending: boolean;
  activity: ActivityState | null;
  /** 이어 쓸 수 없는 대화다. 고른 답이 메시지로 나가지 못하므로 질문 카드를 그리지 않는다(스펙 assistant-hub REQ5) */
  readOnly?: boolean;
  /**
   * 맡긴 일 카드를 다시 읽게 하는 값이다. 맡긴 줄의 상태, 답이 끝난 것, 맡긴 실행의 도구 사건과 중간 안내(`taskPulse`)가 바꾼다.
   * 30초가 되는 순간은 카드 목록의 `recheckAt` 이 맡는다
   */
  taskRefresh: string;
  /** 「다시 맡기기」 가 원래 요청을 입력창에 채운다 */
  setDraft: (text: string) => void;
  /** 「결과 보기」 가 지난 버전의 답으로 갈 때 그 버전을 고른다 */
  onVersionChange: (slotId: number, index: number) => void;
  /** 지금 도는 turn 의 실행 번호다. 아직 저장되지 않은 답 아래에도 카드를 그린다 */
  liveExecutionId: number | null;
}) {
  const searchParams = useSearchParams();
  const entry = searchParams.get(TODO_ENTRY_PARAM) === HANDOFF_ENTRY_OPEN;
  const router = useRouter();
  const pathname = usePathname();

  const openTodo = useCallback(
    () =>
      setPanelTarget((previous) => ({
        kind: "todo",
        tab: "todo",
        // 보던 넘기기는 기억해 「내 브라우저」 탭으로 돌아갈 수 있게 한다.
        handoff: previous?.kind === "todo" ? previous.handoff : null,
      })),
    [setPanelTarget],
  );
  const closePanel = useCallback(() => {
    setPanelTarget(null);
    // 닫기 단추가 사라지므로 초점을 입력창 위 「할 일」 줄로 돌려준다.
    window.requestAnimationFrame(() =>
      document
        .querySelector<HTMLElement>('[data-testid="todo-summary"]')
        ?.focus(),
    );
  }, [setPanelTarget]);

  const tasks = useConversationTasks(
    conversationId,
    `${refreshKey}:${taskRefresh}`,
  );
  const attachedHandoffs = useMemo(
    () => new Set(tasks.cards.flatMap((card) => card.handoffIds)),
    [tasks.cards],
  );
  // 지금 대화 안에 보이는 답의 실행 번호다. 다시 생성해 이전 버전으로 숨은 답의 카드는 그려지지 않으므로, 그 카드의 승인은 패널에 남긴다.
  const shownAnswers = useMemo(() => {
    const ids = new Set<number>();
    for (const { turn } of visibleTurns(turns, selectedVersions).visible)
      if (turn.role === "ASSISTANT" && typeof turn.executionId === "number")
        ids.add(turn.executionId);
    if (sending && liveExecutionId !== null) ids.add(liveExecutionId);
    return ids;
  }, [turns, selectedVersions, sending, liveExecutionId]);
  const attachedApprovals = useMemo(
    () =>
      new Set(
        tasks.cards
          .filter((card) => shownAnswers.has(card.answerExecutionId))
          .flatMap((card) => card.approvalIds),
      ),
    [tasks.cards, shownAnswers],
  );
  const approvals = useApprovalList({
    conversationId,
    refreshKey,
    onFresh: openTodo,
    attached: attachedApprovals,
  });
  const handoffs = useConversationHandoffs({
    conversationId,
    refreshKey,
    panelTarget,
    setPanelTarget,
    closePanel,
    submit,
    attached: attachedHandoffs,
  });
  const agentButton = useAgentBrowserButton({
    activity,
    executing: approvals.executing,
    setPanelTarget,
  });
  const ask = readOnly ? null : activeAsk(turns, selectedVersions, sending);
  const activeTasks = tasks.cards.filter(taskActive);
  // 숨은 답의 카드에 딸린 승인은 패널에 따로 보이지만 그 맡긴 일은 이미 한 건으로 셌다. 두 번 세지 않는다.
  const hiddenCardApprovals = activeTasks
    .filter((card) => !shownAnswers.has(card.answerExecutionId))
    .reduce((sum, card) => sum + card.approvalIds.length, 0);
  const count =
    activeTasks.length +
    Math.max(approvals.count - hiddenCardApprovals, 0) +
    handoffs.count +
    (ask ? 1 : 0);
  const hasContent =
    activeTasks.length > 0 ||
    approvals.view !== null ||
    handoffs.count > 0 ||
    ask !== null;
  const taskActions: TaskCardActions = {
    handoffsOf: (card) =>
      handoffs.shown.filter((handoff) =>
        card.handoffIds.includes(handoff.handoffId),
      ),
    onOpenHandoff: handoffs.open,
    onDoneHandoff: handoffs.done,
    onResult: (card) => {
      const target =
        card.resultMessageId ??
        turns.find(
          (turn) =>
            turn.role === "ASSISTANT" &&
            turn.executionId === card.resultExecutionId &&
            typeof turn.id === "number",
        )?.id;
      if (typeof target === "number")
        jumpToMessage(
          target,
          turns,
          onVersionChange,
          document.querySelector<HTMLElement>('[data-testid="message-scroll"]'),
          () => undefined,
        );
    },
    onRetry: (card) => {
      const request = originalRequest(turns, card.answerExecutionId);
      if (request === null) return;
      setDraft(request);
      document
        .querySelector<HTMLElement>('textarea[aria-label="메시지"]')
        ?.focus();
    },
  };
  /** 그 카드로 간다. 카드가 달린 답이 이전 버전으로 숨어 있으면 그 버전을 먼저 고른다. */
  const goTo = (card: TaskCard) => {
    setPanelTarget(null);
    const answer = turns.find(
      (turn) =>
        turn.role === "ASSISTANT" &&
        turn.executionId === card.answerExecutionId &&
        typeof turn.id === "number",
    );
    if (
      !shownAnswers.has(card.answerExecutionId) &&
      typeof answer?.id === "number"
    )
      jumpToMessage(
        answer.id,
        turns,
        onVersionChange,
        document.querySelector<HTMLElement>('[data-testid="message-scroll"]'),
        () => undefined,
      );
    // 버전을 바꿨으면 카드가 그려진 다음 그림에서 찾는다.
    window.requestAnimationFrame(() =>
      window.requestAnimationFrame(() => scrollToTask(card.taskId)),
    );
  };

  // 승인 알림에서 들어왔다. 승인 줄을 처음 성공해 읽은 뒤 보일 것이 있으면 「할 일」 탭을 연다.
  useEffect(() => {
    if (!entry || !approvals.ready) return;
    if (hasContent) openTodo();
    // 경로는 그대로라 대화 화면이 다시 만들어지지 않는다. 다른 검색어는 둔다.
    const rest = new URLSearchParams(searchParams.toString());
    rest.delete(TODO_ENTRY_PARAM);
    const query = rest.toString();
    router.replace(query ? `${pathname}?${query}` : pathname);
  }, [
    entry,
    approvals.ready,
    hasContent,
    openTodo,
    router,
    pathname,
    searchParams,
  ]);

  // 「할 일」 탭을 보는 중에 카드가 모두 사라졌다. 빈 패널이 대화를 덮지 않게 닫는다.
  const hadContent = useRef(hasContent);
  useEffect(() => {
    const had = hadContent.current;
    hadContent.current = hasContent;
    if (!had || hasContent) return;
    setPanelTarget((previous) =>
      previous?.kind === "todo" && previous.tab === "todo" ? null : previous,
    );
  }, [hasContent, setPanelTarget]);

  function changeTab(tab: TodoTab) {
    setPanelTarget((previous) => {
      if (previous?.kind === "agent-browser")
        return tab === "todo"
          ? { kind: "todo", tab: "todo", handoff: null }
          : previous;
      if (previous?.kind !== "todo") return previous;
      if (tab === "browser")
        return previous.handoff
          ? { kind: "todo", tab: "browser", handoff: previous.handoff }
          : previous;
      return { kind: "todo", tab: "todo", handoff: previous.handoff };
    });
  }

  const todo = (
    <div className="flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto p-3">
      {ask ? (
        // 답 안의 카드와 고른 것을 따로 든다. 새 물음이면 고른 것을 비운다.
        <AskCard
          key={JSON.stringify(ask)}
          ask={ask}
          active
          answered={null}
          onSubmit={submit}
        />
      ) : null}
      {activeTasks.map((card) => (
        <TaskCardView
          key={card.taskId}
          card={card}
          actions={taskActions}
          inPanel
          onGoTo={() => goTo(card)}
        />
      ))}
      {handoffs.cards}
      {approvals.view}
      {hasContent ? null : (
        <p className="py-8 text-center text-sm text-muted-foreground">
          지금 할 일이 없어요
        </p>
      )}
    </div>
  );

  /** 그 답 아래에 그릴 맡긴 일 카드다. */
  const tasksFor = (executionId: number | null | undefined): ReactNode => {
    const mine = tasks.cards.filter(
      (card) => card.answerExecutionId === executionId,
    );
    if (mine.length === 0) return null;
    return mine.map((card) => (
      <TaskCardView
        key={card.taskId}
        card={card}
        actions={taskActions}
        renderApproval={approvals.renderAttached}
      />
    ));
  };

  const first = tasks.firstNeeding;
  return {
    tasksFor,
    tasksVersion: tasks.cards
      .map((card) => `${card.taskId}:${card.state}`)
      .join(","),
    notice:
      tasks.notice > 0 && first ? (
        <div className="px-1">
          <div className="mx-auto mt-2 flex w-full max-w-3xl">
            <Button
              size="sm"
              variant="outline"
              data-testid="attention-notice"
              onClick={() => {
                tasks.closeNotice();
                goTo(first);
              }}
            >
              {attentionNoticeText(tasks.notice)}
            </Button>
          </div>
        </div>
      ) : null,
    summary:
      hasContent || agentButton ? (
        <div className="px-1">
          <div className="mx-auto mb-2 flex w-full max-w-3xl flex-wrap gap-2">
            {hasContent ? (
              <Button
                size="sm"
                variant="outline"
                data-testid="todo-summary"
                onClick={openTodo}
              >
                {todoLabel(count)}
              </Button>
            ) : null}
            {agentButton}
          </div>
        </div>
      ) : null,
    panel:
      panelTarget?.kind === "todo" ? (
        <TodoPanel
          tab={panelTarget.tab}
          browserEnabled={panelTarget.handoff !== null}
          onTabChange={changeTab}
          onClose={closePanel}
        >
          {panelTarget.tab === "todo" ? todo : handoffs.browser}
        </TodoPanel>
      ) : panelTarget?.kind === "agent-browser" ? (
        <TodoPanel
          tab="browser"
          browserEnabled
          onTabChange={changeTab}
          onClose={closePanel}
        >
          <AgentBrowser
            nonce={panelTarget.nonce}
            onClose={closePanel}
            conversationId={conversationId}
            onGivenBack={handoffs.givenBack}
          />
        </TodoPanel>
      ) : null,
  };
}
