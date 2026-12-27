"use client";

import { memo } from "react";
import { cn } from "cn";
import { revealedTime } from "./variants";
import { ArtifactList, AttachmentGallery } from "./message-media";
import type { AgentIdentity } from "@/components/agent/agent-badge";
import { AssistantRow } from "./assistant-row";

export { AssistantRow };
import { AnswerBody } from "./answer-body";
import { formatWhen } from "@/lib/format";
import { GeneratedImages } from "./artifact/generated-images";
import { withLiveImages } from "./artifact/live-images";
import { PutFiles } from "./artifact/put-files";
import { ActivityBlock } from "./activity/activity-block";
import { MessageActions } from "./message-actions";
import type { VersionSlot } from "@/lib/message-versions";
import { DelegationLines } from "./delegation-lines";
import { DeliveryRetry } from "./delivery-retry";
import { SystemMessage } from "./system-message";
import { RunWritesList } from "./run-writes";
import { ResultMessage } from "./result-message";
import { roomResultOf } from "@/lib/room";
import { isCardOnly } from "./queued-bubbles";
import { UserMessageRow } from "./user-message-bubbles";
import type { HeldSteerControl } from "./steer-status";
import type { DelegationLine } from "@/lib/delegation";
export type {
  MessageArtifact,
  MessageAttachment,
  MessageDelivery,
  Turn,
} from "./message-types";
import type { Turn } from "./message-types";
import { replyTargetOf, type ReplyTarget } from "@/lib/reply";
import { useReplyMenu } from "./reply-menu";
import type { MemoryUse } from "@/lib/memory-use-api";
import { sameRowProps } from "./row-memo";
import type { ReplyQuote } from "./ask-replies";

/**
 * 메시지 한 줄이다. 긴 대화에서 답을 받는 동안 목록이 자주 다시 그려지므로, 넘겨받은 값이 그대로면 이 줄은 다시 그리지 않는다.
 * 비교 방법은 `sameRowProps` 가 갖는다. 함수 값은 목록이 같은 참조로 넘긴다.
 */
export const MessageBubble = memo(MessageBubbleRow, sameRowProps);

function MessageBubbleRow({
  turn,
  conversationId,
  onOpenSaved,
  initialActivityExpanded,
  latest,
  streaming,
  userVersion,
  answerVersion,
  onVersionChange,
  onAnswer,
  answerReplyTo = null,
  askReplies,
  askOpenUntil,
  replyQuote,
  bubbleQuotes,
  onOpenArtifact,
  skillCommandChip = false,
  liveActivity,
  liveImages = [],
  answerFooter,
  memoryUses,
  onRetryDelivery,
  deliveryRetrying = false,
  delegations = [],
  answerAgent,
  room = false,
  onReply,
  onJump,
  readMarker = false,
  heldSteer,
  continued = false,
}: {
  turn: Turn;
  conversationId: string | null;
  onOpenSaved(executionId: number): void;
  initialActivityExpanded: boolean;
  latest: boolean;
  streaming: boolean;
  userVersion?: VersionSlot;
  answerVersion?: VersionSlot;
  onVersionChange?(slotId: number, index: number): void;
  /** 선택 카드 값이다(`useListAskCards`). 답할 수 있을 때만 `onAnswer` 를 주고 `answerReplyTo`(지난 카드면 이 답 번호), 이 답 번호와 부른다 */
  onAnswer?(
    text: string,
    replyTo: number | null,
    askMessageId: number | null,
  ): void;
  answerReplyTo?: number | null;
  askReplies?: string[];
  askOpenUntil?: number | null;
  replyQuote?: ReplyQuote;
  bubbleQuotes?: (ReplyQuote | null)[];
  /** 답 아래 결과물 줄을 누르면 옆 패널에 그 파일을 연다 */
  onOpenArtifact?(messageId: Turn["id"], path: string, name: string): void;
  /** 사용자 메시지가 스킬 커맨드로 시작하면 그 이름을 칩으로 앞에 그린다 */
  skillCommandChip?: boolean;
  /** 답이 흘러나오는 동안의 진행 중 작업 과정이다. 저장된 블록과 같은 자리에 그린다 */
  liveActivity?: React.ReactNode;
  /** 답이 흘러나오는 동안 받은, 아직 답에 묶이지 않은 그림 경로다 */
  liveImages?: string[];
  answerFooter?: React.ReactNode;
  /** 이 답의 실행이 본문을 받은 기억이다. 저장된 작업 과정을 펼쳤을 때만 보인다 */
  memoryUses?: MemoryUse[];
  /** 실패하거나 중지한 결과 전달의 「결과 다시 전달」 을 누르면 그 묶음 번호로 부른다 */
  onRetryDelivery?(deliveryId: number): void;
  /** 다시 전달을 보내는 중이면 단추를 막는다 */
  deliveryRetrying?: boolean;
  /** 이 답의 turn 이 바로 맡긴 위임이다. 이력의 줄과 사건으로 받은 줄을 합친 값이다 */
  delegations?: DelegationLine[];
  /** 이 답을 쓴 에이전트가 대화의 에이전트가 아니면 그 에이전트다. `@` 로 맡긴 답이 그렇다 */
  answerAgent?: AgentIdentity;
  /** 기본 대화의 답이다. 기본 비서의 답이면 이름을 그리지 않는다 */
  room?: boolean;
  /** 메시지나 그 안의 사진, 그림을 집는다. 저장된 사용자 메시지와 답에만 준다(스펙 chat-reference REQ1) */
  onReply?(target: ReplyTarget): void;
  /** 보낸 답장 상자를 누르면 원래 메시지로 간다(스펙 chat-reference REQ6). 카드의 답이면 그 카드로 간다 */
  onJump?(messageId: number, card?: ReplyQuote): void;
  /** 비서가 읽은 내 말 가운데 가장 최근 것이라 마지막 말풍선 아래에 "읽음" 을 둔다(instant-bubble 스펙 REQ2) */
  readMarker?: boolean;
  /** 멈춘 줄에 남은 steer 말풍선 글이면 그 취소와 보내기다(mid-turn-message 설계 「화면(화면 PR)」) */
  heldSteer?: HeldSteerControl;
  /** 앞 답을 이어 간 답이다(`VisibleTurn.continued`). 이름표와 머리 줄 없이 앞 답에 붙여 그린다 */
  continued?: boolean;
}) {
  const user = turn.role === "USER";
  const sentAt = turn.createdAt ? formatWhen(turn.createdAt) : null;
  const attachments = turn.attachments ?? [];
  // 저장되기 전의 줄은 임시 문자열 id 를 갖는다. 등장 움직임은 그 줄에만 줘서, 대화를 열 때와 답이 저장될 때 다시 움직이지 않게 한다.
  const unsaved = typeof turn.id === "string";
  const pick = (choice?: { attachmentId?: number; imagePath?: string }) => {
    const target = replyTargetOf(turn, choice);
    if (target && onReply) onReply(target);
  };
  // `[SILENT]` 를 비운 답이다. 답 자리에 한 일 목록만 보이고, 복사하거나 답장할 글이 없다.
  const writesOnly = turn.runWrites !== undefined && turn.content === "";
  const canReply =
    onReply !== undefined && !writesOnly && replyTargetOf(turn) !== null;
  const replyMenu = useReplyMenu({
    onReply: canReply && !streaming ? () => pick() : undefined,
    copyText: turn.content,
  });

  const result = turn.role === "SYSTEM" ? roomResultOf(turn.content) : null;
  if (result !== null) {
    return (
      <ResultMessage
        turn={turn}
        result={result}
        onReply={canReply ? () => pick() : undefined}
      />
    );
  }

  if (turn.role === "SYSTEM") {
    return (
      <SystemMessage
        turn={turn}
        onRetryDelivery={onRetryDelivery}
        deliveryRetrying={deliveryRetrying}
        onReply={canReply ? () => pick() : undefined}
      />
    );
  }

  if (user) {
    if (isCardOnly(turn)) return null;
    return (
      <UserMessageRow
        turn={turn}
        conversationId={conversationId}
        streaming={streaming}
        unsaved={unsaved}
        canReply={canReply}
        pick={pick}
        skillCommandChip={skillCommandChip}
        userVersion={userVersion}
        onVersionChange={onVersionChange}
        replyQuote={replyQuote}
        bubbleQuotes={bubbleQuotes}
        onJump={onJump}
        readMarker={readMarker}
        heldSteer={heldSteer}
      />
    );
  }

  return (
    <AssistantRow
      data-testid="assistant-message"
      data-message-id={turn.id}
      data-live-answer={streaming ? "" : undefined}
      agent={answerAgent}
      room={room}
      continued={continued}
      className="rounded-lg focus-visible:outline-2 focus-visible:outline-ring data-[highlight=true]:bg-accent"
      tabIndex={0}
      header={
        sentAt ? (
          <time dateTime={turn.createdAt} className={revealedTime()}>
            {sentAt}
          </time>
        ) : null
      }
    >
      {liveActivity ? (
        <div className="mb-2">{liveActivity}</div>
      ) : turn.activity && turn.executionId ? (
        <div className="mb-2">
          <ActivityBlock
            mode="saved"
            summary={turn.activity}
            executionId={turn.executionId}
            cancelled={turn.status === "CANCELLED"}
            failed={turn.status === "FAILED"}
            sourceReads={turn.sourceReads}
            memoryUses={memoryUses}
            conversationId={conversationId}
            initialExpanded={initialActivityExpanded}
            onOpenPanel={() => onOpenSaved(turn.executionId!)}
          />
        </div>
      ) : null}
      {/* 기다림 점이 있던 자리에 답이 들어올 때는 흐려짐으로만 바뀐다. */}
      <div
        data-testid="assistant-body"
        {...replyMenu.bind}
        className={cn(
          "leading-7",
          unsaved && "animate-fade-in",
          replyMenu.bind.className,
        )}
      >
        <AnswerBody
          content={turn.content}
          reveal={turn.reveal}
          streaming={streaming}
          bubbles
          replies={askReplies}
          openUntil={askOpenUntil}
          resumeMessageId={
            !streaming && typeof turn.id === "number" ? turn.id : undefined
          }
          photoMessage={
            !streaming && typeof turn.id === "number" && conversationId
              ? { conversationId, messageId: turn.id }
              : undefined
          }
          onAnswer={
            streaming || !onAnswer
              ? undefined
              : (text) =>
                  onAnswer(
                    text,
                    answerReplyTo,
                    typeof turn.id === "number" ? turn.id : null,
                  )
          }
        />
      </div>
      {turn.runWrites && turn.taskRunId ? (
        <RunWritesList runId={turn.taskRunId} writes={turn.runWrites} />
      ) : null}
      <DelegationLines lines={delegations} />
      {/* 알림 줄 없이 온 결과 답의 묶음이 실패하거나 멈췄으면 이 답 아래에 다시 전달 단추를 둔다 */}
      {turn.delivery ? (
        <DeliveryRetry
          deliveryId={turn.delivery.id}
          status={turn.delivery.status}
          onRetry={onRetryDelivery}
          retrying={deliveryRetrying}
          className="mt-2"
        />
      ) : null}
      {turn.status === "CANCELLED" ? (
        <p
          data-testid="stopped-mark"
          className="mt-2 text-xs text-muted-foreground"
        >
          중지됨
        </p>
      ) : null}
      {!streaming && !writesOnly ? (
        <MessageActions
          content={turn.content}
          latest={latest}
          version={answerVersion}
          onVersionChange={(index) =>
            answerVersion && onVersionChange?.(answerVersion.slotId, index)
          }
          onReply={canReply ? () => pick() : undefined}
        />
      ) : null}
      {replyMenu.menu}
      <AttachmentGallery
        conversationId={conversationId}
        attachments={attachments}
        copyText={turn.content}
      />
      <GeneratedImages
        images={withLiveImages(
          (turn.artifacts ?? []).filter(
            (artifact) => artifact.kind === "IMAGE",
          ),
          liveImages,
        )}
        conversationId={conversationId}
        messageId={turn.id}
        onReply={canReply ? (imagePath) => pick({ imagePath }) : undefined}
        copyText={turn.content}
      />
      <PutFiles
        files={(turn.artifacts ?? []).filter(
          (artifact) => artifact.kind === "FILE",
        )}
      />
      <ArtifactList
        artifacts={(turn.artifacts ?? []).filter(
          (artifact) => artifact.kind === "HTML",
        )}
        conversationId={conversationId}
        messageId={turn.id}
        onOpen={
          onOpenArtifact
            ? (path, name) => onOpenArtifact(turn.id, path, name)
            : undefined
        }
      />
      {answerFooter}
    </AssistantRow>
  );
}
