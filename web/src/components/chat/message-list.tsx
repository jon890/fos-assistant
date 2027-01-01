"use client";

import { Fragment, memo, useMemo, useRef } from "react";
import { Skeleton } from "@/components/ui/skeleton";
import { AssistantRow, MessageBubble } from "./message-bubble";
import type { Props } from "./message-list-types";
import { DelegationLines } from "./delegation-lines";
import { mergeDelegations } from "@/lib/delegation";
import { answerAgentOf, pendingAnswerLabel } from "@/lib/mention";
import { ActivityBlock } from "./activity/activity-block";
import { useLiveAvatar, WaitingIndicator } from "./waiting-indicator";
import { OutgoingMessageView } from "./outgoing-message";
import { MemoryCaptureList } from "./memory-capture-list";
import { memoryCapturesForAnswer } from "./memory-captures-for-answer";
import { isPendingAnswer, pagedVisibleTurns } from "./visible-turns";
import { waitingContinues } from "./pending-answer";
import { useListAskCards } from "./use-list-ask-cards";
import type { ReplyQuote } from "./ask-replies";
import { isSteerTurn, steerMessageIdOf } from "./steer";
import { tailTurns } from "@/lib/message-pages";
import { usePageAnchors } from "./use-page-anchors";
import { PageGap, PageTop } from "./page-gap";
import { JumpToLatest } from "./jump-to-latest";
import { GeneratedImages } from "./artifact/generated-images";
import { unboundLiveImages, withLiveImages } from "./artifact/live-images";
import { sameRowProps, useStableHandler } from "./row-memo";
import { QueuedBubbles } from "./queued-bubble";
import type { HeldSteerControl } from "./steer-status";
import type { Turn } from "./message-types";
import { NoAnswerRow, TurnErrorRow } from "./list-notices";
import { requestBoxes } from "./request-boxes";
import { RequestBoxPart } from "./request-box";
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
  onAnswer,
  onOpenArtifact,
  assistantName = null,
  liveAvatar,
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
  renderQuestionTasks,
  renderMovedTasks,
  movedVersion = "",
  looseCards,
  renderLogins,
  tasksVersion = "",
  cardsVersion = "",
  waitingVersion = "",
  paging,
  jumpTarget,
  queued,
  openedQuestionId = null,
}: Props) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  const streamedAnswer = turns.some(
    (turn) => isPendingAnswer(turn) && turn.content,
  );
  const { visible, latestView, gapAfter } = useMemo(
    () => pagedVisibleTurns(turns, paging.pages.ranges, selectedVersions),
    [turns, paging.pages.ranges, selectedVersions],
  );
  // 메시지 줄은 넘겨받은 값이 그대로면 다시 그리지 않는다(`MessageBubble`). 부모가 매번 새로 만드는 함수도 같은 참조로 넘긴다.
  const openSaved = useStableHandler(onOpenSaved)!;
  const changeVersion = useStableHandler(onVersionChange)!;
  const openArtifact = useStableHandler(onOpenArtifact);
  const retryDelivery = useStableHandler(onRetryDelivery);
  const reply = useStableHandler(onReply);
  const capturesChanged = useStableHandler(onMemoryCapturesChanged);
  const lastRegularId = visible.findLast((line) => !line.interjected)?.turn.id;
  // 대기 말풍선은 행 말풍선으로 보이는 글을 빼고 목록 맨 끝에 그린다. 보통 보내기의 띄운 말풍선은 차례가 열린 뒤에 "읽음" 이 된다.
  const queuedItems = visibleQueued(queued?.items ?? [], rowPendingIds(turns));
  const cards = useListAskCards({
    visible,
    turns,
    queued: queued?.items,
    sending,
    latestView,
    onAnswer,
  });
  const marker = readMarkerTarget(
    visible.map(({ turn }) => turn),
    queuedItems,
    { tempStarted: !sending || liveExecutionId !== null },
  );
  // 멈춘 줄에 남은 steer 말풍선 글은 그 행 말풍선이 취소와 보내기를 그린다. 「보내기」 는 마지막 하나에만 둔다(mid-turn-message 설계).
  const heldSteerIds = new Map(
    (queued?.heldSteer ?? []).map((entry) => [
      entry.messageId,
      entry.pendingId,
    ]),
  );
  // 아직 이력을 다시 읽지 않은 말풍선은 임시 id 라 메시지 번호를 꺼내 짝짓는다.
  const lastHeldSteer = visible
    .map(({ turn }) => steerMessageIdOf(turn))
    .filter((id) => id !== null && heldSteerIds.has(id))
    .at(-1);
  const heldSteerOf = (turn: Turn): HeldSteerControl | undefined => {
    const messageId = steerMessageIdOf(turn);
    const pendingId =
      messageId === null ? undefined : heldSteerIds.get(messageId);
    if (pendingId === undefined || !queued) return undefined;
    return {
      pendingId,
      busy: queued.busy,
      onCancel: queued.onCancel,
      onRelease: messageId === lastHeldSteer ? queued.steerRelease : undefined,
    };
  };
  const pendingLabel = pendingAnswerLabel(visible.map(({ turn }) => turn));
  const lastVisible = visible.at(-1)?.turn;
  // 맡긴 질문은 맡긴 일 줄에서 상태를 보인다. steer 말풍선도 다시 시도할 질문에서 뺀다.
  const hasNoAnswer =
    lastVisible?.role === "USER" &&
    !isSteerTurn(lastVisible) &&
    !lastVisible.delegatedTo &&
    lastVisible.id !== openedQuestionId &&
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
  const tailVersion = `${tail.map((turn) => `${turn.id}:${turn.content.length}:${turn.runWrites?.length ?? 0}`).join("|")}:${sending}:${activity?.items.length}:${turnError}:${capturesVersion}:${usesVersion}:${outgoing?.items.map((item) => `${item.key}:${item.status}`).join("|")}:${liveDelegations.map((line) => `${line.executionId}:${line.status}`).join("|")}:${liveImages.length}:${queuedItems.map((item) => item.id).join(",")}`;
  const pendingImages = unboundLiveImages(liveImages, turns);
  const hasLiveActivity = activity !== null && activity.items.length > 0;
  // 답이 아직 없으면 기다림 점이나 진행 중 블록이 비서 줄 하나에 들어온다. 답이 흘러나오면 그 답의 줄이 블록을 받는다.
  const pendingActivity = !streamedAnswer && hasLiveActivity;
  const waiting = !streamedAnswer && sending && !hasLiveActivity;
  const hasLooseCards = looseCards?.some(Boolean) ?? false;
  // 줄마다 부탁 상자의 어디인지 정한다. 줄은 상자로 감싸지 않고 순서대로 두어, 상자가 바뀌어도 카드가 새로 만들어지지 않는다.
  const boxes = requestBoxes({
    visible,
    sending,
    gapAfter,
    outgoing: Boolean(outgoing),
    tail: pendingActivity || waiting || hasLooseCards || Boolean(turnError),
    queued: queuedItems,
  });
  const liveCharacter = useLiveAvatar(liveAvatar);
  const waitingIndicator = (
    <WaitingIndicator assistantName={assistantName} avatar={liveCharacter} />
  );
  const liveActivityBlock = activity ? (
    <ActivityBlock
      mode="live"
      avatar={liveCharacter}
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
    cardsVersion,
    waitingVersion,
    tasksVersion,
    placeVersion: movedVersion,
    turns,
    paging,
    jumpTarget,
    takeJumpAsk: cards.takeJumpAsk,
    onVersionChange,
  });
  // 답장 상자를 누르면 원래 메시지로 간다(스펙 chat-reference REQ6). 받지 않은 원문은 주변을 받아 연다(chat-paging REQ4).
  const jumpTo = useStableHandler((messageId: number, card?: ReplyQuote) => {
    cards.setJumpAsk(card ?? null);
    void paging.moveTo({ messageId });
  });
  return (
    <div className="relative min-h-0 flex-1">
      <div
        ref={scrollRef}
        data-testid="message-scroll"
        // 대화를 옮기는 동안 앞 대화의 목록이 남아 있어도 카드 찾기(`scrollToFlowTodo`)가 이 대화의 목록만 보게 한다.
        data-conversation-id={conversationId ?? undefined}
        onScroll={(event) => anchors.onScroll(event.currentTarget)}
        // relative 가 없으면 안쪽의 sr-only(absolute) 기준 상자가 스크롤 상자 바깥이 되어 바깥 main 의 스크롤 높이를 늘린다.
        // 위의 비서와 아래의 입력창이 떠서 가리는 만큼 안쪽 여백으로 비운다. 카드로 가는 스크롤도 같은 만큼 비켜 멈춘다.
        // 안쪽 줄 하나가 폭을 넘어도 목록 전체가 가로로 밀리지 않게 막는다. 코드 블록과 표는 자기 상자 안에서 가로로 움직인다.
        className="relative h-full overflow-x-clip overflow-y-auto scroll-pt-(--presence-inset,0px) scroll-pb-(--composer-inset,10rem) px-1 pt-[calc(0.75rem+var(--presence-inset,0px))] pb-[calc(0.75rem+var(--composer-inset,10rem))]"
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
            queuedItems.length === 0 &&
            // 답이 아직 없는 대화에도 대화 맨 아래 카드(다른 대화 줄, 할 일 제안)는 보인다(chat-flow-only spec REQ3).
            !hasLooseCards ? (
            <p className="py-8 text-center text-sm text-muted-foreground">
              무엇이든 물어보세요.
            </p>
          ) : (
            <ol className="flex flex-col [&>li:not([data-request-box])]:my-3">
              <PageTop paging={paging} />
              {gapAfter.get(-1)?.map((gap) => (
                <PageGap key={gap.after} {...gap} paging={paging} />
              ))}
              {/* 끼어든 옮긴 줄과 알림 줄은 마지막 답 판정에서 뺀다. 그 뒤에 와도 답하기가 남는다 */}
              {visible.map(({ turn, userVersion, answerVersion }, index) => {
                const pendingAssistant = isPendingAnswer(turn);
                const isLastRegular = lastRegularId === turn.id;
                return (
                  <Fragment key={turn.id}>
                    <RequestBoxPart place={boxes.lines[index]}>
                      <MessageBubble
                        turn={turn}
                        continued={visible[index]?.continued}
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
                        {...cards.rowProps(turn, isLastRegular, answerVersion)}
                        onOpenArtifact={openArtifact}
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
                        heldSteer={heldSteerOf(turn)}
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
                        waitingFallback={
                          pendingAssistant && sending && !hasLiveActivity
                            ? waitingIndicator
                            : undefined
                        }
                      />
                      {turn.role === "ASSISTANT"
                        ? renderTasks?.(
                            pendingAssistant
                              ? liveExecutionId
                              : turn.executionId,
                          )
                        : renderQuestionTasks?.(turn.id)}
                      {renderMovedTasks?.(turn.id)}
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
                    </RequestBoxPart>
                    {gapAfter.get(index)?.map((gap) => (
                      <PageGap key={gap.after} {...gap} paging={paging} />
                    ))}
                  </Fragment>
                );
              })}
              {outgoing && boxes.outgoing ? (
                <RequestBoxPart place={boxes.outgoing}>
                  <OutgoingMessageView message={outgoing} />
                </RequestBoxPart>
              ) : null}
              {boxes.tail ? (
                <RequestBoxPart place={boxes.tail}>
                  {pendingActivity || waiting ? (
                    <AssistantRow
                      data-testid="pending-assistant"
                      room={room}
                      continued={waitingContinues(visible, activity)}
                      agent={answerAgentOf({}, pendingLabel)}
                      className="animate-message-assistant"
                    >
                      {pendingActivity ? liveActivityBlock : waitingIndicator}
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
                  {hasLooseCards ? <li>{looseCards}</li> : null}
                  {turnError ? <TurnErrorRow message={turnError} /> : null}
                </RequestBoxPart>
              ) : null}
              {queued && boxes.queued ? (
                <RequestBoxPart place={boxes.queued}>
                  <QueuedBubbles
                    {...queued}
                    items={queuedItems}
                    quotes={cards.queuedQuotes}
                    conversationId={conversationId}
                    onJump={jumpTo}
                    readMarkerId={marker?.kind === "queued" ? marker.id : null}
                  />
                </RequestBoxPart>
              ) : null}
            </ol>
          )}
        </div>
      </div>
      {paging.openFailed ? (
        <p
          role="status"
          className="absolute bottom-[calc(4rem+var(--composer-inset,10rem))] left-1/2 z-10 -translate-x-1/2 rounded-md bg-accent px-3 py-1.5 text-xs"
        >
          원래 메시지를 불러오지 못했어요
        </p>
      ) : null}
      <JumpToLatest
        hasNewMessage={anchors.hasNewMessage}
        awayFromLatest={anchors.awayFromLatest}
        onClick={anchors.scrollToBottom}
      />
    </div>
  );
}
