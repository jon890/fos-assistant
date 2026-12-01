"use client";

import {
  useCallback,
  useMemo,
  type Dispatch,
  type ReactNode,
  type SetStateAction,
} from "react";
import { ListTodo } from "lucide-react";
import { TooltipButton } from "@/components/ui/tooltip-button";
import { activeAsk, progressLine } from "@/lib/todo";
import { focusVisible } from "./todo-entry-focus";
import { originalRequest, taskActive, type TaskCard } from "@/lib/task-card";
import { useApprovalList } from "./approval-list";
import { jumpToMessage } from "./use-reply-target";
import { visibleTurns } from "./visible-turns";
import { AskCard } from "./ask-card";
import type { SidePanelTarget } from "./conversation-session-types";
import type { Turn } from "./message-types";
import { TodoPanel } from "./todo-panel";
import { useTodoPanelControl } from "./use-todo-panel-control";
import { useConversationHandoffs } from "./use-conversation-handoffs";
import { AgentBrowser, useAgentBrowserButton } from "./agent-browser";
import type { ActivityState } from "./activity/activity-state";
import { TaskCardView, type TaskCardActions } from "./task-card";
import { scrollToTask, taskStopActions } from "./task-stop-actions";
import { useConversationTasks } from "./use-conversation-tasks";
import { ElsewhereSection } from "./elsewhere-section";
import { useRoomFollowUps } from "./use-room-follow-ups";

/**
 * 맡긴 일 카드와, 어느 맡긴 일에도 딸리지 않은 묻는 카드, 화면 넘기기, 승인을 옆 패널의 「맡긴 일」 탭에 모으고 위 막대 한 줄
 * (`progress`)과 「할 일」 단추(`entry`)를 만든다(single-chat-ui spec REQ6, design 「위 막대 한 줄」). 맡긴 일 카드는 그 일을 맡긴 답 아래에도 그린다(`tasksFor`). 동작은
 * `docs/features/chat/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 과 `docs/features/browser/user-browser/design.md` 의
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
  conversation,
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
  /** 이어 쓸 수 없는 대화(`writable` 거짓)면 고른 답이 메시지로 나가지 못하므로 질문 카드를 그리지 않는다(스펙 assistant-hub REQ5). 기본 대화(`ROOM`)면 「할 일」 절을 둔다 */
  conversation?: { writable?: boolean; purpose?: string };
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
    // 닫기 단추가 사라지므로 초점을 보이는 「할 일」 단추로 돌려준다.
    window.requestAnimationFrame(() => focusVisible("todo-entry"));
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
  const followUps = useRoomFollowUps({
    conversationId,
    room: conversation?.purpose === "ROOM",
    refreshKey: `${refreshKey}:${taskRefresh}`,
    shownAnswers,
  });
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
    shownAnswers,
    writable: conversation?.writable !== false,
  });
  const agentButton = useAgentBrowserButton({
    activity,
    executing: approvals.executing,
    setPanelTarget,
  });
  const ask =
    conversation?.writable === false
      ? null
      : activeAsk(turns, selectedVersions, sending);
  const activeTasks = tasks.cards.filter(taskActive);
  // 숨은 답의 카드에 딸린 승인은 패널에 따로 보이지만 그 맡긴 일은 이미 한 건으로 셌다. 두 번 세지 않는다.
  const hiddenCardApprovals = activeTasks
    .filter((card) => !shownAnswers.has(card.answerExecutionId))
    .reduce((sum, card) => sum + card.approvalIds.length, 0);
  const line = progressLine({
    running: activeTasks
      .filter((card) => card.state === "RUNNING")
      .map((card) => card.taskId),
    needing: activeTasks
      .filter((card) => card.state === "NEEDS_ACTION")
      .map((card) => card.taskId),
    loose:
      Math.max(approvals.count - hiddenCardApprovals, 0) +
      handoffs.count +
      tasks.elsewhere.reduce(
        (sum, waiting) => sum + waiting.approvals + waiting.handoffs,
        0,
      ) +
      (ask ? 1 : 0),
  });
  const hasContent =
    activeTasks.length > 0 ||
    approvals.view !== null ||
    handoffs.count > 0 ||
    tasks.elsewhere.length > 0 ||
    followUps.panelCount > 0 ||
    ask !== null;
  const taskActions: TaskCardActions = {
    ...taskStopActions({
      conversationId,
      setPanelTarget,
      applyStop: tasks.applyStop,
    }),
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

  const changeTab = useTodoPanelControl({
    conversationId,
    // 승인과 넘기기 알림은 보관함 대화의 것일 수 있다. 그것은 맡긴 일 응답의 `elsewhere` 로 오므로 그것까지 읽은 뒤 진입을 처리한다.
    ready: approvals.ready && tasks.ready,
    hasContent,
    openTodo,
    setPanelTarget,
  });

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
      <ElsewhereSection
        lines={tasks.elsewhere}
        refreshKey={refreshKey}
        onChanged={tasks.reload}
      />
      {followUps.section}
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
    const followUpCards = followUps.forAnswer(executionId);
    if (mine.length === 0 && followUpCards.length === 0) return null;

    return [
      ...mine.map((card) => (
        <TaskCardView
          key={card.taskId}
          card={card}
          actions={taskActions}
          renderApproval={approvals.renderAttached}
        />
      )),
      ...followUpCards,
    ];
  };

  const progress = line ? (
    <button
      type="button"
      data-testid="task-progress"
      onClick={() => {
        const card = activeTasks.find((row) => row.taskId === line.card);
        if (card) goTo(card);
        else openTodo();
      }}
      className="block max-w-full truncate rounded-sm text-left text-xs text-muted-foreground hover:text-foreground focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none"
    >
      {line.text}
    </button>
  ) : null;
  const dot = followUps.panelCount > 0;
  const entry = (
    <TooltipButton
      label={dot ? "할 일, 볼 것이 있어요" : "할 일"}
      size="icon"
      data-testid="todo-entry"
      data-dot={dot ? "true" : undefined}
      className="relative shrink-0"
      onClick={openTodo}
    >
      <ListTodo aria-hidden="true" className="size-5" />
      {dot ? (
        <span
          aria-hidden="true"
          className="absolute top-1.5 right-1.5 size-2 rounded-full bg-primary"
        />
      ) : null}
    </TooltipButton>
  );
  return {
    messageCards: {
      renderTasks: tasksFor,
      renderLogins: handoffs.loginCardsFor,
      looseLogins: handoffs.looseLogins,
      tasksVersion: `${tasks.cards.map((card) => `${card.taskId}:${card.state}`).join(",")}|${followUps.version}|${handoffs.loginVersion}`,
    },
    progress,
    entry,
    agentButton: agentButton ? (
      <div className="px-1">
        <div className="mx-auto mb-2 flex w-full max-w-3xl flex-wrap gap-2">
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
