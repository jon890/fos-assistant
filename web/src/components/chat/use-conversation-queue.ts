"use client";

import type { PlanEdit } from "@/lib/work-plan";
import { describePendingFailure } from "./conversation-session-helpers";
import type { ReplyTarget } from "@/lib/reply";
import type { ConversationSessionState } from "./use-conversation-session-state";
import type { ConversationSend } from "./use-conversation-send";
import type { MessageAttachment } from "./message-types";
import type { SendNotices } from "./composer-types";
import {
  hasUnsettledJudgment,
  queueSourceOf,
  type PressedText,
  type QueueSource,
} from "@/lib/pending-messages";
import type { QueuedConfirm } from "./use-queued-confirm";

type Context = Pick<
  ConversationSessionState,
  | "conversationIdRef"
  | "enqueueing"
  | "selectionVersion"
  | "pending"
  | "setError"
  | "setDraft"
  | "sending"
  | "draft"
  | "setPendingBusy"
> &
  Pick<ConversationSend, "send"> &
  Pick<QueuedConfirm, "confirm">;

/**
 * 「고칠게요」 로 대기 줄에 넣은 글의 번호와 답장 대상이다. 서버의 대기 줄은 계획 수정인지 알려 주지 않아 화면이 기억한다. 대기 글 번호는 서버
 * 줄 번호라 대화가 달라도 겹치지 않고, 취소하거나 화면을 새로 고치면 사라진다.
 */
const planEdits = new Map<number, ReplyTarget>();

export function useConversationQueue({
  conversationIdRef,
  enqueueing,
  selectionVersion,
  pending,
  setError,
  setDraft,
  sending,
  draft,
  setPendingBusy,
  send,
  confirm,
}: Context) {
  /**
   * 글을 대기 메시지로 더한다. 더했는지를 돌려준다.
   *
   * <p>대기 줄이 멈춰 있었으면 이어서 푼다. 멈춰 둔 글과 새 글이 순서대로 합쳐져 간다. 실패하면 입력창의 글을
   * 그대로 두고 까닭을 알린다.
   *
   * @param fromDraft 입력창의 글을 보냈다. 더한 뒤 입력창을 비운다. 질문 카드의 답은 입력창과 무관하다.
   * @param source 글의 출처. 입력창 글만 서버에 끼워 넣기를 청한다
   * @param onAccepted 서버가 받아 대기 말풍선이 생기는 같은 렌더에서 부른다. 보통 보내기가 띄운 말풍선을 이때 뺀다
   * @param replyMessageId 지난 선택 카드의 답이면 그 카드가 든 답의 번호다(open-ask-cards 설계)
   * @param planEdit 계획 카드의 「고칠게요」 답장이면 그 계획의 일 번호와 고르던 조건이다(plan-preview design 「계획 고치기」)
   * @param planReply 계획 카드의 「고칠게요」 답장이면 그 답장 대상이다. 취소하면 글과 함께 되돌린다
   * @param pressed 단추가 만든 글의 표시다. 사용자가 직접 쓴 글이면 없다
   */
  async function queueMessage(
    text: string,
    fromDraft: boolean,
    source: QueueSource,
    onAccepted?: () => void,
    replyMessageId: number | null = null,
    planEdit?: PlanEdit,
    planReply?: ReplyTarget,
    pressed?: PressedText,
  ): Promise<boolean> {
    // 첫 송신 전에 빈 대화 식별자를 확보한다. 아직 확보하지 못했으면 대기 메시지를 받지 않는다.
    if (
      text.length === 0 ||
      conversationIdRef.current === null ||
      enqueueing.current
    )
      return false;
    const version = selectionVersion.current;
    const wasHeld = pending.queue.held;
    enqueueing.current = true;
    setError(null);
    try {
      const result = await pending.enqueue(
        text,
        source === "composer" && replyMessageId === null,
        onAccepted,
        replyMessageId,
        planEdit,
        pressed,
      );
      if (selectionVersion.current !== version) return result.ok;
      if (!result.ok) {
        setError(
          describePendingFailure(
            result,
            "메시지를 보내지 못했어요. 잠시 뒤 다시 보내 주세요.",
          ),
        );
        return false;
      }
      if (planReply && result.data.added)
        planEdits.set(result.data.added.id, planReply);
      // 기다리는 동안 다음 글을 쓰기 시작했으면 그 글은 지우지 않는다.
      if (fromDraft)
        setDraft((current) => (current.trim() === text ? "" : current));
      if (wasHeld) {
        const released = await pending.release();
        if (!released.ok && selectionVersion.current === version) {
          setError(
            describePendingFailure(
              released,
              "대기 메시지를 보내지 못했어요. 「보내기」 를 다시 눌러 주세요.",
            ),
          );
        }
      }
      return true;
    } finally {
      enqueueing.current = false;
    }
  }

  /**
   * 입력창과 질문 카드의 보내기가 지나는 자리다. 보통 보내기와 대기 경로 중 하나를 고른다.
   *
   * <p>답이 오는 중이거나 대기 줄이 멈춰 있으면 대기 경로다. 답이 끝났어도 판단을 기다리거나 멈추는 중인 글이 대기 줄에 있으면
   * 대기 경로로 보내, 그 글보다 새 글이 먼저 차례를 열지 않게 한다(mid-turn-message 설계 「화면(화면 PR)」). 대기 메시지는 글만 받으므로
   * 사진을 실었으면 보내지 않는다.
   */
  async function submit(
    attachmentIds: number[],
    replacementText?: string,
    attachments?: MessageAttachment[],
    reply?: ReplyTarget,
    notices?: SendNotices,
    pressed?: PressedText,
  ): Promise<boolean> {
    if (!sending && !pending.queue.held && !hasUnsettledJudgment(pending.queue))
      return send(
        attachmentIds,
        replacementText,
        attachments,
        reply,
        notices,
        pressed,
      );
    // 계획 카드의 「고칠게요」 는 지난 선택 카드의 답처럼 그 계획이 붙은 답을 가리켜 대기 줄로 보낸다(plan-preview design 「계획 고치기」).
    // 대기 줄은 글만 받으므로 사진이나 문서를 붙였으면 이 길로 보내지 않고 아래에서 거절해 첨부를 남긴다.
    if (reply?.planEdit !== undefined && attachmentIds.length === 0)
      return queueMessage(
        (replacementText ?? draft).trim(),
        replacementText === undefined,
        "other",
        undefined,
        reply.messageId,
        reply.planEdit(),
        reply,
      );
    if (reply) {
      // 대기 메시지는 글만 받아 집은 것을 붙일 수 없다(스펙 chat-reference DECISION18).
      setError("답이 끝나면 답장을 보낼 수 있어요.");
      return false;
    }
    if (attachmentIds.length > 0) {
      // 답이 오는 동안은 사진 첨부가 잠겨 있다. 여기 오는 것은 멈춰 둔 대기 줄이 있을 때 사진을 붙인 경우다.
      if (!sending)
        setError(
          "사진은 대기 중인 메시지를 보내거나 취소한 뒤에 보낼 수 있어요.",
        );
      return false;
    }
    return queueMessage(
      (replacementText ?? draft).trim(),
      replacementText === undefined,
      queueSourceOf(replacementText),
      undefined,
      null,
      undefined,
      undefined,
      pressed,
    );
  }

  /**
   * 선택 카드의 답을 보낸다(open-ask-cards 설계 「화면」). `replyTo` 가 없으면 마지막 카드라 평범한 글로 보낸다.
   *
   * <p>지난 카드의 답은 그 카드가 든 답을 가리킨다. 답이 도는 중이거나 대기 줄이 멈춰 있으면 대기 줄로, 아니면 답장으로 보낸다.
   * 입력창의 답장과 달리 답이 도는 중에도 보낸다(스펙 DECISION3).
   *
   * @param askMessageId 카드가 든 답의 번호다. 마지막 카드의 답에도 붙인다. 아직 번호를 모르는 답이면 null 이고, 그때도 카드의 답이라는 표시는 보낸다
   */
  async function answerCard(
    text: string,
    replyTo: number | null,
    askMessageId: number | null,
  ): Promise<boolean> {
    const mark: PressedText = {
      cardAnswer: true,
      ...(askMessageId === null ? {} : { askMessageId }),
    };
    if (replyTo === null)
      return submit([], text, undefined, undefined, undefined, mark);
    if (sending || pending.queue.held || hasUnsettledJudgment(pending.queue))
      return queueMessage(
        text,
        false,
        "other",
        undefined,
        replyTo,
        undefined,
        undefined,
        mark,
      );
    const target: ReplyTarget = {
      messageId: replyTo,
      role: "ASSISTANT",
      excerpt: "",
      available: true,
      images: [],
      attachmentId: null,
      imagePath: null,
      cardAnswer: true,
    };
    return send([], text, undefined, target, undefined, mark);
  }

  /**
   * 읽기 전 말풍선의 보내기를 취소하고 그 글을 입력창에 되돌린다. 쓰던 글이 있으면 그 뒤에 줄을 바꿔 붙인다.
   * 지난 선택 카드의 답은 되돌리지 않는다. 카드가 다시 열리므로 카드에서 다시 고른다(open-ask-cards 설계).
   * 계획 카드의 「고칠게요」 로 보낸 글은 사람이 쓴 수정 문장이라 글을 되돌리고 `restoreReply` 로 답장 대상도 되돌린다.
   */
  async function cancelPendingMessage(
    pendingId: number,
    restoreReply?: (target: ReplyTarget) => void,
  ) {
    const version = selectionVersion.current;
    const planReply = planEdits.get(pendingId);
    const cardAnswer =
      (planReply === undefined &&
        pending.known.find((item) => item.id === pendingId)?.replyMessageId !=
          null) ||
      pending.queue.items.find((item) => item.id === pendingId)
        ?.replyMessageId != null;
    setPendingBusy(true);
    try {
      const result = await pending.cancel(pendingId);
      if (selectionVersion.current !== version) return;
      if (result.ok) {
        setError(null);
        // 화면이 그 줄을 모르면 되돌릴 글이 없다. 입력창에 빈 줄만 붙지 않게 그대로 둔다.
        planEdits.delete(pendingId);
        if (result.data.length === 0 || cardAnswer) return;
        if (planReply) restoreReply?.(planReply);
        setDraft((current) =>
          current.trim().length === 0
            ? result.data
            : `${current}\n${result.data}`,
        );
        return;
      }
      if (result.code === "PENDING_MESSAGE_NOT_FOUND") {
        // 취소하는 사이에 비서가 이미 읽었거나 다른 창에서 취소했다. 기록에 그 글이 있는지 보고 정한다.
        // 읽었으면 말풍선은 행 말풍선으로 남고 입력창에 되돌리지 않는다. 다른 창에서 취소했으면 말없이 지운다.
        const confirmed = await confirm(pendingId);
        if (selectionVersion.current !== version) return;
        if (confirmed === "read")
          setError("비서가 이미 읽어서 보내기를 취소하지 못했어요.");
        else if (confirmed === "gone") setError(null);
        else await pending.reload();
        return;
      }
      setError(
        describePendingFailure(
          result,
          "보내기를 취소하지 못했어요. 다시 시도해 주세요.",
        ),
      );
    } finally {
      setPendingBusy(false);
    }
  }

  /** 멈춰 둔 대기 줄을 푼다. turn 이 돌고 있으면 그 turn 이 끝난 뒤 간다. */
  async function releasePendingMessages() {
    const version = selectionVersion.current;
    setPendingBusy(true);
    try {
      const result = await pending.release();
      if (selectionVersion.current !== version) return;
      if (result.ok) setError(null);
      else
        setError(
          describePendingFailure(
            result,
            "대기 메시지를 보내지 못했어요. 「보내기」 를 다시 눌러 주세요.",
          ),
        );
    } finally {
      setPendingBusy(false);
    }
  }
  /**
   * 「답이 끝나면 할게요」 로 둔 글을 지금 답에 넣는다(mid-turn-message 스펙 DECISION3, DECISION20). 넣었는지는 `pending`, `steer` 사건이
   * 말풍선 한 줄로 알린다. 다른 글을 확인하는 중이면 서버가 거절하므로 잠시 뒤 다시 누르라고 알린다.
   */
  async function steerPendingNow(pendingId: number) {
    const version = selectionVersion.current;
    setPendingBusy(true);
    try {
      const result = await pending.steerNow(pendingId);
      if (selectionVersion.current !== version) return;
      if (result.ok) {
        setError(null);
        return;
      }
      if (result.code === "CONVERSATION_BUSY") {
        setError("앞 메시지를 확인하는 중이에요. 잠시 뒤 다시 눌러 주세요.");
        return;
      }
      if (result.code === "PENDING_MESSAGE_NOT_FOUND") {
        // 누르는 사이 답이 끝나 그 글로 다음 차례가 열렸다. 말풍선은 행 말풍선으로 바뀐다.
        await pending.reload();
        return;
      }
      setError(
        describePendingFailure(
          result,
          "지금 반영하지 못했어요. 다시 시도해 주세요.",
        ),
      );
    } finally {
      setPendingBusy(false);
    }
  }
  return {
    queueMessage,
    steerPendingNow,
    submit,
    answerCard,
    cancelPendingMessage,
    releasePendingMessages,
  };
}
export type ConversationQueue = ReturnType<typeof useConversationQueue>;
