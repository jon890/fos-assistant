"use client";

import {
  useCallback,
  useEffect,
  useMemo,
  useState,
  type Dispatch,
  type SetStateAction,
} from "react";
import { useRouter } from "next/navigation";
import { joinCardLists, looseInOrder } from "@/lib/card-list";
import { HANDOFF_PRESS_AGAIN } from "@/lib/handoff";
import { activeAskAnswer, needsCount, progressLine } from "@/lib/todo";
import { askDeadline } from "@/lib/ask-state";
import { useAskExpired } from "./use-ask-expired";
import { scrollToFlowTodo, useFlowTodoSeek } from "./todo-entry-focus";
import {
  taskActive,
  taskCardKey,
  waitingKeys,
  taskEnded,
  type TaskCard,
} from "@/lib/task-card";
import { cardNeedsCount } from "@/lib/work-card";
import { useApprovalList } from "./approval-list";
import type { ApprovalRetry } from "./use-approval-retry";
import { visibleTurns, withoutQuietScheduled } from "./visible-turns";
import type { SidePanelTarget } from "./conversation-session-types";
import type { Turn } from "./message-types";
import { useFlowEntry } from "./use-flow-entry";
import { useConversationHandoffs } from "./use-conversation-handoffs";
import { useSiteChanges } from "./site-change-card";
import { useAccountCards } from "./use-account-cards";
import { useAccountEntry } from "./use-account-entry";
import { useBrowserCards } from "./use-browser-cards";
import type { ActivityState } from "./activity/activity-state";
import { TaskCardView, type TaskCardActions } from "./task-card";
import { taskStopActions } from "./task-stop-actions";
import { planStartAction } from "./plan-actions";
import type { PlanCardActions } from "./plan-card";
import { planPlaceOf } from "./plan-place";
import { planEditTarget } from "./plan-edit";
import type { ReplyTarget } from "@/lib/reply";
import { taskCardNavigation } from "./task-card-navigation";
import type { MessagePaging } from "./use-message-pages";
import { useConversationTasks } from "./use-conversation-tasks";
import { ElsewhereSection } from "./elsewhere-section";
import { useRoomFollowUps } from "./use-room-follow-ups";
import { useFollowUpChatStarts } from "./use-follow-up-chat-starts";
import { useFollowUpConfirms } from "./use-follow-up-confirms";
import { withResultRoots } from "./result-todos";
import { lineOfferSets, useProductOffers } from "./use-product-offers";
import { answerTaskSlots, failedDeliveryRows } from "./todo-task-slots";
import {
  drawnLooseCards,
  endedTaskPlaces,
  failedDeliveryPlaces,
  looseTaskOrder,
  movedTaskPlaces,
  questionTaskCards,
  shownAnchors,
  taskCardPlaces,
} from "@/lib/task-card-slots";
import { Collapse } from "./collapse";
import { MovedCardLine } from "./moved-card-line";
import { WorkStripBar } from "./work-strip-bar";

/**
 * 사람이 확인할 카드를 대화 흐름에 놓고 위 막대 한 줄(`progress`)을 만든다. 자리 규칙은
 * `docs/features/chat/chat-flow-only/README.md` 가 갖는다. 맡긴 일 카드의 상태는 `docs/features/chat/mobile-default-chat/design.md` 의
 * 「맡긴 일 카드의 상태 모델」 이 갖는다.
 *
 * <p>승인, 넘기기, 맡긴 일 카드, 할 일 줄은 그 카드를 띄운 답 아래(`tasksFor`)에, 그 답이 화면에 없으면 대화 맨 아래(`looseCards`)에 그린다(사용자 2026-12-03).
 * 기본 대화는 다른 대화에서 기다리는 것을 맨 아래에 대화마다 한 줄로 보인다. 대화 옆 할 일 패널은 없다. 챙기는 할 일과 끝난 일은 메인 내비게이션의
 * 「할 일」 화면이 보인다(todo-screen spec REQ6).
 * <p>주소의 `todo=open`(승인 알림 진입)은 대화 흐름의 맨 위 카드로 간다(`useFlowEntry`). 넘기기와 그 카드 자리의 원격 화면은
 * `useConversationHandoffs` 가 갖는다.
 */
export function useConversationTodo({
  conversationId,
  refreshKey,
  setPanelTarget,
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
  approvalRetry = null,
  setReplyTo,
}: {
  conversationId: string | null;
  refreshKey: number;
  /** 맡긴 일 카드의 「진행 내역 보기」 가 작업 과정 패널을 연다 */
  setPanelTarget: Dispatch<SetStateAction<SidePanelTarget | null>>;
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
  /** 실행하지 못한 승인 카드의 「다시 시도」 다. 읽기 전용 대화는 주지 않는다 */
  approvalRetry?: ApprovalRetry | null;
  /** 계획 카드의 「고칠게요」 가 그 계획이 붙은 답을 답장 대상으로 정한다 */
  setReplyTo?: (target: ReplyTarget | null) => void;
}) {
  const router = useRouter();
  // 옆 패널을 여는 「할 일」 단추는 메인 내비게이션의 「할 일」 곳이 대신한다(todo-screen spec REQ6, DECISION3).
  const openTodo = useCallback(() => router.push("/todo"), [router]);

  const tasks = useConversationTasks(
    conversationId,
    `${refreshKey}:${taskRefresh}`,
  );
  const attachedHandoffs = useMemo(
    () => new Set(tasks.cards.flatMap((card) => card.handoffIds)),
    [tasks.cards],
  );
  // 지금 대화 안에 보이는 답의 실행 번호와 사람 메시지 번호다. 다시 생성해 이전 버전으로 숨었거나 아직 받지 않은 답의 카드는 대화 맨 아래에 그린다.
  // `/` 스킬로 맡긴 일 카드는 그 질문 아래에 붙는다(multi-task-card 스펙 DECISION31).
  const { shownAnswers, shownQuestions } = useMemo(
    () =>
      shownAnchors(
        visibleTurns(turns, selectedVersions).visible,
        sending ? liveExecutionId : null,
      ),
    [turns, selectedVersions, sending, liveExecutionId],
  );
  // 계획 카드가 놓인 자리다. 이전 버전의 답과 읽기 전용 대화는 읽기만 되고, 흐르는 답의 계획은 단추를 막는다(plan-preview design 「열린 계획」).
  const planPlace = useMemo(
    () =>
      planPlaceOf({
        ...visibleTurns(turns, selectedVersions),
        writable: conversation?.writable !== false,
        liveExecutionId: sending ? liveExecutionId : null,
      }),
    [turns, selectedVersions, conversation?.writable, sending, liveExecutionId],
  );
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
  // 할 일 끝내기 확인 카드는 모든 대화에서 읽고 그 답의 할 일 카드 뒤에 둔다(follow-up-confirm-card design 「화면」).
  const confirms = useFollowUpConfirms({
    conversationId,
    refreshKey: `${refreshKey}:${taskRefresh}`,
    shownAnswers: todoAnswers,
  });
  // 대화에서 시작해 답이 내린 제안은 그 답 아래에 한 줄로 알린다(attention flow 「대화에서 시작한 제안」).
  const chatStarts = useFollowUpChatStarts({
    conversationId,
    refreshKey: `${refreshKey}:${taskRefresh}`,
    shownAnswers: todoAnswers,
  });
  // 예약 작업과 아침 브리핑의 일 카드가 끝난 뒤의 자리다. 결과 답 아래, 결과 답이 없으면 마지막으로 사람 차례가 된 메시지 아래다.
  const ended = useMemo(
    () =>
      endedTaskPlaces(
        tasks.cards,
        turns,
        visibleTurns(turns, selectedVersions).visible,
        shownAnswers,
        taskEnded,
      ),
    [tasks.cards, turns, selectedVersions, shownAnswers],
  );
  // 맡긴 일 카드는 답 아래에 모두, 답이 화면에 없으면 진행 중과 확인 필요만 대화 맨 아래에 그린다. 그 카드에 딸린 승인은 카드 안에 그린다.
  const places = useMemo(
    // 시간이 지난 카드는 끝난 카드처럼 답이 화면에 있을 때만 그린다. 새로 고친 뒤 옛 카드가 지금 카드보다 아래로 내려오지 않게 한다.
    () =>
      taskCardPlaces(
        tasks.cards,
        shownAnswers,
        shownQuestions,
        taskActive,
        ended,
      ),
    [tasks.cards, shownAnswers, shownQuestions, ended],
  );
  // 사람 차례가 되어 맨 아래로 옮긴 카드와 옮길 메시지다(work-in-view design "옮길 자리 계산"). 옮긴 카드는 원래 자리에 한 줄만 남는다.
  const moves = useMemo(
    () =>
      movedTaskPlaces(
        tasks.cards,
        visibleTurns(turns, selectedVersions).visible,
        sending ? liveExecutionId : null,
      ),
    [tasks.cards, turns, selectedVersions, sending, liveExecutionId],
  );
  const freshMoves = useFreshMoves(moves.moved, tasks.ready);
  // 답 없이 실패한 결과 전달은 실패한 때의 마지막 메시지 아래에 둔다. 그 뒤 대화가 이어졌으면 그리지 않는다.
  const failed = useMemo(
    () =>
      failedDeliveryPlaces(
        tasks.failedDeliveries,
        turns,
        visibleTurns(turns, selectedVersions).visible,
        withoutQuietScheduled(turns),
      ),
    [tasks.failedDeliveries, turns, selectedVersions],
  );
  const flowTasks = useMemo(
    () => [
      ...places.flow,
      ...[...moves.moved].filter((card) => !places.flow.includes(card)),
    ],
    [places.flow, moves.moved],
  );
  // 대화에 그린 일 카드다. 진행 띠는 여기 없는 카드를 그리지 않아 화면 밖으로 센다(work-in-view spec REQ4).
  const drawnTaskKeys = useMemo(
    () =>
      new Set(
        [
          // 흐름 카드는 붙을 답이나 질문이 지금 그려질 때만 그 아래에 그린다.
          ...places.flow.filter((card) =>
            card.answerExecutionId !== null
              ? shownAnswers.has(card.answerExecutionId)
              : card.anchorMessageId !== null &&
                shownQuestions.has(card.anchorMessageId),
          ),
          ...moves.moved,
          ...drawnLooseCards(places.loose),
        ].map(taskCardKey),
      ),
    [places, moves.moved, shownAnswers, shownQuestions],
  );
  const attachedApprovals = useMemo(
    () => new Set(flowTasks.flatMap((card) => card.approvalIds)),
    [flowTasks],
  );
  // 그린 일 카드의 줄이 띄운 상품 카드는 그 줄 안에 그린다(purchase-flow design 「PR7 카드 한 장(웹)」).
  const lineSets = useMemo(() => lineOfferSets(flowTasks), [flowTasks]);
  const offers = useProductOffers({
    conversationId,
    refreshKey,
    shownAnswers,
    inLines: lineSets.inLines,
    timedOut: lineSets.timedOut,
    expiredLogins: lineSets.expiredLogins,
    linesReady: tasks.answered,
  });
  const approvals = useApprovalList({
    conversationId,
    refreshKey: refreshKey + (approvalRetry?.version ?? 0),
    attached: attachedApprovals,
    shownAnswers,
    retry: approvalRetry,
  });
  const changes = useSiteChanges(
    conversation?.writable === false ? null : conversationId,
    refreshKey,
    shownAnswers,
  );
  const accounts = useAccountCards(
    conversation?.writable === false ? null : conversationId,
    refreshKey,
    shownAnswers,
  );
  const handoffs = useConversationHandoffs({
    conversationId,
    refreshKey: `${refreshKey}:${changes.revision}`,
    attached: attachedHandoffs,
    shownAnswers,
    placesReady: !messagesLoading && tasks.answered,
    keptLine:
      turns.findLast(
        (turn) =>
          turn.role === "SYSTEM" && turn.content === HANDOFF_PRESS_AGAIN,
      )?.id ?? null,
    writable: conversation?.writable !== false,
    onReopened: tasks.reload,
  });
  // 대화에 놓는 카드 목록이다. 종류를 더하면 그 훅을 부르고 놓을 자리의 묶음에 넣는다. 답 아래와 맨 아래의 자리, 셈, 알림 진입의 준비,
  // 변경 표시는 묶음에서 나온다. 맡긴 일 카드는 답과 질문, 옮긴 메시지를 함께 보아 묶음에 넣지 않는다.
  /** 답 안 요청 카드 자리에 그리는 것이다 */
  const requests = joinCardLists([
    changes,
    {
      forAnswer: (id) => [
        ...handoffs.loginCardsFor(id),
        ...handoffs.othersFor(id),
      ],
      loose: [...handoffs.looseLogins, ...handoffs.looseOthers],
      count: handoffs.count,
      version: `${handoffs.loginVersion}|${handoffs.othersVersion}`,
      ready: handoffs.ready,
    },
  ]);
  /** 답 바로 아래, 맡긴 일 카드보다 먼저 그리는 것이다. 상품 고르기 카드는 그 카드가 연 승인 카드보다 먼저 그린다 */
  const offered = joinCardLists([offers.list, approvals.list, accounts.list]);
  /** 맡긴 일 카드 뒤와 결과 메시지 아래에 그리는 할 일이다 */
  const todos = joinCardLists([chatStarts, followUps, confirms]);
  const lists = joinCardLists([requests, offered, todos]);
  const browserCards = useBrowserCards({
    conversationId,
    turns,
    shownAnswers,
    sending,
    activity,
    liveExecutionId,
    handoffs: handoffs.all,
    resumes: handoffs.resumes,
    approvals: approvals.actions,
  });
  const askAnswer =
    conversation?.writable === false
      ? null
      : activeAskAnswer(turns, selectedVersions, sending);
  // 하루가 지나 닫힌 마지막 카드는 세지 않는다(open-ask-cards 스펙 DECISION15).
  const askExpired = useAskExpired(askDeadline(askAnswer?.createdAt));
  const ask = askAnswer && !askExpired ? askAnswer.ask : null;
  const activeTasks = tasks.cards.filter(taskActive);
  const elsewhereCount = tasks.elsewhere.reduce(
    (sum, waiting) => sum + waiting.approvals + waiting.handoffs,
    0,
  );
  const counts = {
    running: activeTasks
      .filter((card) => card.state === "RUNNING")
      .map(taskCardKey),
    // 큰 작업 카드는 사람 손을 기다리는 하위 작업마다 센다(multi-task-card spec REQ9).
    needing: activeTasks.flatMap((card) =>
      Array<string>(cardNeedsCount(card)).fill(taskCardKey(card)),
    ),
    loose: lists.count + elsewhereCount + (ask ? 1 : 0),
  };
  const line = progressLine(counts);
  const navigation = taskCardNavigation({
    paging,
    shownAnswers,
    setPanelTarget,
    setDraft,
    shownMessage: (messageId) =>
      visibleTurns(turns, selectedVersions).visible.some(
        ({ turn }) => turn.id === messageId,
      ),
  });
  // 「고칠게요」 는 입력창을 채우고 그 계획이 붙은 답을 답장 대상으로 정한다(plan-preview spec REQ8). 이어 쓸 수 없는 대화에는 없다.
  const onEditPlan: PlanCardActions["onEditPlan"] =
    conversation?.writable === false || !setReplyTo
      ? undefined
      : (card, choices) => {
          const target = planEditTarget(turns, card, choices);
          if (target === null) return;
          setReplyTo(target.reply);
          setDraft(target.draft);
          target.focus();
        };
  const taskActions: TaskCardActions = {
    ...taskStopActions({
      conversationId,
      setPanelTarget,
      applyStop: tasks.applyStop,
      applyCard: tasks.applyCard,
    }),
    ...planStartAction({ conversationId, applyCard: tasks.applyCard }),
    planPlace: planPlace.place,
    onEditPlan,
    handoffsOf: (ids) =>
      handoffs.shown.filter((handoff) => ids.includes(handoff.handoffId)),
    loginCardsOf: (ids) => handoffs.attachedLoginCards(ids),
    onOpenHandoff: handoffs.open,
    handoffScreenFor: handoffs.screenFor,
    onDoneHandoff: handoffs.done,
    handoffErrorOf: handoffs.retryErrorOf,
    onReopenLogin: handoffs.reopen,
    onResult: (card) => void navigation.onResult(card),
    onRetry: (card) => void navigation.onRetry(card),
    onRetryDelivery,
    deliveryRetrying,
    offerOf: offers.offerOf,
    renderOffer: offers.renderInLine,
    retryOffer: offers.retry,
  };
  const goTo = (card: TaskCard) => void navigation.goTo(card);

  // 승인 알림 진입은 메시지까지 읽어 카드가 제자리에 그려진 뒤 그 카드로 간다.
  // 이력을 다 읽어 목록이 그려진 뒤 찾는다. 대화 줄이 없는 빈 대화도 맨 아래 카드가 있으면 찾는다.
  const seekFlowTodo = useFlowTodoSeek(
    conversationId,
    !messagesLoading,
    `${turns.length}:${lists.version}:${tasks.cards.length}:${tasks.elsewhere.length}`,
  );
  // 넘기기 알림 진입은 원격 화면을 펼친 채 메시지와 카드가 그려진 뒤 그 넘기기 카드로 간다(todo-screen spec REQ8).
  const { entrySeek, clearEntrySeek } = handoffs;
  useEffect(() => {
    if (entrySeek === null) return;
    seekFlowTodo({ handoff: entrySeek });
    clearEntrySeek();
  }, [entrySeek, clearEntrySeek, seekFlowTodo]);
  useAccountEntry(
    conversationId,
    handoffs.all.length > 0,
    accounts.entry,
    seekFlowTodo,
  );
  useFlowEntry({
    conversationId,
    // 내부 점검에서 기다리는 승인과 넘기기도 맡긴 일 응답의 `elsewhere` 로 받은 뒤 진입을 처리한다.
    ready: lists.ready && tasks.ready,
    onEntry: seekFlowTodo,
  });

  const taskView = (card: TaskCard) => (
    <TaskCardView
      key={taskCardKey(card)}
      card={card}
      actions={taskActions}
      renderApproval={approvals.renderAttached}
    />
  );
  /** 원래 자리에 그릴 것이다. 옮긴 카드는 한 줄만 남기고, 누르면 옮겨 간 카드로 간다(spec REQ2) */
  const slotView = (card: TaskCard) =>
    moves.moved.has(card) ? (
      <Collapse
        key={`moved-${taskCardKey(card)}`}
        open
        appear={freshMoves.has(taskCardKey(card))}
      >
        <MovedCardLine card={card} onGo={goTo} />
      </Collapse>
    ) : (
      taskView(card)
    );
  /** 그 메시지 아래로 옮긴 카드다. 이 화면에서 옮기는 것을 본 카드만 펼쳐지며 나타난다 */
  const movedView = (card: TaskCard) => (
    <Collapse
      key={`moved-card-${taskCardKey(card)}`}
      open
      appear={freshMoves.has(taskCardKey(card))}
      data-moved-card={taskCardKey(card)}
    >
      {taskView(card)}
    </Collapse>
  );
  /** 그 답 아래에 그릴 맡긴 일 카드다. */
  const tasksFor = answerTaskSlots({
    cards: tasks.cards,
    results: ended.byAnswer,
    offered,
    todos,
    taskView: slotView,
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
  return {
    openTodo, // 큰 비서의 얼굴과 이름을 누르면 메인 내비게이션의 「할 일」 화면으로 간다
    tasksReady: tasks.ready, // 「대화에서 보기」 진입이 카드로 가기 전에 기다린다
    messageCards: {
      // 기본 대화면 기본 비서 답의 이름을 숨긴다(chat-service-connection spec REQ13).
      room: conversation?.purpose === "ROOM",
      renderTasks: tasksFor,
      renderQuestionTasks: (messageId: number | string) =>
        questionTaskCards(tasks.cards, messageId).map(slotView),
      // 끝난 카드가 대화 끝에서 결과 답 아래로 갈 때도 읽던 위치를 다시 맞춘다.
      movedVersion: [
        ...[...moves.moved].map(
          (card) => `${taskCardKey(card)}>${card.movedAfterMessageId}`,
        ),
        ...[...ended.placed].map((card) => `${taskCardKey(card)}:ended`),
      ].join(","),
      renderMovedTasks: (messageId: number | string) =>
        typeof messageId === "number"
          ? [
              ...failedDeliveryRows(
                failed.byMessage.get(messageId) ?? [],
                onRetryDelivery,
                deliveryRetrying,
              ),
              ...(moves.byMessage.get(messageId) ?? []).map(movedView),
              ...(ended.byMessage.get(messageId) ?? []).map(taskView),
            ]
          : [],
      // 답 안에는 요청 카드 하나를 그린다. 로그인과 넘기기 카드는 그림 대신, 이어 간 답의 카드는 처음 요청 카드 자리에 보인다(chat-service-connection spec DECISION98).
      renderLogins: (executionId: number | null | undefined) =>
        browserCards.cardFor(
          executionId,
          requests.forAnswer,
          handoffs.closedFor,
        ),
      // 띄운 답이 화면에 없는 카드는 대화 맨 아래에 그린다. 내부 점검에서 기다리는 카드는 그 아래에 그린다.
      looseCards: [
        // 종류와 상관없이 띄운 답의 차례대로 놓아 옛 카드가 지금 카드보다 아래에 오지 않는다.
        ...looseInOrder([
          ...requests.loose,
          // 진행 중 카드는 맡긴 답이 화면에 없어도 대화 끝에 따로 그리지 않고 진행 띠가 알린다(work-in-view spec DECISION18).
          ...drawnLooseCards(places.loose)
            .filter((card) => !moves.moved.has(card))
            .map((card) => ({
              answer: looseTaskOrder(card),
              node: taskView(card),
            })),
          ...offered.loose,
        ]),
        ...failedDeliveryRows(failed.tail, onRetryDelivery, deliveryRetrying),
        // 할 일 제안은 만든 차례가 아니라 기한 순이라 섞지 않고 뒤에 모은다.
        ...todos.loose.map(({ node }) => node),
        tasks.elsewhere.length > 0 ? (
          <ElsewhereSection
            key="elsewhere"
            lines={tasks.elsewhere}
            refreshKey={refreshKey}
            onChanged={tasks.reload}
          />
        ) : null,
      ],
      tasksVersion: `${planPlace.version}|${tasks.cards.map((card) => `${taskCardKey(card)}:${card.movedAfterMessageId ?? ""}:${moves.moved.has(card)}:${card.state}:${card.plan?.state ?? ""}${card.plan?.plannedAt ?? ""}:${card.resultDelivery?.status ?? ""}:${card.subtasks.map((line) => `${line.subtaskId}${line.state}${line.expiredLogin?.reopen ?? ""}`).join(".")}`).join(",")}|${tasks.failedDeliveries.map((delivery) => delivery.afterMessageId ?? "").join(",")}|${deliveryRetrying}`,
      cardsVersion: `${lists.version}|${browserCards.version}`,
      waitingVersion: waitingKeys(tasks).join(","),
    },
    progress,
    /** 입력창 위 진행 띠다. 화면 밖 진행 중이거나 확인 필요인 일 카드를 한 줄로 알린다(work-in-view spec REQ4, REQ5) */
    strip: (
      <WorkStripBar
        conversationId={conversationId}
        cards={tasks.cards}
        drawn={drawnTaskKeys}
        watch={`${[...shownAnswers].join(".")}:${[...shownQuestions].join(".")}:${turns.length}:${String(turns[0]?.id)}:${String(turns.at(-1)?.id)}:${moves.moved.size}:${tasks.cards.map((card) => `${taskCardKey(card)}${card.state}${card.movedAfterMessageId ?? ""}`).join(",")}`}
        onGo={goTo}
      />
    ),
    /** 결과 메시지 아래에 그릴 할 일 카드다 */
    resultTodos: todos.forAnswer,
    /** 위 막대 "확인할 일" 이 1건 이상이다 */
    needsAction: needsCount(counts) > 0,
    status: browserCards.status,
    /** 자리를 옮겨 다니는 로그인과 연결, 저장한 계좌 카드다. 화면이 바뀌지 않는 한 곳에 둔다 */
    dockedCards: (
      <>
        {handoffs.dockedLogins}
        {accounts.docked}
      </>
    ),
  };
}

/**
 * 이 화면에서 새로 옮긴 카드의 열쇠다. 카드 목록을 처음 읽었을 때 이미 옮겨 있던 카드는 움직이지 않고 바로 보인다(새로 고침).
 * 그 뒤 옮긴 자리가 바뀐 카드만 나타나는 움직임을 받는다(work-in-view design "접힘 움직임").
 */
function useFreshMoves(
  moved: ReadonlySet<TaskCard>,
  ready: boolean,
): ReadonlySet<string> {
  const current = new Map(
    [...moved].map((card) => [taskCardKey(card), card.movedAfterMessageId]),
  );
  const signature = [...current]
    .map(([key, target]) => `${key}>${target ?? ""}`)
    .join(",");
  const [seen, setSeen] = useState<{
    signature: string;
    places: Map<string, number | null>;
    fresh: ReadonlySet<string>;
  } | null>(null);
  // 옮긴 자리가 바뀌면 그린 값에서 바로 다시 계산한다(props 에서 상태를 고치는 React 의 방식).
  if (ready && seen?.signature !== signature) {
    const fresh = new Set<string>();
    if (seen !== null)
      for (const [key, target] of current)
        if (seen.places.get(key) !== target) fresh.add(key);
    setSeen({ signature, places: current, fresh });
  }
  return seen?.fresh ?? NO_KEYS;
}

const NO_KEYS: ReadonlySet<string> = new Set();
