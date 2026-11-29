"use client";

import {
  Fragment,
  useLayoutEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { cn } from "cn";
import { Skeleton } from "@/components/ui/skeleton";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { AssistantRow, MessageBubble, type Turn } from "./message-bubble";
import { DelegationLines } from "./delegation-lines";
import { mergeDelegations, type DelegationLine } from "@/lib/delegation";
import { answerAgentOf, pendingAnswerLabel } from "@/lib/mention";
import { ActivityBlock } from "./activity/activity-block";
import type { ActivityState } from "./activity/activity-state";
import { WaitingIndicator } from "./waiting-indicator";
import { OutgoingMessageView } from "./outgoing-message";
import type { OutgoingMessage } from "./composer-attachment-utils";
import { MemoryCaptureList } from "./memory-capture-list";
import type { MemoryCapture } from "@/lib/memory-capture-api";
import type { MemoryUse } from "@/lib/memory-use-api";
import { visibleTurns } from "./visible-turns";
import { isSteerTurn } from "./steer";
import type { ReplyTarget } from "@/lib/reply";
import { jumpToMessage } from "./use-reply-target";
import { GeneratedImages } from "./artifact/generated-images";
import { unboundLiveImages, withLiveImages } from "./artifact/live-images";

type Props = {
  turns: Turn[];
  outgoing?: OutgoingMessage | null;
  loading: boolean;
  sending: boolean;
  activity: ActivityState | null;
  conversationId: string | null;
  /** 흐름이 오래 걸린다고 한 번 알렸는지 */
  liveExpanded: boolean;
  onLiveExpandedChange(value: boolean): void;
  expandedOnDone: { executionId: number; expanded: boolean } | null;
  turnError: string | null;
  onOpenSaved(executionId: number): void;
  onOpenLive(): void;
  onRetry?(): void;
  selectedVersions: Record<number, number>;
  onVersionChange(slotId: number, index: number): void;
  onRegenerate?(): void;
  /** 마지막 답 끝의 질문에 답한다. 고른 답을 글로 만들어 다음 메시지로 보낸다 */
  onAnswer?(text: string): void;
  /** 답 아래 결과물 줄을 누르면 옆 패널에 그 파일을 연다 */
  onOpenArtifact(messageId: Turn["id"], path: string, name: string): void;
  /** 사용자 메시지 맨 앞의 스킬 커맨드를 칩으로 그린다. */
  skillCommandChips: boolean;
  /** 실패하거나 중지한 결과 전달을 다시 전달한다 */
  onRetryDelivery?(deliveryId: number): void;
  /** 다시 전달을 보내는 중이다. 알림 줄의 단추를 막는다 */
  deliveryRetrying?: boolean;
  /** 이 대화에서 에이전트가 남긴 기억 기록이다. 각 답 아래에 그 답의 실행 것만 보인다 */
  memoryCaptures?: MemoryCapture[];
  /** 기억 기록을 처리했다. 되돌리거나 거절한 줄의 번호를 주면 그 줄을 먼저 뺀다 */
  onMemoryCapturesChanged?(removedId?: number): void;
  /** 이 대화의 답마다 그 실행이 본문을 받은 기억이다. 각 답 아래에 그 답의 실행 것만 접어 보인다 */
  memoryUses?: MemoryUse[];
  /** `delegation` 사건으로 받은 맡긴 줄이다. 이력의 줄과 합쳐 그 실행의 답 아래에 그린다 */
  liveDelegations?: DelegationLine[];
  /** 답이 끝나기 전에 받은 그림 경로다. 흐르는 답이나 기다림 줄에 그린다 */
  liveImages?: string[];
  /** 지금 도는 turn 의 실행 번호다. 아직 저장되지 않은 답과 기다림 줄이 이 번호의 맡긴 줄을 그린다 */
  liveExecutionId?: number | null;
  /** 메시지나 그림을 집어 입력창 위에 둔다(스펙 chat-reference REQ1) */
  onReply?(target: ReplyTarget): void;
  /** 그 실행의 답 아래에 맡긴 일 카드를 그린다 */
  renderTasks?(executionId: number | null | undefined): ReactNode;
  /** 맡긴 일 카드가 바뀌면 바뀌는 값이다. 맨 아래 따라가기가 카드의 높이도 본다 */
  tasksVersion?: string;
};
export function MessageList({
  turns,
  outgoing,
  loading,
  sending,
  activity,
  conversationId,
  liveExpanded,
  onLiveExpandedChange,
  expandedOnDone,
  turnError,
  onOpenSaved,
  onOpenLive,
  onRetry,
  selectedVersions,
  onVersionChange,
  onRegenerate,
  onAnswer,
  onOpenArtifact,
  skillCommandChips,
  onRetryDelivery,
  deliveryRetrying,
  memoryCaptures = [],
  onMemoryCapturesChanged,
  memoryUses = [],
  liveDelegations = [],
  liveImages = [],
  liveExecutionId = null,
  onReply,
  renderTasks,
  tasksVersion = "",
}: Props) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  const shouldFollow = useRef(true);
  const [hasNewMessage, setHasNewMessage] = useState(false);
  // 대화가 바뀌면 그리는 중에 「새 메시지」 표시를 지운다.
  const [seenConversationId, setSeenConversationId] = useState(conversationId);
  if (seenConversationId !== conversationId) {
    setSeenConversationId(conversationId);
    setHasNewMessage(false);
  }
  const streamedAnswer = turns.some(
    (turn) =>
      typeof turn.id === "string" &&
      turn.id.startsWith("assistant-") &&
      turn.content,
  );
  const { visible, latestView } = visibleTurns(turns, selectedVersions);
  const pendingLabel = pendingAnswerLabel(visible.map(({ turn }) => turn));
  const lastVisible = visible.at(-1)?.turn;
  // 맡긴 질문은 맡긴 일 줄에서 상태를 보인다. steer 말풍선도 다시 시도할 질문에서 뺀다.
  const hasNoAnswer =
    lastVisible?.role === "USER" &&
    !isSteerTurn(lastVisible) &&
    !lastVisible.delegatedTo &&
    latestView &&
    !sending &&
    !outgoing;
  // 기억 기록은 turn 이 끝난 뒤 따로 읽혀 답 아래에 들어오므로 맨 아래 따라가기도 그 줄을 본다. 참고한 기억은 작업 과정 안에 있지만, 진행 중 블록을 펼친 채 끝난 답은 펼친 채로 저장되어 높이가 늘 수 있으므로 같이 본다. 펼침 상태는 넣지 않는다.
  const capturesVersion = memoryCaptures
    .map((capture) => `${capture.id}:${capture.status}`)
    .join(",");
  const usesVersion = memoryUses
    .map((use) => `${use.executionId}:${use.memoryId}`)
    .join(",");
  const contentVersion = `${turns.map((turn) => `${turn.id}:${turn.content.length}`).join("|")}:${sending}:${activity?.items.length}:${turnError}:${capturesVersion}:${usesVersion}:${outgoing?.items.map((item) => `${item.key}:${item.status}`).join("|")}:${liveDelegations.map((line) => `${line.executionId}:${line.status}`).join("|")}:${liveImages.length}:${tasksVersion}`;
  const pendingImages = unboundLiveImages(liveImages, turns);
  const hasLiveActivity = activity !== null && activity.items.length > 0;
  // 답이 아직 없으면 기다림 점이나 진행 중 블록이 비서 줄 하나에 들어온다. 답이 흘러나오면 그 답의 줄이 블록을 받는다.
  const pendingActivity = !streamedAnswer && hasLiveActivity;
  const waiting = !streamedAnswer && sending && !hasLiveActivity;
  const liveActivityBlock = activity ? (
    <ActivityBlock
      mode="live"
      state={activity}
      expanded={liveExpanded}
      onExpandedChange={onLiveExpandedChange}
      onOpenPanel={onOpenLive}
    />
  ) : null;
  // 아래 스크롤 맞춤보다 먼저 돌아야 바뀐 대화의 첫 그림부터 맨 아래를 따라간다.
  useLayoutEffect(() => {
    shouldFollow.current = true;
  }, [conversationId]);
  useLayoutEffect(() => {
    const element = scrollRef.current;
    if (!element || loading) return;
    if (shouldFollow.current) {
      element.scrollTop = element.scrollHeight;
      setHasNewMessage(false);
    } else {
      setHasNewMessage(true);
    }
  }, [contentVersion, loading]);
  // 답을 풀어 그리는 동안 실제 높이는 뒤늦게 늘어난다. 끝난 답의 작업 과정을 펼친 것은 따라가지 않는다.
  useLayoutEffect(() => {
    const element = scrollRef.current;
    const content = contentRef.current;
    if (!element || !content || loading || (!sending && !streamedAnswer))
      return;
    const observer = new ResizeObserver(() => {
      if (shouldFollow.current) element.scrollTop = element.scrollHeight;
    });
    observer.observe(content);
    observer.observe(element);
    return () => observer.disconnect();
  }, [loading, sending, streamedAnswer]);
  // 답장 상자를 누르면 원래 메시지로 간다(스펙 chat-reference REQ6, DECISION19).
  const jumpTo = (messageId: number) =>
    jumpToMessage(messageId, turns, onVersionChange, contentRef.current, () => {
      shouldFollow.current = false;
    });
  const scrollToBottom = () => {
    const element = scrollRef.current;
    if (!element) return;
    shouldFollow.current = true;
    element.scrollTo({
      top: element.scrollHeight,
      behavior: window.matchMedia("(prefers-reduced-motion: reduce)").matches
        ? "auto"
        : "smooth",
    });
    setHasNewMessage(false);
  };
  return (
    <div className="relative min-h-0 flex-1">
      <div
        ref={scrollRef}
        data-testid="message-scroll"
        onScroll={(event) => {
          const element = event.currentTarget;
          shouldFollow.current =
            element.scrollHeight - element.scrollTop - element.clientHeight <=
            100;
          if (shouldFollow.current) setHasNewMessage(false);
        }}
        // relative 가 없으면 안쪽의 sr-only(absolute) 기준 상자가 스크롤 상자 바깥이 되어 바깥 main 의 스크롤 높이를 늘린다.
        className="relative h-full overflow-y-auto px-1 py-3"
      >
        <div ref={contentRef} className="mx-auto w-full max-w-3xl">
          {loading ? (
            <div aria-label="메시지를 읽는 중" className="flex flex-col gap-5">
              <Skeleton className="h-[4.25rem]" />
              <Skeleton className="h-[4.25rem]" />
            </div>
          ) : turns.length === 0 && !sending && !activity && !outgoing ? (
            <p className="py-8 text-center text-sm text-muted-foreground">
              무엇이든 물어보세요.
            </p>
          ) : (
            <ol className="flex flex-col gap-6">
              {visible.map(
                (
                  { turn, userVersion, answerVersion, afterSystem, afterSteer },
                  index,
                ) => {
                  const pendingAssistant =
                    typeof turn.id === "string" &&
                    turn.id.startsWith("assistant-");
                  const isLast = visible.at(-1)?.turn.id === turn.id;
                  const nextTurn = visible[index + 1]?.turn;
                  return (
                    <Fragment key={turn.id}>
                      <MessageBubble
                        turn={turn}
                        conversationId={conversationId}
                        onOpenSaved={onOpenSaved}
                        initialActivityExpanded={
                          turn.executionId === expandedOnDone?.executionId &&
                          (expandedOnDone?.expanded ?? false)
                        }
                        latest={isLast}
                        streaming={pendingAssistant && sending}
                        userVersion={userVersion}
                        answerVersion={answerVersion}
                        onVersionChange={onVersionChange}
                        answerAgent={answerAgentOf(
                          turn,
                          pendingAssistant ? pendingLabel : null,
                        )}
                        canRegenerate={
                          isLast &&
                          turn.role === "ASSISTANT" &&
                          !turn.answeredBy &&
                          !afterSystem &&
                          !afterSteer &&
                          latestView &&
                          !sending
                        }
                        onRegenerate={onRegenerate}
                        onAnswer={
                          isLast &&
                          turn.role === "ASSISTANT" &&
                          latestView &&
                          !sending
                            ? onAnswer
                            : undefined
                        }
                        nextUserMessage={
                          turn.role === "ASSISTANT" &&
                          nextTurn?.role === "USER" &&
                          !isSteerTurn(nextTurn)
                            ? nextTurn.content
                            : undefined
                        }
                        onOpenArtifact={onOpenArtifact}
                        skillCommandChip={skillCommandChips}
                        onRetryDelivery={onRetryDelivery}
                        deliveryRetrying={deliveryRetrying}
                        memoryUses={memoryUses.filter(
                          (use) => use.executionId === turn.executionId,
                        )}
                        delegations={
                          turn.role === "ASSISTANT"
                            ? mergeDelegations(
                                turn.delegations,
                                liveDelegations,
                                pendingAssistant
                                  ? liveExecutionId
                                  : turn.executionId,
                              )
                            : undefined
                        }
                        onReply={onReply}
                        onJump={jumpTo}
                        liveImages={
                          pendingAssistant && sending
                            ? pendingImages
                            : undefined
                        }
                        liveActivity={
                          pendingAssistant && hasLiveActivity
                            ? liveActivityBlock
                            : undefined
                        }
                      />
                      {turn.role === "ASSISTANT" && renderTasks
                        ? renderTasks(
                            pendingAssistant
                              ? liveExecutionId
                              : turn.executionId,
                          )
                        : null}
                      {turn.role === "ASSISTANT" &&
                      typeof turn.executionId === "number" &&
                      onMemoryCapturesChanged ? (
                        <MemoryCaptureList
                          captures={memoryCaptures.filter(
                            (capture) =>
                              capture.executionId === turn.executionId,
                          )}
                          onChanged={onMemoryCapturesChanged}
                        />
                      ) : null}
                      {isLast && hasNoAnswer ? (
                        <li
                          data-testid="no-answer"
                          className="-mt-4 flex animate-fade-in items-center justify-end gap-2 text-xs text-muted-foreground"
                        >
                          <span>답을 받지 못했어요</span>
                          {onRetry ? (
                            <Button
                              type="button"
                              variant="link"
                              size="xs"
                              onClick={onRetry}
                            >
                              다시 시도
                            </Button>
                          ) : null}
                        </li>
                      ) : null}
                    </Fragment>
                  );
                },
              )}
              {outgoing ? <OutgoingMessageView message={outgoing} /> : null}
              {pendingActivity || waiting ? (
                <AssistantRow
                  data-testid="pending-assistant"
                  agent={answerAgentOf({}, pendingLabel)}
                  className="animate-message-assistant"
                >
                  {pendingActivity ? liveActivityBlock : <WaitingIndicator />}
                  <GeneratedImages
                    images={withLiveImages([], pendingImages)}
                    conversationId={conversationId}
                    messageId="live-images"
                  />
                  <DelegationLines
                    lines={mergeDelegations(
                      [],
                      liveDelegations,
                      liveExecutionId,
                    )}
                  />
                  {renderTasks?.(liveExecutionId)}
                </AssistantRow>
              ) : null}
              {turnError ? (
                <li data-testid="turn-error" className="animate-fade-in">
                  <Notice variant="error">
                    {turnError}
                    {onRetry && !hasNoAnswer ? (
                      <Button
                        type="button"
                        variant="link"
                        size="xs"
                        data-testid="turn-error-retry"
                        onClick={onRetry}
                        className="ml-2"
                      >
                        다시 시도
                      </Button>
                    ) : null}
                  </Notice>
                </li>
              ) : null}
            </ol>
          )}
        </div>
      </div>
      {hasNewMessage ? (
        <button
          type="button"
          onClick={scrollToBottom}
          className={cn(
            "absolute bottom-3 left-1/2 -translate-x-1/2",
            "rounded-full border border-border bg-background px-3 py-1.5 text-xs shadow",
          )}
        >
          새 메시지
        </button>
      ) : null}
    </div>
  );
}
