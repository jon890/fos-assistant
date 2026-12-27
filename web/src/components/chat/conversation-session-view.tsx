"use client";

import { useReplyTarget } from "./use-reply-target";
import { queueableReply } from "@/lib/reply";
import { Composer } from "./composer";
import { ConversationHeader } from "./conversation-header";
import { StartScreenHeader, StarterPrompts } from "./start-screen";
import { queuedListProps } from "./queued-list-props";
import { MessageList } from "./message-list";
import { ActivityPanel } from "./activity/activity-panel";
import { ArtifactPanel } from "./artifact/artifact-panel";
import { Notice } from "@/components/ui/notice";
import { SHARED_QUOTA_EXHAUSTED_MESSAGE } from "@/components/error-message";
import { ConnectSubscription } from "./connect-subscription";
import { ConversationNotFound } from "./conversation-not-found";
import { RoomTopBar, useRoomChrome } from "./live-line";
import { cn } from "cn";
import { useSideSlot } from "@/components/browser/use-side-slot";
import { assistantNameOf, primaryCode } from "@/lib/agent";
import { useAssistantFace } from "./use-assistant-face";
import { useComposerInset } from "./use-composer-inset";
import { useRunWrites } from "./use-run-writes";
import { useChatPlaceEntry } from "./use-chat-place-entry";
import { useApprovalRetry, useRetryEntry } from "./use-approval-retry";
import { useConversationTodo } from "./use-conversation-todo";
import {
  AnswerRowContexts,
  useFollowUpStarted,
  useResumeBriefing,
} from "./briefing-resume";
import type { Props } from "./conversation-session-view-types";

export function ConversationSessionView({
  notFound,
  messagesLoading,
  turns: savedTurns,
  sending,
  activity,
  liveExpanded,
  liveExpandedRef,
  setLiveExpanded,
  expandedOnDone,
  turnError,
  setPanelTarget,
  selectedVersions,
  setSelectedVersions,
  deliveryRetrying,
  memoryCaptures,
  memoryUses,
  displayName,
  error,
  observing,
  approvalRefresh,
  taskPulse,
  pending,
  pendingBusy,
  draft,
  outgoing,
  setOutgoing,
  setDraft,
  executionId,
  liveDelegations,
  liveImages,
  stopRequested,
  setComposerBlocking,
  replace,
  unknownSkill,
  composerBlocking,
  panelTarget,
  conversationId,
  currentConversation,
  agents,
  agentCode,
  answerAgent,
  agentsLoading,
  agentsError,
  onRetryAgents,
  ensureConversation,
  submit,
  answerCard,
  followServerTurn,
  cancelPendingMessage,
  releasePendingMessages,
  steerPendingNow,
  retryQuestion,
  retryDeliveryTurn,
  stop,
  send,
  agentLocked,
  agentMissing,
  currentAgent,
  agentPending,
  startScreen: emptyStart,
  skillCommandsEnabled,
  skillNames,
  skillDescriptions,
  starters,
  paging,
  jumpTarget,
}: Props) {
  const { replyTo, replyRef, setReplyTo } = useReplyTarget();
  const { turns, retry: retryRunWrites } = useRunWrites(savedTurns);
  const readOnly = currentConversation?.writable === false;
  const room = currentConversation?.purpose === "ROOM";
  const assistantName = assistantNameOf(agents);
  // 이력을 읽기 전에는 새 대화인지 몰라 입력창을 숨긴다. 자리는 그대로 두어 읽은 뒤 대화가 밀리지 않는다(rule-61).
  const settling = conversationId !== null && messagesLoading;
  const changeVersion = (slotId: number, index: number) =>
    setSelectedVersions((previous) => ({ ...previous, [slotId]: index }));
  const queued = queuedListProps({
    pending,
    busy: pendingBusy,
    readOnly,
    running: sending,
    onCancel: (pendingId) => void cancelPendingMessage(pendingId, setReplyTo),
    onRelease: () => void releasePendingMessages(),
    onSteerNow: (pendingId) => void steerPendingNow(pendingId),
  });
  // 실행하지 못한 승인의 「다시 시도」 다. 대화 카드와 보드에서 들어온 주소(`useRetryEntry`)가 같은 동작을 쓴다.
  const approvalRetry = useApprovalRetry({
    conversationId,
    refreshKey: approvalRefresh,
    reloadPending: pending.reload,
    followServerTurn,
  });
  const todo = useConversationTodo({
    conversationId,
    refreshKey: approvalRefresh,
    setPanelTarget,
    // 넘기기 카드의 단추가 만든 이어 가기 글이다. 비서에게는 그대로 보내고 말풍선만 그리지 않는다
    submit: (text, originExecutionId) =>
      void submit([], text, undefined, undefined, undefined, {
        card: true,
        originExecutionId,
      }),
    turns,
    selectedVersions,
    sending,
    activity,
    conversation: currentConversation,
    taskRefresh: `${taskPulse}:${sending}:${turns.length}:${liveDelegations.map((line) => `${line.executionId}:${line.status}`).join(",")}`,
    setDraft,
    liveExecutionId: executionId,
    paging,
    messagesLoading,
    onRetryDelivery: readOnly ? undefined : (id) => void retryDeliveryTurn(id),
    deliveryRetrying: deliveryRetrying || sending,
    approvalRetry: readOnly ? null : approvalRetry,
    setReplyTo,
  });
  // 「할 일」 화면의 「대화에서 보기」 는 메시지와 카드를 처음 읽은 뒤 그 답과 카드로 간다.
  useChatPlaceEntry({
    ready: !messagesLoading && todo.tasksReady,
    paging,
  });
  const retryError = useRetryEntry({
    conversationId,
    room,
    writable: !readOnly,
    ready: !messagesLoading && todo.tasksReady,
    retry: approvalRetry,
  });
  // 작업 과정과 결과물 패널은 넘겨받은 화면과 옆 자리를 함께 쓴다.
  useSideSlot(panelTarget !== null, () => setPanelTarget(null), panelTarget);
  const face = useAssistantFace({
    currentAgent,
    room,
    sending,
    activity,
    todo,
  });
  const resume = useResumeBriefing(room && !readOnly, pending, paging);
  const startedInChat = useFollowUpStarted(
    conversationId,
    pending.reload,
    followServerTurn,
  );
  // 빈 기본 대화라도 대화 맨 아래에 볼 카드(다른 대화 줄, 할 일 제안)가 있으면 시작 화면 대신 대화 흐름을 그린다(chat-flow-only spec REQ3).
  const startScreen = emptyStart && !todo.messageCards.looseCards.some(Boolean);
  const { line, header, inset } = useRoomChrome({
    notFound,
    settling,
    startScreen,
    room,
    todo,
    live: face.live !== null,
    activity,
    conversationId,
  });
  const { columnRef, composerRef } = useComposerInset();
  if (notFound) {
    return <ConversationNotFound />;
  }
  // 입력창은 첫 메시지 전후로 늘 대화 열 아래에 하나만 띄운다(ui-redesign 스펙 REQ7, DECISION13). 부모가 바뀌면 입력창이 새로 만들어져 올린 사진이 지워지므로, 앞뒤 형제만 조건부로 그린다.
  return (
    <section
      data-chat-root=""
      className={cn("relative flex h-full min-h-0 min-w-0", inset)}
    >
      {startScreen ? null : <h1 className="sr-only">대화</h1>}
      {/* 띄운 머리 줄의 위치 기준이다. 넓은 화면에서 옆 패널을 열어도 대화 열 위에만 떠 패널을 덮지 않는다. */}
      <div
        ref={columnRef}
        className={cn(
          "relative flex min-h-0 min-w-0 flex-1 flex-col",
          // 비서를 띄우지 않는 대화는 머리 줄이 흐름 안에 있어 넓은 화면의 메뉴 자리를 비운다.
          inset === null && "pt-(--menu-top)",
        )}
      >
        {/* 비어 있는 기본 대화도 머리 줄을 둔다. 휴대폰과 목적을 모를 때는 숨기고 기본 대화면 위 막대가 같은 줄과 단추를 보인다. */}
        {(!startScreen || room) && (
          <ConversationHeader
            answerAgent={answerAgent}
            agentLocked={agentLocked}
            agentMissing={agentMissing}
            agentName={agentPending ? null : currentAgent?.name}
            progress={todo.progress}
            hideOnMobile={room || currentConversation === undefined}
            {...header}
            assistantName={assistantName}
            face={face.look ?? undefined}
          />
        )}
        {room ? <RoomTopBar line={line} /> : null}
        {startScreen ? (
          // 캐릭터와 인사, 추천 질문은 입력창이 가리지 않는 자리의 가운데에 둔다. 메뉴가 뜬 자리와 입력창 자리는 안쪽 여백으로 비운다.
          <div className="-mx-1 flex min-h-0 flex-1 flex-col overflow-y-auto px-1 pt-[calc(var(--menu-top)+0.5rem)] pb-[calc(var(--composer-inset,10rem)+0.5rem)]">
            <StartScreenHeader
              displayName={displayName}
              agents={agents}
              loading={agentsLoading}
              agentsError={agentsError}
              onRetryAgents={onRetryAgents}
            />
            <StarterPrompts
              prompts={starters.prompts}
              pending={starters.pending}
              disabled={sending || composerBlocking}
              onPrompt={(text) => {
                // 추천 질문은 사용자가 쓴 글이 아니라 단추가 넣은 글로 표시한다
                void send([], text, undefined, undefined, undefined, {
                  button: true,
                });
              }}
            />
          </div>
        ) : (
          <AnswerRowContexts
            todos={todo.resultTodos}
            resume={resume}
            startedInChat={startedInChat}
            setDraft={readOnly ? null : setDraft}
            retryRunWrites={retryRunWrites}
            conversationId={conversationId}
            onOpenPlace={(messageId) => void paging.moveTo({ messageId })}
          >
            <MessageList
              {...todo.messageCards}
              paging={paging}
              jumpTarget={jumpTarget}
              queued={queued}
              turns={turns}
              liveDelegations={liveDelegations}
              liveImages={liveImages}
              liveExecutionId={executionId}
              outgoing={outgoing}
              loading={messagesLoading}
              sending={sending}
              activity={activity}
              conversationId={conversationId}
              liveExpanded={liveExpanded}
              onLiveExpandedChange={(value) => {
                liveExpandedRef.current = value;
                setLiveExpanded(value);
              }}
              expandedOnDone={expandedOnDone}
              turnError={turnError}
              onOpenSaved={(executionId) =>
                setPanelTarget({
                  kind: "activity",
                  target: { mode: "saved", executionId },
                })
              }
              onOpenLive={() => {
                if (activity)
                  setPanelTarget({
                    kind: "activity",
                    target: { mode: "live", state: activity },
                  });
              }}
              onOpenArtifact={(messageId, path, name) =>
                setPanelTarget({ kind: "artifact", messageId, path, name })
              }
              // 목록과 칩은 같은 지원 여부를 쓴다. 에이전트 행을 모르면 둘 다 보이지 않는다.
              skillCommandChips={skillCommandsEnabled}
              assistantName={currentAgent?.primary ? assistantName : null}
              liveAvatar={face.liveAvatar}
              selectedVersions={selectedVersions}
              onVersionChange={changeVersion}
              onRetry={
                readOnly
                  ? undefined
                  : () => {
                      void retryQuestion();
                    }
              }
              onRetryDelivery={
                readOnly
                  ? undefined
                  : (deliveryId) => {
                      void retryDeliveryTurn(deliveryId);
                    }
              }
              // 다른 turn 이 도는 동안에는 보내도 서버가 막으므로 단추도 막는다.
              deliveryRetrying={deliveryRetrying || sending}
              memoryCaptures={memoryCaptures.captures}
              onMemoryCapturesChanged={(removedId) => {
                // 기억 기록을 되돌리거나 고치거나 받아들이면 참고한 기억도 바뀐다
                memoryCaptures.changed(removedId);
                memoryUses.reload();
              }}
              memoryUses={memoryUses.uses}
              // 질문 카드는 답이 오는 중에도 보인다. 그때 고른 답은 입력창의 보내기와 같이 대기 메시지로 들어간다.
              // 지난 카드의 답은 그 카드가 든 답을 가리킨다(open-ask-cards 설계).
              onAnswer={
                readOnly
                  ? undefined
                  : (text, replyMessageId, askMessageId) => {
                      void answerCard(text, replyMessageId, askMessageId);
                    }
              }
              onReply={readOnly ? undefined : setReplyTo}
            />
          </AnswerRowContexts>
        )}
        {/* 대화 위에 떠 있는 입력창 묶음이다. 알림과 띠는 불투명한 면이라 지나가는 글과 겹쳐 보이지 않고, 빈 자리는 누르기를 대화로 통과시킨다. */}
        <div
          ref={composerRef}
          data-testid="composer-dock"
          className={cn(
            "pointer-events-none absolute inset-x-0 bottom-0 z-20 pb-(--menu-bottom) *:pointer-events-auto md:pb-5",
            settling && "invisible",
          )}
        >
          {error || retryError || observing?.sentHere ? (
            <div className="px-1">
              <div className="mx-auto w-full max-w-3xl">
                {error || retryError ? (
                  <Notice variant="error" className="mb-2">
                    {error ?? retryError}
                    {error === SHARED_QUOTA_EXHAUSTED_MESSAGE ? (
                      <ConnectSubscription />
                    ) : null}
                  </Notice>
                ) : null}
                {/* 다른 창이 보낸 turn 을 보는 중이면 안내 없이 기다리는 표시만 보인다(사용자 결정 2026-12-03). */}
                {observing?.sentHere ? (
                  <p
                    data-testid="observing-notice"
                    className="mb-2 rounded-lg border border-border bg-popover px-3 py-1.5 text-xs text-muted-foreground"
                  >
                    응답 연결이 끊겨 답을 기다리고 있어요. 답이 완성되면 여기에
                    나타나요.
                  </p>
                ) : null}
              </div>
            </div>
          ) : null}

          {startScreen ? null : todo.strip}
          {readOnly ? (
            <Notice className="mx-auto mb-2 w-full max-w-3xl">
              이 대화에 메시지를 보낼 수 없어요.
            </Notice>
          ) : (
            <>
              {unknownSkill ? (
                <Notice
                  variant="error"
                  data-testid="skill-command-notice"
                  role="alert"
                  className="mx-auto mb-2 w-full max-w-3xl"
                >
                  /{unknownSkill} 스킬이 이 에이전트에 없어요
                </Notice>
              ) : null}
              <Composer
                value={draft}
                onChange={setDraft}
                onSend={async (...args) => {
                  const sent = await submit(...args);
                  const reply = args[3];
                  // 받아들여지지 않았으면 그사이 새로 집은 것이 없을 때만 칩을 되돌린다(스펙 chat-reference REQ9).
                  if (!sent && reply && replyRef.current === null)
                    setReplyTo(reply);
                  return sent;
                }}
                reply={
                  replyTo
                    ? { target: replyTo, onClear: () => setReplyTo(null) }
                    : undefined
                }
                onOutgoingChange={setOutgoing}
                // 새 대화는 기본 비서와만 시작한다. 비서가 없으면 보내지 못한다(스펙 assistant-hub REQ4).
                disabled={conversationId === null && primaryCode(agents) === ""}
                conversationId={conversationId}
                agentCode={agentMissing ? "" : agentCode}
                acceptsAttachments={currentAgent?.acceptsAttachments ?? false}
                ensureConversation={ensureConversation}
                running={sending}
                // 첫 송신 전에 빈 대화 식별자를 확보한다. 답이 도는 동안에는 대기 메시지를 받는다.
                canQueue={conversationId !== null && queueableReply(replyTo)}
                canStop={executionId !== null && !stopRequested}
                onStop={() => {
                  void stop();
                }}
                skillNames={skillNames}
                skillDescriptions={skillDescriptions}
                onBlockingChange={setComposerBlocking}
                modelChoiceUnknown={
                  conversationId !== null && currentConversation === undefined
                }
                modelSelectionMode={
                  currentConversation?.modelSelectionMode ?? null
                }
                modelTier={currentConversation?.modelTier ?? null}
                // 저장 응답으로 그 줄만 바꾼다. 목록을 다시 읽으면 먼저 나간 읽기가 늦게 와 저장한 줄을 저장 전의 줄로 되돌릴 수 있다.
                onModelChoiceSaved={replace}
              />
            </>
          )}
        </div>
      </div>
      {panelTarget?.kind === "activity" ? (
        <ActivityPanel
          target={
            panelTarget.target.mode === "live" && activity
              ? { mode: "live", state: activity }
              : panelTarget.target
          }
          onClose={() => setPanelTarget(null)}
        />
      ) : null}
      {panelTarget?.kind === "artifact" && conversationId !== null ? (
        <ArtifactPanel
          key={panelTarget.path}
          conversationId={conversationId}
          path={panelTarget.path}
          name={panelTarget.name}
          onClose={() => setPanelTarget(null)}
        />
      ) : null}
      {/* 카드는 여기서 그려 답 아래나 맡긴 일 카드의 자리에 보인다. 조건 없이 두어 자리가 바뀌어도 넣던 값이 남는다 */}
      {todo.dockedLogins}
    </section>
  );
}
