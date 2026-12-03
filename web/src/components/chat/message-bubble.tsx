"use client";

import { Fragment, memo } from "react";
import { cn } from "cn";
import { revealedTime } from "./variants";
import { sentBubbles } from "./queued-bubbles";
import {
  BubbleStatus,
  UserBubbleActions,
  UserBubbleBox,
  UserBubbleText,
} from "./user-bubble";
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
import { VersionSwitcher } from "./version-switcher";
import { parseSkillCommand } from "./skill-command";
import { DelegationLines, MentionLine } from "./delegation-lines";
import { SystemMessage } from "./system-message";
import { SteerStatus } from "./steer-status";
import type { DelegationLine } from "@/lib/delegation";
export type {
  MessageArtifact,
  MessageAttachment,
  MessageDelivery,
  Turn,
} from "./message-types";
import type { Turn } from "./message-types";
import { replyTargetOf, type ReplyTarget } from "@/lib/reply";
import { ReplyPreview } from "./reply-box";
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
  canRegenerate = false,
  onRegenerate,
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
  canRegenerate?: boolean;
  onRegenerate?(): void;
  /** 이 답의 선택 카드에 답할 수 있을 때만 준다. `answerReplyTo` 와 함께 부른다(open-ask-cards 설계) */
  onAnswer?(text: string, replyTo: number | null): void;
  /** 지난 카드면 이 답의 번호, 마지막 카드면 null 이다 */
  answerReplyTo?: number | null;
  /** 이 답의 카드의 답함을 찾을 내 글이다(`askReplies`) */
  askReplies?: string[];
  /** 이 답의 카드가 닫히는 서버 시각이다 */
  askOpenUntil?: number | null;
  /** 답장 상자 대신 그릴 선택 카드 인용 상자다(open-ask-cards 스펙 REQ8) */
  replyQuote?: ReplyQuote;
  /** 합친 행의 나눈 말풍선마다 선택 카드 인용 상자다 */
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
  onJump?(messageId: number, askIndex?: number | null): void;
  /** 비서가 읽은 내 말 가운데 가장 최근 것이라 마지막 말풍선 아래에 "읽음" 을 둔다(instant-bubble 스펙 REQ2) */
  readMarker?: boolean;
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
  const canReply = onReply !== undefined && replyTargetOf(turn) !== null;
  const replyMenu = useReplyMenu({
    onReply: canReply && !streaming ? () => pick() : undefined,
    copyText: turn.content,
  });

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
    const bubbles = sentBubbles(turn);
    const split = bubbles.length > 1;
    const replyRow = canReply && !streaming ? () => pick() : undefined;
    // 맡김 질문은 글 그대로 맡겼으므로 스킬 칩으로 그리지 않는다. 칩은 본문 머리를 읽으므로 첫 말풍선에 둔다.
    const command =
      skillCommandChip && !turn.delegatedTo
        ? parseSkillCommand(bubbles[0].text)
        : null;
    const quoteBox = (quote: ReplyQuote | null | undefined) =>
      quote ? (
        <ReplyPreview
          reply={quote.view}
          conversationId={conversationId}
          onJump={
            onJump
              ? (messageId) => onJump(messageId, quote.askIndex)
              : undefined
          }
          className="mb-1 max-w-[70%]"
        />
      ) : null;
    const rendered = bubbles.map((bubble, index) => {
      const last = index === bubbles.length - 1;
      const box = (
        <UserBubbleBox
          sentAt={bubble.sentAt}
          appear={unsaved}
          copyText={bubble.text}
          onReply={replyRow}
        >
          <UserBubbleText>
            {index === 0 && command ? (
              <>
                <span
                  data-testid="skill-chip"
                  className="mr-1.5 inline-block rounded-full border border-border bg-background px-2 text-xs font-medium leading-5"
                >
                  /{command.name}
                </span>
                {command.rest}
              </>
            ) : (
              bubble.text
            )}
          </UserBubbleText>
          {last && userVersion && userVersion.count > 1 && onVersionChange ? (
            <div className="mt-2 flex gap-2">
              <VersionSwitcher
                slot={userVersion}
                onChange={(index) => onVersionChange(userVersion.slotId, index)}
                className="text-foreground-soft"
              />
            </div>
          ) : null}
          {last ? (
            <AttachmentGallery
              conversationId={conversationId}
              attachments={attachments}
              onReply={
                canReply ? (attachmentId) => pick({ attachmentId }) : undefined
              }
              copyText={turn.content}
            />
          ) : null}
        </UserBubbleBox>
      );
      if (!split)
        return (
          <Fragment key="whole">
            {quoteBox(bubbleQuotes?.[index])}
            {box}
          </Fragment>
        );
      // 경계로 나눈 말풍선은 저마다 복사와 답장 단추를 둔다. 복사는 그 말풍선의 글, 답장은 행 전체다(설계 DECISION8).
      // 지난 선택 카드의 답인 말풍선은 저마다 인용 상자를 위에 둔다(open-ask-cards 스펙 REQ7).
      const quote = quoteBox(bubbleQuotes?.[index]);
      return (
        <div
          key={bubble.pendingId ?? index}
          className={cn(
            "group/bubble relative flex w-full justify-end",
            quote && "flex-col items-end",
          )}
        >
          {quote}
          {box}
          {canReply ? (
            <UserBubbleActions
              content={bubble.text}
              onReply={() => pick()}
              own
            />
          ) : null}
        </div>
      );
    });
    return (
      <li
        className={cn(
          "group relative flex min-w-0 justify-end rounded-lg focus-visible:outline-none data-[highlight=true]:bg-accent",
          // 맡김 질문은 말풍선 아래에 맡긴 줄을, steer 말풍선과 읽은 말은 상태 글을 둔다. 오른쪽 정렬은 그대로다.
          (turn.delegatedTo ||
            turn.steer ||
            turn.reply ||
            bubbleQuotes ||
            canReply ||
            split ||
            readMarker) &&
            "flex-col items-end",
          split && "gap-1",
        )}
        tabIndex={0}
        data-message-id={turn.id}
      >
        {replyQuote ? (
          quoteBox(replyQuote)
        ) : turn.reply ? (
          <ReplyPreview
            reply={turn.reply}
            conversationId={conversationId}
            onJump={onJump}
            className="mb-1 max-w-[70%]"
          />
        ) : null}
        {rendered}
        {turn.delegatedTo ? <MentionLine line={turn.delegatedTo} /> : null}
        {turn.steer ? <SteerStatus steer={turn.steer} /> : null}
        {readMarker ? (
          <BubbleStatus testId="read-marker" floating>
            읽음
          </BubbleStatus>
        ) : null}
        {canReply && !split ? (
          <UserBubbleActions content={turn.content} onReply={() => pick()} />
        ) : null}
      </li>
    );
  }

  return (
    <AssistantRow
      data-testid="assistant-message"
      data-message-id={turn.id}
      agent={answerAgent}
      room={room}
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
          replies={askReplies}
          openUntil={askOpenUntil}
          onAnswer={
            streaming || !onAnswer
              ? undefined
              : (text) => onAnswer(text, answerReplyTo)
          }
        />
      </div>
      <DelegationLines lines={delegations} />
      {turn.status === "CANCELLED" ? (
        <p
          data-testid="stopped-mark"
          className="mt-2 text-xs text-muted-foreground"
        >
          중지됨
        </p>
      ) : null}
      {!streaming ? (
        <MessageActions
          content={turn.content}
          latest={latest}
          version={answerVersion}
          onVersionChange={(index) =>
            answerVersion && onVersionChange?.(answerVersion.slotId, index)
          }
          canRegenerate={canRegenerate}
          onRegenerate={onRegenerate}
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
          (artifact) => artifact.kind !== "IMAGE" && artifact.kind !== "FILE",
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
