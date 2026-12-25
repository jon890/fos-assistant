"use client";

import type { DelegationLine } from "@/lib/delegation";
import type { ChatEvent } from "@/lib/chat-event";
import type { DelegatedTools } from "@/lib/jelly-mood";
import { useRef, useState, useEffect, useLayoutEffect } from "react";
import { usePendingQueue } from "@/components/chat/use-pending-queue";
import { useMemoryCaptures } from "./use-memory-captures";
import { useMemoryUses } from "./use-memory-uses";
import { type ActivityState } from "./activity/activity-state";
import { EMPTY_PAGES, tailTurns, type PageState } from "@/lib/message-pages";
import type { Turn } from "./message-bubble";
import type { OutgoingMessage } from "./composer-attachment-utils";
import { useShellDisplayName } from "@/components/shell/app-shell";
import { useTurnFailure } from "./use-turn-failure";
import {
  SidePanelTarget,
  ObservedTurn,
  ObservedTurnFilter,
  AutoTurn,
  ConversationSessionProps,
} from "./conversation-session-types";
export function useConversationSessionState({
  initialConversationId,
  conversationId,
  refresh,
}: ConversationSessionProps) {
  const displayName = useShellDisplayName();
  const [turns, setTurns] = useState<Turn[]>([]);
  /** 마지막으로 그린 받은 줄이다. 받은 범위를 합칠 때 SSE 로 받은 가장 큰 번호를 읽는다 */
  const turnsRef = useRef<Turn[]>([]);
  /** 나눠 받은 대화 기록의 범위와 맨 위 앞에 더 있는지다(chat-paging 설계 「웹 상태」) */
  const [pages, setPages] = useState<PageState>(EMPTY_PAGES);
  /** 마지막 최근 30개 조회가 받은 가장 작은 단위 번호다. 그보다 앞의 줄은 끝부분을 다시 읽어도 바뀌지 않는다 */
  const tailLow = useRef<number | null>(null);
  /** `tailLow` 를 그리는 데 쓰는 값이다. 끝부분 신호(「새 메시지」, 기억 다시 읽기)가 이 번호 이상의 줄만 본다 */
  const [tailStart, setTailStart] = useState<number | null>(null);
  /** 그린 뒤 스크롤해 강조할 메시지 번호다. 받지 않은 줄을 연 뒤에도 목록이 그린 다음에 옮긴다 */
  const [jumpTarget, setJumpTarget] = useState<number | null>(null);
  const conversationIdRef = useRef<string | null>(initialConversationId);
  const [draft, setDraft] = useState("");
  const [outgoing, setOutgoing] = useState<OutgoingMessage | null>(null);
  const [sending, setSending] = useState(false);
  const [activity, setActivity] = useState<ActivityState | null>(null);
  const [liveExpanded, setLiveExpanded] = useState(false);
  const liveExpandedRef = useRef(false);
  const [expandedOnDone, setExpandedOnDone] = useState<{
    executionId: number;
    expanded: boolean;
  } | null>(null);
  // 옆 패널은 한 번에 하나다. 작업 과정과 결과물을 한 상태에 담아 둘이 같이 열리지 않게 한다.
  const [panelTarget, setPanelTarget] = useState<SidePanelTarget | null>(null);
  const currentExecutionId = useRef<number | null>(null);
  /** 도는 답의 실행 번호가 정해지기 전에 온 맡긴 실행의 도구 사건이다. `started` 를 받으면 그 답의 것만 넣는다 */
  const heldDelegationActivity = useRef<ChatEvent[]>([]);
  const [executionId, setExecutionId] = useState<number | null>(null);
  const [stopRequested, setStopRequested] = useState(false);
  /** `delegation` 사건으로 받은 맡긴 줄이다. 대화가 바뀌면 이 상태째 새로 만든다 */
  const [liveDelegations, setLiveDelegations] = useState<DelegationLine[]>([]);
  /** `delegation_activity` 로 모은 맡긴 실행마다의 도는 도구다. 맡긴 일 카드의 캐릭터가 읽는다. 대화가 바뀌면 함께 새로 만든다 */
  const [delegatedTools, setDelegatedTools] = useState<DelegatedTools>(
    () => new Map(),
  );
  /** `image` 사건으로 받은, 아직 답에 묶이지 않은 그림 경로다. turn 이 시작하거나 끝나면 비운다 */
  const [liveImages, setLiveImages] = useState<string[]>([]);
  /**
   * 이 창의 스트림 없이 도는 turn 을 보고 있다.
   *
   * <p>보낸 창은 스트림이 이어지는 동안 자기 스트림으로 끝을 알므로 이 값을 쓰지 않는다. 대화를 열 때 도는
   * turn 이 있거나, 보낸 창의 스트림이 끝 사건 없이 끊겼는데 turn 이 아직 돌 때만 채운다.
   */
  const [observing, setObserving] = useState<ObservedTurn | null>(null);
  /** 보는 중일 때만 채운다. `observing` 을 비우는 자리에서 함께 비운다. */
  const observedTurnFilter = useRef<ObservedTurnFilter | null>(null);
  const autoTurn = useRef<AutoTurn | null>(null);
  /** 닿지 않은 도는 turn 조회를 뒤에서 다시 묻는 차례의 번호다. 마지막 차례만 이어 묻는다(`follow-server-turn.ts`) */
  const followAttempt = useRef(0);
  /**
   * 이 창이 보낸 turn(보내기, 다시 시도)이 도는 동안 그 turn 의 임시 식별자를 담는다.
   *
   * <p>그동안 대화 단위 SSE 로 온 일은 `conversationTasks` 에 순서대로 보류한다. 곧바로 그리면 자동 turn 의
   * 작업 과정과 답 줄을 보낸 turn 의 끝 처리(작업 과정 비우기, 이력 다시 읽기, 입력창 풀기)가 지운다.
   */
  const sentTurnToken = useRef<string | null>(null);
  const conversationTasks = useRef<(() => Promise<void>)[]>([]);
  const drainingConversationTasks = useRef(false);
  const [selectedVersions, setSelectedVersions] = useState<
    Record<number, number>
  >({});
  /** 「결과 다시 전달」 요청을 보내고 끝나기를 기다리는 중이다. 알림 줄의 단추를 막는다 */
  const [deliveryRetrying, setDeliveryRetrying] = useState(false);
  /** 보낸 스킬 커맨드의 이름이 이 에이전트에 없었다. 입력창 아래에 알리고 다음 보내기를 시작하면 지운다 */
  const [unknownSkill, setUnknownSkill] = useState<string | null>(null);
  /** `/` 목록에 띄울 스킬 이름과 설명, 그 목록을 읽은 에이전트다. 에이전트를 바꾸면 그 에이전트의 목록을 다시 읽는다 */
  const [skillCommands, setSkillCommands] = useState<{
    agentCode: string;
    names: string[];
    descriptions: Record<string, string>;
  } | null>(null);
  const [notFound, setNotFound] = useState(false);
  /** 입력창이 보내기를 막고 있다. 빈 대화를 만들거나 사진을 올리는 중이면 추천 질문도 막는다 */
  const [composerBlocking, setComposerBlocking] = useState(false);
  /**
   * 새 대화로 시작했는지다. 메시지가 없는 동안 새 대화 화면을 그린다.
   *
   * <p>사진을 먼저 올려 대화 번호가 생겨도 참으로 남는다. 주소로 연 대화는 메시지를 읽는 동안에도 거짓이다.
   */
  const freshStart = initialConversationId === null;
  const [messagesLoading, setMessagesLoading] = useState(
    initialConversationId !== null,
  );
  const {
    error,
    setError,
    reportComposerTurnError,
    turnError,
    setTurnError,
    clearTurnFailure,
  } = useTurnFailure(turns, messagesLoading, () => {
    // 실패로 멈춘 작업 과정도 함께 치운다. 새 turn 이 도는 중이면 그 turn 의 것이라 둔다.
    if (!sending) setActivity(null);
  });
  /** 연 대화의 이력을 처음 읽은 때다. 그 뒤에 한참 지나 처음 붙은 대화 단위 SSE 는 사이의 사건을 놓쳤을 수 있다 */
  const historyReadAt = useRef<number | null>(null);
  const selectionVersion = useRef(0);
  /**
   * 이 부품이 없어졌다. 그 뒤에 온 사건이 `ChatPanel` 의 대화 식별자를 바꾸지 않게 한다.
   *
   * <p>부르는 자리마다 `selectionVersion` 비교가 먼저 막는다. 그 비교를 빠뜨린 자리가 생겨도 새 대화 화면의
   * 글이 앞 대화에 저장되지 않게 한 번 더 막는 것이다.
   */
  const disposed = useRef(false);
  const pending = usePendingQueue(conversationId);
  /** 대기 줄의 취소나 보내기 요청이 도는 중이다. 그동안 대기 줄의 단추를 잠근다 */
  const [pendingBusy, setPendingBusy] = useState(false);
  /** 승인 줄을 다시 읽게 하는 값이다. `approval` 사건과 알림 줄을 받을 때 올린다 */
  const [approvalRefresh, setApprovalRefresh] = useState(0);
  /** 맡긴 일 카드를 다시 읽게 하는 값이다. 맡긴 실행의 도구 사건과 중간 안내 알림(`task_progress`)이 올린다(spec mobile-default-chat REQ8) */
  const [taskPulse, setTaskPulse] = useState(0);
  // 끝부분에 답이 새로 저장되거나 turn 이 끝나면(`sending` 이 거짓이 되면) 그 답의 기억 기록과 참고한 기억을 다시 읽는다.
  // 앞선 기록을 받을 때마다 대화 전체를 다시 읽지 않게 끝부분 답만 본다(chat-paging 설계 「기억 사용」).
  const tailExecutionIds = answerExecutionIds(tailTurns(turns, tailStart));
  const memoryCaptureKey = `${sending}:${tailExecutionIds.join(",")}`;
  const memoryCaptures = useMemoryCaptures(conversationId, memoryCaptureKey);
  const memoryUses = useMemoryUses(
    conversationId,
    answerExecutionIds(turns),
    tailExecutionIds,
    memoryCaptureKey,
  );
  /** 대기 메시지로 더하는 요청이 도는 중이다. 같은 글이 두 번 쌓이지 않게 그동안의 보내기를 받지 않는다 */
  const enqueueing = useRef(false);
  /** 대기 줄에 쌓인 글이 있는지다. 대화 단위 SSE 의 처리기는 연결을 열 때의 렌더에 묶여 있어 최신 값을 여기서 읽는다 */
  const hasPendingItems = useRef(false);

  useLayoutEffect(() => {
    turnsRef.current = turns;
  }, [turns]);

  useLayoutEffect(() => {
    hasPendingItems.current = pending.queue.items.length > 0;
  }, [pending.queue]);

  // 이 부품이 없어진 뒤에 온 응답과 스트림 사건을 버린다. 받던 스트림은 서버에서 계속 돌고 계속 읽힌다.
  useEffect(() => {
    // 개발 모드는 effect 를 한 번 정리하고 다시 돌린다. 그때 다시 살아 있는 것으로 둔다.
    disposed.current = false;
    return () => {
      disposed.current = true;
      selectionVersion.current += 1;
      sentTurnToken.current = null;
      conversationTasks.current = [];
      autoTurn.current = null;
    };
  }, []);
  return {
    refresh,
    displayName,
    turns,
    setTurns,
    turnsRef,
    pages,
    setPages,
    tailLow,
    tailStart,
    setTailStart,
    jumpTarget,
    setJumpTarget,
    conversationIdRef,
    draft,
    setDraft,
    outgoing,
    setOutgoing,
    sending,
    setSending,
    activity,
    setActivity,
    liveExpanded,
    setLiveExpanded,
    liveExpandedRef,
    expandedOnDone,
    setExpandedOnDone,
    panelTarget,
    setPanelTarget,
    currentExecutionId,
    heldDelegationActivity,
    executionId,
    setExecutionId,
    stopRequested,
    setStopRequested,
    liveDelegations,
    setLiveDelegations,
    delegatedTools,
    setDelegatedTools,
    liveImages,
    setLiveImages,
    observing,
    setObserving,
    observedTurnFilter,
    autoTurn,
    followAttempt,
    sentTurnToken,
    conversationTasks,
    drainingConversationTasks,
    selectedVersions,
    setSelectedVersions,
    error,
    setError,
    turnError,
    setTurnError,
    reportComposerTurnError,
    clearTurnFailure,
    deliveryRetrying,
    setDeliveryRetrying,
    unknownSkill,
    setUnknownSkill,
    skillCommands,
    setSkillCommands,
    notFound,
    setNotFound,
    composerBlocking,
    setComposerBlocking,
    freshStart,
    messagesLoading,
    setMessagesLoading,
    historyReadAt,
    selectionVersion,
    disposed,
    pending,
    pendingBusy,
    setPendingBusy,
    approvalRefresh,
    setApprovalRefresh,
    taskPulse,
    setTaskPulse,
    memoryCaptureKey,
    memoryCaptures,
    memoryUses,
    enqueueing,
    hasPendingItems,
  };
}
export type ConversationSessionState = ReturnType<
  typeof useConversationSessionState
>;

function answerExecutionIds(turns: Turn[]): number[] {
  return turns.flatMap((turn) =>
    turn.role === "ASSISTANT" && typeof turn.executionId === "number"
      ? [turn.executionId]
      : [],
  );
}
