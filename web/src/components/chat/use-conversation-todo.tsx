"use client";

import {
  useCallback,
  useMemo,
  useState,
  type Dispatch,
  type ReactNode,
  type SetStateAction,
} from "react";
import { ListTodo } from "lucide-react";
import { Button } from "@/components/ui/button";
import { TooltipButton } from "@/components/ui/tooltip-button";
import { activeAskAnswer, progressLine } from "@/lib/todo";
import { askDeadline } from "@/lib/ask-state";
import { useAskExpired } from "./use-ask-expired";
import {
  focusVisible,
  scrollToFlowTodo,
  useFlowTodoSeek,
} from "./todo-entry-focus";
import { taskActive, type TaskCard } from "@/lib/task-card";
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
import { ElsewhereLines } from "./elsewhere-lines";
import { useRoomFollowUps } from "./use-room-follow-ups";
import { useProductOffers } from "./use-product-offers";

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
  const followUps = useRoomFollowUps({
    conversationId,
    room: conversation?.purpose === "ROOM",
    refreshKey: `${refreshKey}:${taskRefresh}`,
    shownAnswers,
  });
  // 맡긴 일 카드는 답 아래에 모두, 답이 화면에 없으면 진행 중과 확인 필요만 대화 맨 아래에 그린다. 그 카드에 딸린 승인은 카드 안에 그린다.
  const flowTasks = useMemo(
    () =>
      tasks.cards.filter(
        (card) => shownAnswers.has(card.answerExecutionId) || taskActive(card),
      ),
    [tasks.cards, shownAnswers],
  );
  const attachedApprovals = useMemo(
    () => new Set(flowTasks.flatMap((card) => card.approvalIds)),
    [flowTasks],
  );
  /** 판매처 단추가 승인 카드를 연 횟수다. 승인 줄을 다시 읽게 한다 */
  const [offerChoices, setOfferChoices] = useState(0);
  const offers = useProductOffers({
    conversationId,
    refreshKey,
    shownAnswers,
    onChosen: () => setOfferChoices((count) => count + 1),
  });
  const approvals = useApprovalList({
    conversationId,
    refreshKey: refreshKey + offerChoices,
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
  const looseTasks = activeTasks.filter(
    (card) => !shownAnswers.has(card.answerExecutionId),
  );
  const elsewhereCount = tasks.elsewhere.reduce(
    (sum, waiting) => sum + waiting.approvals + waiting.handoffs,
    0,
  );
  const line = progressLine({
    running: activeTasks
      .filter((card) => card.state === "RUNNING")
      .map((card) => card.taskId),
    needing: activeTasks
      .filter((card) => card.state === "NEEDS_ACTION")
      .map((card) => card.taskId),
    loose: approvals.count + handoffs.count + elsewhereCount + (ask ? 1 : 0),
  });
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
    // 승인과 넘기기 알림은 보관함 대화의 것일 수 있다. 그것은 맡긴 일 응답의 `elsewhere` 로 오므로 그것과 넘기기 목록까지 읽은 뒤 진입을 처리한다.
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

  /** 그 답 아래에 그릴 맡긴 일 카드다. */
  const tasksFor = (executionId: number | null | undefined): ReactNode => {
    const mine = tasks.cards.filter(
      (card) => card.answerExecutionId === executionId,
    );
    const followUpCards = followUps.forAnswer(executionId);
    const answerApprovals = approvals.renderForAnswer(executionId);
    const answerHandoffs = handoffs.othersFor(executionId);
    const answerOffers = offers.forAnswer(executionId);
    if (
      mine.length === 0 &&
      followUpCards.length === 0 &&
      answerApprovals === null &&
      answerHandoffs.length === 0 &&
      answerOffers.length === 0
    )
      return null;

    return [
      // 상품 고르기 카드는 그 카드가 연 승인 카드보다 먼저 그린다.
      ...answerOffers,
      // 맡긴 일 카드에 붙지 않은 그 답의 승인과 넘기기 카드다. 답 바로 아래, 맡긴 일 카드보다 먼저 그린다.
      answerApprovals,
      ...answerHandoffs,
      ...mine.map(taskView),
      ...followUpCards,
    ];
  };
  const taskView = (card: TaskCard) => (
    <TaskCardView
      key={card.taskId}
      card={card}
      actions={taskActions}
      renderApproval={approvals.renderAttached}
    />
  );

  const progress = line ? (
    <button
      type="button"
      data-testid="task-progress"
      onClick={() => {
        const card = activeTasks.find((row) => row.taskId === line.card);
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
    messageCards: {
      // 기본 대화면 기본 비서 답의 이름을 숨긴다(chat-service-connection spec REQ13).
      room: conversation?.purpose === "ROOM",
      renderTasks: tasksFor,
      // 답 안에는 브라우저 카드를 먼저, 그 아래 로그인 카드를 그린다.
      renderLogins: (executionId: number | null | undefined) => [
        browserCards.cardFor(executionId),
        ...handoffs.loginCardsFor(executionId),
      ],
      // 띄운 답이 화면에 없는 카드는 대화 맨 아래에 그린다. 다른 대화에서 기다리는 것은 그 아래 한 줄씩이다.
      looseCards: [
        ...handoffs.looseLogins,
        ...handoffs.looseOthers,
        ...looseTasks.map(taskView),
        ...followUps.loose,
        ...offers.loose,
        approvals.view,
        tasks.elsewhere.length > 0 ? (
          <ElsewhereLines key="elsewhere" lines={tasks.elsewhere} />
        ) : null,
      ],
      tasksVersion: `${tasks.cards.map((card) => `${card.taskId}:${card.state}`).join(",")}|${followUps.version}|${handoffs.loginVersion}|${handoffs.othersVersion}|${browserCards.version}|${approvals.version}|${offers.version}|${tasks.elsewhere.map((waiting) => `${waiting.conversationId}:${waiting.approvals}:${waiting.handoffs}`).join(",")}`,
    },
    progress,
    entry,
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
