"use client";

import { useReplyTarget } from "./use-reply-target";
import { Composer } from "./composer";
import { ConversationHeader } from "./conversation-header";
import { StartScreenHeader, StarterPrompts } from "./start-screen";
import { PendingQueueView } from "./pending-queue";
import { queuedListProps } from "./queued-list-props";
import { MessageList } from "./message-list";
import { ActivityPanel } from "./activity/activity-panel";
import { ArtifactPanel } from "./artifact/artifact-panel";
import { Notice } from "@/components/ui/notice";
import { ConversationNotFound } from "./conversation-not-found";
import { RoomTopBar, useRoomChrome } from "./live-line";
import { cn } from "cn";
import { assistantNameOf, primaryCode } from "@/lib/agent";
import { useJellyFace } from "./use-jelly-face";
import { useChatPlaceEntry } from "./use-chat-place-entry";
import { useConversationTodo } from "./use-conversation-todo";
import { ResultTodosProvider } from "./result-todos";
import { resumeBriefing } from "@/lib/briefing-resume";
import type { Props } from "./conversation-session-view-types";

export function ConversationSessionView({
  notFound,
  messagesLoading,
  turns,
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
  cancelPendingMessage,
  releasePendingMessages,
  regenerate,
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
  const readOnly = currentConversation?.writable === false;
  const room = currentConversation?.purpose === "ROOM";
  const assistantName = assistantNameOf(agents);
  // 이력을 읽기 전에는 입력창을 숨겨 시작 화면의 가운데로 옮겨 가며 흔들리지 않게 한다(rule-69).
  const settling = conversationId !== null && messagesLoading;
  const changeVersion = (slotId: number, index: number) =>
    setSelectedVersions((previous) => ({ ...previous, [slotId]: index }));
  const { queued, boxRelease } = queuedListProps({
    pending,
    busy: pendingBusy,
    readOnly,
    onCancel: (pendingId) => void cancelPendingMessage(pendingId),
    onRelease: () => void releasePendingMessages(),
  });
  const todo = useConversationTodo({
    conversationId,
    refreshKey: approvalRefresh,
    setPanelTarget,
    submit: (text) => void submit([], text),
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
  });
  // 「할 일」 화면의 「대화에서 보기」 는 메시지와 카드를 처음 읽은 뒤 그 답과 카드로 간다.
  useChatPlaceEntry({ ready: !messagesLoading && todo.tasksReady, paging });
  const face = useJellyFace({ currentAgent, room, sending, activity, todo });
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
  if (notFound) {
    return <ConversationNotFound />;
  }
  // 입력창은 첫 메시지 전후로 같은 자리에 하나만 둔다. 부모가 바뀌면 입력창이 새로 만들어져 올린 사진이 지워지므로, 앞뒤 형제만 조건부로 그리고 가운데에서 아래로 옮기는 것은 감싸는 요소의 클래스로만 한다.
  return (
    <section className={cn("relative flex h-full min-h-0 min-w-0", inset)}>
      {startScreen ? null : <h1 className="sr-only">대화</h1>}
      {/* 띄운 머리 줄의 위치 기준이다. 넓은 화면에서 옆 패널을 열어도 대화 열 위에만 떠 패널을 덮지 않는다. */}
      <div className="relative flex min-h-0 min-w-0 flex-1 flex-col">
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
        {startScreen ? null : (
          <ResultTodosProvider value={todo.resultTodos}>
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
              onRegenerate={
                readOnly
                  ? undefined
                  : () => {
                      void regenerate();
                    }
              }
              onRetry={
                readOnly
                  ? undefined
                  : () => {
                      void regenerate();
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
                  : (text, replyMessageId) => {
                      void answerCard(text, replyMessageId);
                    }
              }
              onReply={readOnly ? undefined : setReplyTo}
              // 아침 브리핑의 멈춘 일 줄은 기본 대화에서만 이어 한다. 다시 시킨 글은 응답의 대기 줄로 대기 말풍선이 된다.
              onResume={
                room && !readOnly
                  ? (messageId, itemId) =>
                      pending.adopt(
                        () => resumeBriefing(messageId, itemId),
                        (data) => data.queue,
                      )
                  : undefined
              }
            />
          </ResultTodosProvider>
        )}
        <div
          className={cn(
            startScreen
              ? "flex min-h-0 flex-1 flex-col overflow-y-auto"
              : "shrink-0",
            settling && "hidden",
          )}
        >
          {startScreen ? (
            <StartScreenHeader
              displayName={displayName}
              agents={agents}
              loading={agentsLoading}
              agentsError={agentsError}
              onRetryAgents={onRetryAgents}
            />
          ) : null}
          {error || observing?.sentHere ? (
            <div className="px-1">
              <div className="mx-auto w-full max-w-3xl">
                {error ? (
                  <Notice variant="error" className="mb-2">
                    {error}
                  </Notice>
                ) : null}
                {/* 다른 창이 보낸 turn 을 보는 중이면 안내 없이 기다리는 표시만 보인다(사용자 결정 2026-12-03). */}
                {observing?.sentHere ? (
                  <p
                    data-testid="observing-notice"
                    className="mb-2 text-xs text-muted-foreground"
                  >
                    응답 연결이 끊겨 답을 기다리고 있어요. 답이 완성되면 여기에
                    나타나요.
                  </p>
                ) : null}
              </div>
            </div>
          ) : null}

          {/* steer 글만 그린다. 읽기 전용 대화의 대기 글은 보이고 취소할 수 있게 두고, 보내기는 서버가 거절하므로 그리지 않는다. */}
          <PendingQueueView
            queue={pending.queue}
            onCancel={queued.onCancel}
            onRelease={boxRelease}
            busy={pendingBusy}
          />
          {readOnly ? (
            <>
              <Notice className="mx-auto mb-2 w-full max-w-3xl">
                이 대화에 메시지를 보낼 수 없어요.
              </Notice>
            </>
          ) : (
            <>
              <Composer
                value={draft}
                onChange={setDraft}
                onSend={async (attachmentIds, text, attachments, reply) => {
                  const sent = await submit(
                    attachmentIds,
                    text,
                    attachments,
                    reply,
                  );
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
                canQueue={conversationId !== null && replyTo === null}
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
              {unknownSkill ? (
                <Notice
                  variant="error"
                  data-testid="skill-command-notice"
                  role="alert"
                  className="mx-auto mt-2 w-full max-w-3xl"
                >
                  /{unknownSkill} 스킬이 이 에이전트에 없어요
                </Notice>
              ) : null}
            </>
          )}
          {startScreen ? (
            <StarterPrompts
              prompts={starters.prompts}
              pending={starters.pending}
              disabled={sending || composerBlocking}
              onPrompt={(text) => {
                void send([], text);
              }}
            />
          ) : null}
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
    </section>
  );
}
