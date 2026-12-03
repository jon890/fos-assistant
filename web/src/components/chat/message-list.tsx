"use client";

import { Fragment, memo, useEffect, useMemo, useRef, useState } from "react";
import { ArrowDown } from "lucide-react";
import { cn } from "cn";
import { Skeleton } from "@/components/ui/skeleton";
import { AssistantRow, MessageBubble } from "./message-bubble";
import type { Props } from "./message-list-types";
import { DelegationLines } from "./delegation-lines";
import { mergeDelegations } from "@/lib/delegation";
import { answerAgentOf, pendingAnswerLabel } from "@/lib/mention";
import { ActivityBlock } from "./activity/activity-block";
import { WaitingIndicator } from "./waiting-indicator";
import { OutgoingMessageView } from "./outgoing-message";
import { MemoryCaptureList } from "./memory-capture-list";
import { memoryCapturesForAnswer } from "./memory-captures-for-answer";
import { lastSavedAnswerIndex, pagedVisibleTurns } from "./visible-turns";
import { isSteerTurn } from "./steer";
import { tailTurns } from "@/lib/message-pages";
import { usePageAnchors } from "./use-page-anchors";
import { PageGap, PageTop } from "./page-gap";
import { GeneratedImages } from "./artifact/generated-images";
import { unboundLiveImages, withLiveImages } from "./artifact/live-images";
import { sameRowProps, useStableHandler } from "./row-memo";
import { QueuedBubbles } from "./queued-bubble";
import { NoAnswerRow, TurnErrorRow } from "./list-notices";
import {
  readMarkerTarget,
  rowPendingIds,
  visibleQueued,
} from "./queued-bubbles";

/** 답마다 그리는 기억 기록 줄이다. 기록이 그대로면 답을 받는 동안 다시 그리지 않는다 */
const AnswerMemoryCaptures = memo(MemoryCaptureList, sameRowProps);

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
  room = false,
  onReply,
  renderTasks,
  looseLogins,
  renderLogins,
  tasksVersion = "",
  paging,
  jumpTarget,
  queued,
}: Props) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  /** 받지 않은 원문을 열지 못했다. 목록 아래에 잠시 알린다(chat-paging 설계 DECISION6) */
  const [openFailed, setOpenFailed] = useState(false);
  const openFailedTimer = useRef<number | undefined>(undefined);
  useEffect(() => () => window.clearTimeout(openFailedTimer.current), []);
  const streamedAnswer = turns.some(
    (turn) =>
      typeof turn.id === "string" &&
      turn.id.startsWith("assistant-") &&
      turn.content,
  );
  const { visible, latestView, gapAfter } = useMemo(
    () => pagedVisibleTurns(turns, paging.pages.ranges, selectedVersions),
    [turns, paging.pages.ranges, selectedVersions],
  );
  // 메시지 줄은 넘겨받은 값이 그대로면 다시 그리지 않는다(`MessageBubble`). 부모가 매번 새로 만드는 함수도 같은 참조로 넘긴다.
  const openSaved = useStableHandler(onOpenSaved)!;
  const changeVersion = useStableHandler(onVersionChange)!;
  const regenerateLatest = useStableHandler(onRegenerate);
  const answerLatest = useStableHandler(onAnswer);
  const openArtifact = useStableHandler(onOpenArtifact);
  const retryDelivery = useStableHandler(onRetryDelivery);
  const reply = useStableHandler(onReply);
  const capturesChanged = useStableHandler(onMemoryCapturesChanged);
  const lastRegularId = visible.findLast((line) => !line.interjected)?.turn.id;
  // 이 위치보다 앞의 답은 답하지 않은 선택 카드를 닫는다(`lastSavedAnswerIndex`)
  const lastAnswerIndex = lastSavedAnswerIndex(visible);
  // 대기 말풍선은 행 말풍선으로 보이는 글을 빼고 목록 맨 끝에 그린다. 보통 보내기의 띄운 말풍선은 차례가 열린 뒤에 "읽음" 이 된다.
  const queuedItems = visibleQueued(queued?.items ?? [], rowPendingIds(turns));
  const marker = readMarkerTarget(
    visible.map(({ turn }) => turn),
    queuedItems,
    { tempStarted: !sending || liveExecutionId !== null },
  );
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
  // 끝부분 신호다. 앞선 기록을 붙이거나 구간을 채워도, 그 답에 늦게 온 기억 사용도 「새 메시지」 를 켜지 않는다(chat-paging 스펙 REQ6).
  const tail = tailTurns(turns, paging.tailStart);
  const tailIds = new Set(tail.map((turn) => turn.executionId));
  // 기억 기록은 turn 이 끝난 뒤 따로 읽혀 답 아래에 들어오므로 맨 아래 따라가기도 그 줄을 본다. 참고한 기억은 작업 과정 안에 있지만, 진행 중 블록을 펼친 채 끝난 답은 펼친 채로 저장되어 높이가 늘 수 있으므로 같이 본다. 펼침 상태는 넣지 않는다.
  const capturesVersion = memoryCaptures
    .filter((capture) => tailIds.has(capture.executionId))
    .map((capture) => `${capture.id}:${capture.status}`)
    .join(",");
  const usesVersion = memoryUses
    .filter((use) => tailIds.has(use.executionId))
    .map((use) => `${use.executionId}:${use.memoryId}`)
    .join(",");
  const tailVersion = `${tail.map((turn) => `${turn.id}:${turn.content.length}`).join("|")}:${sending}:${activity?.items.length}:${turnError}:${capturesVersion}:${usesVersion}:${outgoing?.items.map((item) => `${item.key}:${item.status}`).join("|")}:${liveDelegations.map((line) => `${line.executionId}:${line.status}`).join("|")}:${liveImages.length}:${tasksVersion}:${queuedItems.map((item) => item.id).join(",")}`;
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
  const anchors = usePageAnchors({
    scrollRef,
    contentRef,
    conversationId,
    loading,
    sending,
    streamedAnswer,
    tailVersion,
    turns,
    paging,
    jumpTarget,
    onVersionChange,
  });
  // 답장 상자를 누르면 원래 메시지로 간다(스펙 chat-reference REQ6). 받지 않은 원문은 주변을 받아 연다(chat-paging REQ4).
  const jumpTo = useStableHandler((messageId: number) => {
    void paging.openMessage({ messageId }).then((loaded) => {
      if (loaded) return paging.jumpTo(messageId);
      setOpenFailed(true);
      window.clearTimeout(openFailedTimer.current);
      openFailedTimer.current = window.setTimeout(
        () => setOpenFailed(false),
        3000,
      );
    });
  });
  return (
    <div className="relative min-h-0 flex-1">
      <div
        ref={scrollRef}
        data-testid="message-scroll"
        onScroll={(event) => anchors.onScroll(event.currentTarget)}
        // relative 가 없으면 안쪽의 sr-only(absolute) 기준 상자가 스크롤 상자 바깥이 되어 바깥 main 의 스크롤 높이를 늘린다.
        className="relative h-full overflow-y-auto px-1 py-3"
      >
        <div ref={contentRef} className="mx-auto w-full max-w-3xl">
          {loading ? (
            <div aria-label="메시지를 읽는 중" className="flex flex-col gap-5">
              <Skeleton className="h-[4.25rem]" />
              <Skeleton className="h-[4.25rem]" />
            </div>
          ) : turns.length === 0 &&
            !sending &&
            !activity &&
            !outgoing &&
            queuedItems.length === 0 ? (
            <p className="py-8 text-center text-sm text-muted-foreground">
              무엇이든 물어보세요.
            </p>
          ) : (
            <ol className="flex flex-col gap-6">
              <PageTop paging={paging} />
              {gapAfter.get(-1)?.map((gap) => (
                <PageGap key={gap.after} {...gap} paging={paging} />
              ))}
              {/* 끼어든 옮긴 줄과 알림 줄은 마지막 답 판정에서 뺀다. 그 뒤에 와도 다시 생성과 답하기가 남는다 */}
              {visible.map(
                (
                  { turn, userVersion, answerVersion, afterSystem, afterSteer },
                  index,
                ) => {
                  const pendingAssistant =
                    typeof turn.id === "string" &&
                    turn.id.startsWith("assistant-");
                  const isLastRegular = lastRegularId === turn.id;
                  // 카드와 사용자 답 사이에 알림 줄(맡긴 결과 도착 같은 것)이 끼어도 답을 되찾게 알림 줄은 건너뛴다.
                  const nextTurn = visible
                    .slice(index + 1)
                    .find((line) => line.turn.role !== "SYSTEM")?.turn;
                  return (
                    <Fragment key={turn.id}>
                      <MessageBubble
                        turn={turn}
                        conversationId={conversationId}
                        onOpenSaved={openSaved}
                        initialActivityExpanded={
                          turn.executionId === expandedOnDone?.executionId &&
                          (expandedOnDone?.expanded ?? false)
                        }
                        latest={isLastRegular}
                        streaming={pendingAssistant && sending}
                        userVersion={userVersion}
                        answerVersion={answerVersion}
                        onVersionChange={changeVersion}
                        room={room}
                        answerAgent={answerAgentOf(
                          turn,
                          pendingAssistant ? pendingLabel : null,
                        )}
                        canRegenerate={
                          isLastRegular &&
                          turn.role === "ASSISTANT" &&
                          !turn.answeredBy &&
                          !afterSystem &&
                          !afterSteer &&
                          latestView &&
                          !sending
                        }
                        onRegenerate={regenerateLatest}
                        onAnswer={
                          isLastRegular &&
                          turn.role === "ASSISTANT" &&
                          latestView &&
                          !sending
                            ? answerLatest
                            : undefined
                        }
                        nextUserMessage={
                          turn.role === "ASSISTANT" &&
                          nextTurn?.role === "USER" &&
                          !isSteerTurn(nextTurn)
                            ? nextTurn.content
                            : undefined
                        }
                        superseded={
                          turn.role === "ASSISTANT" && index < lastAnswerIndex
                        }
                        onOpenArtifact={openArtifact}
                        skillCommandChip={skillCommandChips}
                        onRetryDelivery={retryDelivery}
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
                        onReply={reply}
                        onJump={jumpTo}
                        // 답 없음 줄이 같은 틈을 쓰면 "읽음" 은 띄우지 않는다.
                        readMarker={
                          marker?.kind === "turn" &&
                          marker.id === turn.id &&
                          !(isLastRegular && hasNoAnswer)
                        }
                        liveImages={
                          pendingAssistant && sending
                            ? pendingImages
                            : undefined
                        }
                        answerFooter={
                          turn.role === "ASSISTANT"
                            ? renderLogins?.(
                                pendingAssistant
                                  ? liveExecutionId
                                  : turn.executionId,
                              )
                            : null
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
                      capturesChanged ? (
                        <AnswerMemoryCaptures
                          captures={memoryCapturesForAnswer(
                            memoryCaptures,
                            turn.executionId,
                          )}
                          onChanged={capturesChanged}
                        />
                      ) : null}
                      {isLastRegular && hasNoAnswer ? (
                        <NoAnswerRow onRetry={onRetry} />
                      ) : null}
                      {gapAfter.get(index)?.map((gap) => (
                        <PageGap key={gap.after} {...gap} paging={paging} />
                      ))}
                    </Fragment>
                  );
                },
              )}
              {outgoing ? <OutgoingMessageView message={outgoing} /> : null}
              {pendingActivity || waiting ? (
                <AssistantRow
                  data-testid="pending-assistant"
                  room={room}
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
                  {renderLogins?.(liveExecutionId)}
                  {renderTasks?.(liveExecutionId)}
                </AssistantRow>
              ) : null}
              {looseLogins?.length ? <li>{looseLogins}</li> : null}
              {turnError ? (
                <TurnErrorRow
                  message={turnError}
                  onRetry={hasNoAnswer ? undefined : onRetry}
                />
              ) : null}
              {queued && queuedItems.length > 0 ? (
                <QueuedBubbles
                  {...queued}
                  items={queuedItems}
                  readMarkerId={marker?.kind === "queued" ? marker.id : null}
                />
              ) : null}
            </ol>
          )}
        </div>
      </div>
      {openFailed ? (
        <p
          role="status"
          className="absolute bottom-12 left-1/2 -translate-x-1/2 rounded-md bg-accent px-3 py-1.5 text-xs"
        >
          원래 메시지를 불러오지 못했어요
        </p>
      ) : null}
      {/* 새 메시지가 오면 「새 메시지」 글을, 없어도 위로 올려 읽는 중이면 같은 자리에 아래 화살표를 보인다 */}
      {anchors.hasNewMessage || anchors.awayFromLatest ? (
        <button
          type="button"
          onClick={anchors.scrollToBottom}
          aria-label={anchors.hasNewMessage ? undefined : "최근 대화로"}
          title={anchors.hasNewMessage ? undefined : "최근 대화로"}
          className={cn(
            "absolute bottom-3 left-1/2 -translate-x-1/2",
            "rounded-full border border-border bg-background shadow",
            anchors.hasNewMessage
              ? "px-3 py-1.5 text-xs"
              : "grid size-9 place-items-center text-muted-foreground hover:text-foreground",
          )}
        >
          {anchors.hasNewMessage ? (
            "새 메시지"
          ) : (
            <ArrowDown className="size-4" aria-hidden />
          )}
        </button>
      ) : null}
    </div>
  );
}
