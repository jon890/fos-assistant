"use client";

import {
  useCallback,
  useMemo,
  type Dispatch,
  type SetStateAction,
} from "react";
import { ListTodo } from "lucide-react";
import { Button } from "@/components/ui/button";
import { TooltipButton } from "@/components/ui/tooltip-button";
import { activeAskAnswer, needsCount, progressLine } from "@/lib/todo";
import { askDeadline } from "@/lib/ask-state";
import { useAskExpired } from "./use-ask-expired";
import {
  focusVisible,
  scrollToFlowTodo,
  useFlowTodoSeek,
} from "./todo-entry-focus";
import { taskActive, taskCardKey, type TaskCard } from "@/lib/task-card";
import { useApprovalList } from "./approval-list";
import { visibleTurns } from "./visible-turns";
import type { SidePanelTarget } from "./conversation-session-types";
import type { Turn } from "./message-types";
import { TodoPanel } from "./todo-panel";
import { useTodoPanelControl } from "./use-todo-panel-control";
import { useConversationHandoffs } from "./use-conversation-handoffs";
import { useBrowserCards } from "./use-browser-cards";
import type { ActivityState } from "./activity/activity-state";
import { TaskCardView, type TaskCardActions } from "./task-card";
import { taskStopActions } from "./task-stop-actions";
import { taskCardNavigation } from "./task-card-navigation";
import type { MessagePaging } from "./use-message-pages";
import { useConversationTasks } from "./use-conversation-tasks";
import { ElsewhereSection } from "./elsewhere-section";
import { useRoomFollowUps } from "./use-room-follow-ups";
import { withResultRoots } from "./result-todos";
import { useProductOffers } from "./use-product-offers";
import { answerTaskSlots, failedDeliveryRows } from "./todo-task-slots";
import { looseTaskCards, questionTaskCards } from "@/lib/task-card-slots";

/**
 * 사람이 확인할 카드를 대화 흐름에 놓고 위 막대 한 줄(`progress`)과 「할 일」 단추(`entry`), 옆 패널의 「할 일」 탭을 만든다. 자리 규칙은
 * `docs/features/chat/chat-flow-only/README.md` 가 갖는다. 맡긴 일 카드의 상태는 `docs/features/chat/mobile-default-chat/design.md` 의
 * 「맡긴 일 카드의 상태 모델」 이 갖는다.
 *
 * <p>승인, 넘기기, 맡긴 일 카드, 할 일 줄은 그 카드를 띄운 답 아래(`tasksFor`)에, 그 답이 화면에 없으면 대화 맨 아래(`looseCards`)에 그린다(사용자 2026-12-03).
 * 기본 대화는 다른 대화에서 기다리는 것을 맨 아래에 대화마다 한 줄로 보인다. 옆 패널의 「할 일」 탭에는 지난 저장과 챙기는 할 일만 남는다.
 * <p>주소의 `todo=open`(승인 알림 진입)은 패널을 열지 않고 대화 흐름의 맨 위 카드로 간다. 「할 일」 탭을 보는 중에 볼 것이 모두 사라지면 패널을
 * 닫는다. 넘기기와 「내 브라우저」 탭은 `useConversationHandoffs` 가 갖는다.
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
  liveExecutionId,
  paging,
  messagesLoading = false,
  onRetryDelivery,
  deliveryRetrying = false,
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
  /** 이어 쓸 수 없는 대화(`writable` 거짓)면 고른 답이 메시지로 나가지 못하므로 질문 카드를 세지 않는다(스펙 assistant-hub REQ5). 기본 대화(`ROOM`)면 「할 일」 절을 둔다 */
  conversation?: { writable?: boolean; purpose?: string };
  /**
   * 맡긴 일 카드를 다시 읽게 하는 값이다. 맡긴 줄의 상태, 답이 끝난 것, 맡긴 실행의 도구 사건과 중간 안내(`taskPulse`)가 바꾼다.
   * 30초가 되는 순간은 카드 목록의 `recheckAt` 이 맡는다
   */
  taskRefresh: string;
  /** 「다시 맡기기」 가 원래 요청을 입력창에 채운다 */
  setDraft: (text: string) => void;
  /** 지금 도는 turn 의 실행 번호다. 아직 저장되지 않은 답 아래에도 카드를 그린다 */
  liveExecutionId: number | null;
  /** 카드가 달린 답과 결과가 받지 않은 줄이면 주변을 받아 연다 */
  paging: MessagePaging;
  /** 메시지 이력을 읽는 중이다. 그동안은 목록 대신 뼈대가 그려져 카드를 찾지 않는다 */
  messagesLoading?: boolean;
  /** 일 카드와 대화 끝의 「결과 다시 전달」 이 부른다. 읽기 전용 대화는 주지 않는다 */
  onRetryDelivery?: (deliveryId: number) => void;
  deliveryRetrying?: boolean;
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
  // 지금 대화 안에 보이는 답의 실행 번호다. 다시 생성해 이전 버전으로 숨었거나 아직 받지 않은 답의 카드는 대화 맨 아래에 그린다.
  const shownAnswers = useMemo(() => {
    const ids = new Set<number>();
    for (const { turn } of visibleTurns(turns, selectedVersions).visible)
      if (turn.role === "ASSISTANT" && typeof turn.executionId === "number")
        ids.add(turn.executionId);
    if (sending && liveExecutionId !== null) ids.add(liveExecutionId);
    return ids;
  }, [turns, selectedVersions, sending, liveExecutionId]);
  // 지금 대화 안에 보이는 사람 메시지 번호다. `/` 스킬로 맡긴 일 카드는 그 질문 아래에 붙는다(multi-task-card 스펙 DECISION31).
  const shownQuestions = useMemo(() => {
    const ids = new Set<number>();
    for (const { turn } of visibleTurns(turns, selectedVersions).visible)
      if (turn.role === "USER" && typeof turn.id === "number") ids.add(turn.id);
    return ids;
  }, [turns, selectedVersions]);
  // 할 일 카드는 보이는 결과 메시지 아래에도 붙는다(check-result-message 설계 「할 일 제안 카드(PR1)」).
  const todoAnswers = useMemo(
    () =>
      withResultRoots(
        shownAnswers,
        visibleTurns(turns, selectedVersions).visible,
      ),
    [shownAnswers, turns, selectedVersions],
  );
  const followUps = useRoomFollowUps({
    conversationId,
    room: conversation?.purpose === "ROOM",
    refreshKey: `${refreshKey}:${taskRefresh}`,
    shownAnswers: todoAnswers,
  });
  // 맡긴 일 카드는 답 아래에 모두, 답이 화면에 없으면 진행 중과 확인 필요만 대화 맨 아래에 그린다. 그 카드에 딸린 승인은 카드 안에 그린다.
  const flowTasks = useMemo(
    () =>
      tasks.cards.filter(
        (card) =>
          (card.answerExecutionId !== null &&
            shownAnswers.has(card.answerExecutionId)) ||
          (card.answerExecutionId === null &&
            card.anchorMessageId !== null &&
            shownQuestions.has(card.anchorMessageId)) ||
          taskActive(card),
      ),
    [tasks.cards, shownAnswers, shownQuestions],
  );
  const attachedApprovals = useMemo(
    () => new Set(flowTasks.flatMap((card) => card.approvalIds)),
    [flowTasks],
  );
  const offers = useProductOffers({
    conversationId,
    refreshKey,
    shownAnswers,
  });
  const approvals = useApprovalList({
    conversationId,
    refreshKey,
    attached: attachedApprovals,
    shownAnswers,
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
  const browserCards = useBrowserCards({
    conversationId,
    turns,
    shownAnswers,
    sending,
    activity,
    liveExecutionId,
    handoffs: handoffs.all,
    approvals: approvals.actions,
    onGivenBack: handoffs.givenBack,
  });
  const askAnswer =
    conversation?.writable === false
      ? null
      : activeAskAnswer(turns, selectedVersions, sending);
  // 하루가 지나 닫힌 마지막 카드는 세지 않는다(open-ask-cards 스펙 DECISION15).
  const askExpired = useAskExpired(askDeadline(askAnswer?.createdAt));
  const ask = askAnswer && !askExpired ? askAnswer.ask : null;
  const activeTasks = tasks.cards.filter(taskActive);
  const looseTasks = looseTaskCards(
    tasks.cards,
    shownAnswers,
    shownQuestions,
    taskActive,
  );
  const elsewhereCount = tasks.elsewhere.reduce(
    (sum, waiting) => sum + waiting.approvals + waiting.handoffs,
    0,
  );
  const counts = {
    running: activeTasks
      .filter((card) => card.state === "RUNNING")
      .map(taskCardKey),
    needing: activeTasks
      .filter((card) => card.state === "NEEDS_ACTION")
      .map(taskCardKey),
    loose: approvals.count + handoffs.count + elsewhereCount + (ask ? 1 : 0),
  };
  const line = progressLine(counts);
  // 패널에 남는 것은 지난 저장과 챙기는 할 일이다. 대화 흐름에 확인할 것이 있으면 패널은 그리로 가는 안내를 보인다.
  const inFlow = line !== null;
  const hasContent =
    approvals.history !== null || followUps.panelCount > 0 || inFlow;
  const navigation = taskCardNavigation({
    paging,
    shownAnswers,
    setPanelTarget,
    setDraft,
  });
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
    onResult: (card) => void navigation.onResult(card),
    onRetry: (card) => void navigation.onRetry(card),
    onRetryDelivery,
    deliveryRetrying,
  };
  const goTo = (card: TaskCard) => void navigation.goTo(card);

  // 승인 알림 진입은 메시지까지 읽어 카드가 제자리에 그려진 뒤 그 카드로 간다.
  // 이력을 다 읽어 목록이 그려진 뒤 찾는다. 대화 줄이 없는 빈 대화도 맨 아래 카드가 있으면 찾는다.
  const seekFlowTodo = useFlowTodoSeek(
    conversationId,
    !messagesLoading,
    `${turns.length}:${approvals.version}:${tasks.cards.length}:${handoffs.othersVersion}:${tasks.elsewhere.length}`,
  );
  const changeTab = useTodoPanelControl({
    conversationId,
    // 내부 점검에서 기다리는 승인과 넘기기도 맡긴 일 응답의 `elsewhere` 로 받은 뒤 진입을 처리한다.
    ready: approvals.ready && tasks.ready && handoffs.ready,
    hasContent,
    onEntry: seekFlowTodo,
    setPanelTarget,
  });
  /** 패널을 닫고 대화 흐름의 맨 위 카드로 간다 */
  const showInFlow = () => {
    setPanelTarget(null);
    window.requestAnimationFrame(() => scrollToFlowTodo(conversationId));
  };

  const todo = (
    <div className="flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto p-3">
      {inFlow ? (
        <div
          data-testid="todo-in-flow"
          className="flex flex-col items-start gap-2 rounded-lg border border-border p-3 text-sm"
        >
          <p className="text-muted-foreground">확인할 일은 대화에 있어요</p>
          <Button size="sm" variant="outline" onClick={showInFlow}>
            대화에서 보기
          </Button>
        </div>
      ) : null}
      {approvals.history}
      {followUps.section}
      {hasContent ? null : (
        <p className="py-8 text-center text-sm text-muted-foreground">
          지금 할 일이 없어요
        </p>
      )}
    </div>
  );

  const taskView = (card: TaskCard) => (
    <TaskCardView
      key={taskCardKey(card)}
      card={card}
      actions={taskActions}
      renderApproval={approvals.renderAttached}
    />
  );
  /** 그 답 아래에 그릴 맡긴 일 카드다. */
  const tasksFor = answerTaskSlots({
    cards: tasks.cards,
    followUpsFor: followUps.forAnswer,
    approvalsFor: approvals.renderForAnswer,
    handoffsFor: handoffs.othersFor,
    offersFor: offers.forAnswer,
    taskView,
  });

  const progress = line ? (
    <button
      type="button"
      data-testid="task-progress"
      onClick={() => {
        const card = activeTasks.find((row) => taskCardKey(row) === line.card);
        if (card) return goTo(card);
        // 확인할 것은 모두 대화 흐름에 있다. 맨 위 카드로 간다.
        scrollToFlowTodo(conversationId);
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
    openTodo, // 큰 비서의 얼굴과 이름을 누를 때도 같은 할 일 화면을 연다
    tasksReady: tasks.ready, // 「대화에서 보기」 진입이 카드로 가기 전에 기다린다
    messageCards: {
      // 기본 대화면 기본 비서 답의 이름을 숨긴다(chat-service-connection spec REQ13).
      room: conversation?.purpose === "ROOM",
      renderTasks: tasksFor,
      // `/` 스킬로 맡긴 일 카드는 그 질문 메시지 바로 아래에 그린다.
      renderQuestionTasks: (messageId: number) =>
        questionTaskCards(tasks.cards, messageId).map(taskView),
      // 답 안에는 브라우저 카드를 먼저, 그 아래 로그인 카드를 그린다.
      renderLogins: (executionId: number | null | undefined) => [
        browserCards.cardFor(executionId),
        ...handoffs.loginCardsFor(executionId),
      ],
      // 띄운 답이 화면에 없는 카드는 대화 맨 아래에 그린다. 내부 점검에서 기다리는 카드는 그 아래에 그린다.
      looseCards: [
        ...handoffs.looseLogins,
        ...handoffs.looseOthers,
        ...looseTasks.map(taskView),
        ...failedDeliveryRows(
          tasks.failedDeliveries,
          onRetryDelivery,
          deliveryRetrying,
        ),
        ...followUps.loose,
        ...offers.loose,
        approvals.view,
        tasks.elsewhere.length > 0 ? (
          <ElsewhereSection
            key="elsewhere"
            lines={tasks.elsewhere}
            refreshKey={refreshKey}
            onChanged={tasks.reload}
          />
        ) : null,
      ],
      tasksVersion: `${tasks.cards.map((card) => `${taskCardKey(card)}:${card.state}:${card.resultDelivery?.status ?? ""}`).join(",")}|${tasks.failedDeliveries.map((delivery) => `${delivery.deliveryId}:${delivery.status}`).join(",")}|${deliveryRetrying}|${followUps.version}|${handoffs.loginVersion}|${handoffs.othersVersion}|${browserCards.version}|${approvals.version}|${offers.version}|${tasks.elsewhere.map((waiting) => `${waiting.conversationId}:${waiting.approvals}:${waiting.handoffs}`).join(",")}`,
    },
    progress,
    entry,
    resultTodos: followUps.forAnswer, // 결과 메시지 아래에 그릴 할 일 카드다
    /** 위 막대 "확인할 일" 이 1건 이상이다 */
    needsAction: needsCount(counts) > 0,
    status: browserCards.status,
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
      ) : null,
  };
}
