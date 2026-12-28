"use client";

import { Fragment } from "react";
import { cn } from "cn";
import { partLineText, sentBubbles } from "./queued-bubbles";
import {
  BubbleStatus,
  UserBubbleActions,
  UserBubbleBox,
  UserBubbleText,
} from "./user-bubble";
import { UserMessageText } from "./user-message-text";
import { AttachmentGallery } from "./message-media";
import { PART_SEPARATOR } from "@/lib/sent-bubbles";
import type { VersionSlot } from "@/lib/message-versions";
import { VersionSwitcher } from "./version-switcher";
import { findAppliedSkill } from "./skill-command";
import { MentionLine } from "./delegation-lines";
import { SteerStatus, type HeldSteerControl } from "./steer-status";
import type { Turn } from "./message-types";
import { ReplyPreview } from "./reply-box";
import type { ReplyQuote } from "./ask-replies";
import { CardQuote } from "./card-quote";

/**
 * 사용자 메시지 한 줄이다. 경계로 나눈 말풍선, 인용 상자, 맡김 줄, steer 상태, "읽음" 을 그린다. `MessageBubble` 이 사용자 줄에 쓴다.
 *
 * @param pick 메시지나 그 안의 첨부를 답장으로 집는다. 집을 수 없으면 `canReply` 가 거짓이다
 */
export function UserMessageRow({
  turn,
  conversationId,
  streaming,
  unsaved,
  canReply,
  pick,
  userVersion,
  onVersionChange,
  replyQuote,
  bubbleQuotes,
  onJump,
  readMarker,
  heldSteer,
}: {
  turn: Turn;
  conversationId: string | null;
  streaming: boolean;
  unsaved: boolean;
  canReply: boolean;
  pick(choice?: { attachmentId?: number }): void;
  userVersion?: VersionSlot;
  onVersionChange?(slotId: number, index: number): void;
  replyQuote?: ReplyQuote;
  bubbleQuotes?: (ReplyQuote | null)[];
  onJump?(messageId: number, card?: ReplyQuote): void;
  readMarker: boolean;
  heldSteer?: HeldSteerControl;
}) {
  const attachments = turn.attachments ?? [];
  const bubbles = sentBubbles(turn);
  const split = bubbles.length > 1;
  // 카드 단추가 만든 조각은 그리지 않는다. 인용 상자가 조각 번호를 쓰므로 목록에서 빼지 않고 그릴 때 건너뛴다
  const lastShown = bubbles.findLastIndex((bubble) => !bubble.card);
  const replyRow = canReply && !streaming ? () => pick() : undefined;
  // 차례에 기록된 스킬 이름으로 칩을 붙일 낱말의 자리를 찾는다.
  const command =
    turn.appliedSkillName && !turn.delegatedTo
      ? findAppliedSkill(turn.content, [turn.appliedSkillName])
      : null;
  const quoteAt = { conversationId, onJump };
  const rendered = bubbles.map((bubble, index) => {
    if (bubble.card) return null;
    const start = command
      ? bubbles
          .slice(0, index)
          .reduce(
            (offset, part) => offset + part.text.length + PART_SEPARATOR.length,
            0,
          )
      : 0;
    const end = start + bubble.text.length;
    const appliesHere = command && command.start >= start && command.end <= end;
    const last = index === lastShown;
    const box = (
      <UserBubbleBox
        sentAt={bubble.sentAt}
        appear={unsaved}
        copyText={bubble.text}
        onReply={replyRow}
      >
        {appliesHere ? (
          // 칩 뒤 첫 문단은 칩과 같은 줄에서 이어진다.
          <div className="text-sm leading-6 [&>div]:contents [&>div>p:first-child]:inline">
            <span
              data-testid="skill-chip"
              className="mr-1.5 inline-block rounded-full border border-border bg-card px-2 text-xs font-medium leading-5 text-foreground"
            >
              /{command.name}
            </span>
            <UserBubbleText>
              {(
                turn.content.slice(start, command.start) +
                turn.content.slice(command.end, end)
              ).trim()}
            </UserBubbleText>
          </div>
        ) : (
          <UserMessageText text={bubble.text} />
        )}
        {last && userVersion && userVersion.count > 1 && onVersionChange ? (
          <div className="mt-2 flex gap-2">
            <VersionSwitcher
              slot={userVersion}
              onChange={(index) => onVersionChange(userVersion.slotId, index)}
              onPrimary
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
    if (!split) return <Fragment key="whole">{box}</Fragment>;
    // 경계로 나눈 말풍선은 저마다 복사와 답장 단추, 카드 답이면 인용 상자를 둔다. 복사는 그 말풍선의 글, 답장은 행 전체다(설계 DECISION8).
    const quote = bubbleQuotes?.[index];
    return (
      <div
        key={bubble.pendingId ?? index}
        className={cn(
          "group/bubble relative flex w-full justify-end",
          (quote || partLineText(bubble.line)) && "flex-col items-end",
        )}
      >
        <CardQuote quote={quote} {...quoteAt} />
        {box}
        <PartLine line={bubble.line} />
        {canReply ? (
          <UserBubbleActions content={bubble.text} onReply={() => pick()} own />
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
          bubbles.some((bubble) => partLineText(bubble.line)) ||
          readMarker) &&
          "flex-col items-end",
        split && "gap-1",
      )}
      tabIndex={0}
      data-message-id={turn.id}
    >
      {replyQuote || (!split && bubbleQuotes?.[0]) ? (
        <CardQuote quote={replyQuote ?? bubbleQuotes?.[0]} {...quoteAt} />
      ) : turn.reply ? (
        <ReplyPreview
          reply={turn.reply}
          conversationId={conversationId}
          onJump={onJump}
          className="mb-1 max-w-[70%]"
        />
      ) : null}
      {rendered}
      {split ? null : <PartLine line={bubbles[0].line} />}
      {turn.delegatedTo ? <MentionLine line={turn.delegatedTo} /> : null}
      {turn.steer ? <SteerStatus steer={turn.steer} held={heldSteer} /> : null}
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

/** 답 중 글 판단을 거쳐 이 차례로 온 글의 말풍선 아래 한 줄이다(mid-turn-message 설계 「다음 차례의 질문 행 조각」) */
function PartLine({ line }: { line?: string | null }) {
  const text = partLineText(line);
  return text ? <BubbleStatus testId="part-line">{text}</BubbleStatus> : null;
}
