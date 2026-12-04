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
import { TooltipButton } from "@/components/ui/tooltip-button";
import { activeAskAnswer, progressLine } from "@/lib/todo";
import { askDeadline } from "@/lib/ask-state";
import { useAskExpired } from "./use-ask-expired";
import {
  focusVisible,
  scrollToFlowApproval,
  useFlowApprovalSeek,
} from "./todo-entry-focus";
import { taskActive, type TaskCard } from "@/lib/task-card";
import { useApprovalList } from "./approval-list";
import { visibleTurns } from "./visible-turns";
import { AskCard } from "./ask-card";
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
import { useProductOffers } from "./use-product-offers";

/**
 * 맡긴 일 카드와, 어느 맡긴 일에도 딸리지 않은 묻는 카드, 화면 넘기기를 옆 패널의 「할 일」 탭에 모으고 위 막대 한 줄
 * (`progress`)과 「할 일」 단추(`entry`)를 만든다(single-chat-ui spec REQ6, design 「위 막대 한 줄」). 맡긴 일 카드는 그 일을 맡긴 답 아래에도 그린다(`tasksFor`). 동작은
 * `docs/features/chat/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 과 `docs/features/browser/user-browser/design.md` 의
 * 「PR3 할 일 탭」 이 갖는다.
 *
 * <p>승인 카드는 패널이 아니라 대화 흐름에 그린다(사용자 2026-12-03). 맡긴 일 카드 안, 그 줄을 띄운 답 아래, 아니면 대화 맨 아래다. 패널에는 지난 저장만 남는다.
 * <p>주소의 `todo=open`(승인 알림 진입)은 다른 대화에서 기다리는 것이 있을 때만 「할 일」 탭을 연다. 「할 일」 탭을 보는 중에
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
  liveExecutionId,
  paging,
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
  /** 지금 도는 turn 의 실행 번호다. 아직 저장되지 않은 답 아래에도 카드를 그린다 */
  liveExecutionId: number | null;
  /** 카드가 달린 답과 결과가 받지 않은 줄이면 주변을 받아 연다 */
  paging: MessagePaging;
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
  // 숨은 답의 카드에 딸린 승인은 패널에 따로 보이지만 그 맡긴 일은 이미 한 건으로 셌다. 두 번 세지 않는다.
  const hiddenCardApprovals = activeTasks
    .filter((card) => !shownAnswers.has(card.answerExecutionId))
    .reduce((sum, card) => sum + card.approvalIds.length, 0);
  const panelOnly =
    handoffs.count +
    tasks.elsewhere.reduce(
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
    loose:
      Math.max(approvals.count - hiddenCardApprovals, 0) +
      panelOnly +
      (ask ? 1 : 0),
  });
  const hasContent =
    activeTasks.length > 0 ||
    approvals.history !== null ||
    handoffs.count > 0 ||
    tasks.elsewhere.length > 0 ||
    followUps.panelCount > 0 ||
    ask !== null;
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
  const seekApproval = useFlowApprovalSeek(
    turns.length > 0,
    `${turns.length}:${approvals.version}:${tasks.cards.length}`,
  );
  const changeTab = useTodoPanelControl({
    conversationId,
    // 승인과 넘기기 알림은 보관함 대화의 것일 수 있다. 그것은 맡긴 일 응답의 `elsewhere` 로 오므로 그것까지 읽은 뒤 진입을 처리한다.
    ready: approvals.ready && tasks.ready,
    hasContent,
    // 이 대화의 승인은 대화 흐름에 보이므로 알림 진입은 다른 대화에서 기다리는 것이 있을 때만 패널을 연다.
    entryContent: tasks.elsewhere.length > 0,
    onEntryInFlow: seekApproval,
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
          state="open"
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
      {approvals.history}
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
    const answerApprovals = approvals.renderForAnswer(executionId);
    const answerOffers = offers.forAnswer(executionId);
    if (
      mine.length === 0 &&
      followUpCards.length === 0 &&
      answerApprovals === null &&
      answerOffers.length === 0
    )
      return null;

    return [
      // 상품 고르기 카드는 그 카드가 연 승인 카드보다 먼저 그린다.
      ...answerOffers,
      // 맡긴 일 카드에 붙지 않은 그 답의 승인 카드다. 답 바로 아래, 맡긴 일 카드보다 먼저 그린다.
      answerApprovals,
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
        if (card) return goTo(card);
        // 셈에 패널에만 있는 것(넘기기, 다른 대화에서 기다리는 것)이 있으면 패널을 연다. 아니면 대화 흐름의 승인 카드로 간다.
        if (panelOnly > 0 || !scrollToFlowApproval()) openTodo();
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
      // 답에 붙지 않은 로그인 카드와 승인 카드는 대화 맨 아래에 그린다.
      looseCards: [...handoffs.looseLogins, ...offers.loose, approvals.view],
      tasksVersion: `${tasks.cards.map((card) => `${card.taskId}:${card.state}`).join(",")}|${followUps.version}|${handoffs.loginVersion}|${browserCards.version}|${approvals.version}|${offers.version}`,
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
