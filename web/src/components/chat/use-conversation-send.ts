"use client";

import { describeError } from "@/components/error-message";
import { parseSkillCommand } from "./skill-command";
import { emptyActivity, failActivity } from "./activity/activity-state";
import { startChatStream } from "@/lib/chat-api";
import { createPendingAnswer } from "./pending-answer";
import { queueSourceOf, type PressedText } from "@/lib/pending-messages";
import { adoptQueued } from "./queued-bubbles";
import {
  newTurnStreamState,
  ErrorPayload,
  type TurnStreamCallbacks,
} from "./conversation-session-types";
import type { Context } from "./use-conversation-send-types";
import {
  savedIdsOf,
  lastQuestionIsNew,
  readPayload,
} from "./conversation-session-helpers";
import type { MessageAttachment } from "./message-types";
import type { SendNotices } from "./composer-types";
import { replyRequestOf, type ReplyTarget } from "@/lib/reply";
import { createGoneDropper, withoutGoneAttachments } from "./gone-attachments";

export function useConversationSend({
  draft,
  sending,
  selectionVersion,
  turns,
  sentTurnToken,
  setSending,
  setError,
  reportTurnError,
  clearTurnFailure,
  reportComposerTurnError,
  setUnknownSkill,
  setDraft,
  setActivity,
  setLiveExpanded,
  liveExpandedRef,
  setExpandedOnDone,
  currentExecutionId,
  setExecutionId,
  setStopRequested,
  setTurns,
  conversationIdRef,
  refresh,
  conversationId,
  agentCode,
  refreshMessages,
  settleInterruptedStream,
  queueMessage,
  assignConversationId,
  ensureConversation,
  consumeTurnStream,
  readFinishedTurn,
  finishSentTurn,
}: Context) {
  /**
   * 메시지가 받아들여졌는지 돌려준다. 거절된 사진 메시지는 말풍선에서 다시 보낼 수 있게 남긴다.
   *
   * @param notices 첨부가 있던 입력창의 글을 보낼 때 준다. 뺀 첨부와 입력창으로 되돌린 것을 알린다
   */
  async function send(
    attachmentIds: number[],
    replacementText?: string,
    attachments?: MessageAttachment[],
    reply?: ReplyTarget,
    notices?: SendNotices,
    pressed?: PressedText,
  ): Promise<boolean> {
    const text = (replacementText ?? draft).trim();
    if (
      (text.length === 0 && attachmentIds.length === 0) ||
      sending ||
      sentTurnToken.current !== null ||
      (conversationId === null && agentCode.length === 0)
    )
      return false;
    const version = selectionVersion.current;
    let needsCreationRefresh = conversationIdRef.current === null;
    const pendingId = `pending-${Date.now()}`;
    const assistantPendingId = `assistant-${Date.now()}`;
    const answer = createPendingAnswer(setTurns, assistantPendingId);
    const savedBefore = savedIdsOf(turns);
    /** 스트림이 끊겨 보는 창으로 넘어갔다. 보기가 입력창을 풀므로 끝낼 때 풀지 않는다. */
    let handedOff = false;
    sentTurnToken.current = pendingId;
    setSending(true);
    setError(null);
    clearTurnFailure();
    setUnknownSkill(null);
    // 글을 인자로 받았으면 입력창의 글과 무관하게 보낸다. 추천 질문이 그렇다.
    if (replacementText === undefined) setDraft("");
    setActivity(emptyActivity(Date.now()));
    setLiveExpanded(false);
    liveExpandedRef.current = false;
    setExpandedOnDone(null);
    currentExecutionId.current = null;
    setExecutionId(null);
    setStopRequested(false);
    const finishFailedActivity = () => {
      if (selectionVersion.current !== version) return;
      setActivity((previous) => previous && failActivity(previous, Date.now()));
      setLiveExpanded(false);
      liveExpandedRef.current = false;
    };
    setTurns((previous) => [
      ...previous,
      {
        id: pendingId,
        role: "USER",
        content: text,
        senderName: null,
        // 저장된 줄로 바뀌기 전에도 부탁 상자의 머리가 보낸 시각을 보인다
        createdAt: new Date().toISOString(),
        attachments,
        reply,
        // 저장 전에 띄우는 줄도 서버가 저장할 줄과 같은 표시를 갖는다. 질문 카드의 답은 보낼 때 아는 카드 번호로 부탁 상자를 정해, 저장된 뒤와
        // 자리가 같다.
        ...(pressed
          ? {
              parts: [
                {
                  pendingId: 0,
                  length: text.length,
                  sentAt: new Date().toISOString(),
                  ...pressed,
                },
              ],
            }
          : {}),
      },
    ]);
    const restoreFailedMessage = () => {
      if (selectionVersion.current !== version) return;
      if (replacementText === undefined)
        setDraft((current) => (current.length === 0 ? text : current));
      setTurns((previous) =>
        previous.filter(
          (turn) => turn.id !== pendingId && turn.id !== assistantPendingId,
        ),
      );
    };
    /**
     * 하루 한도를 다 써 거절된 글을 입력창에 되돌린다. 내일까지 다시 보낼 수 없어 말풍선에 남기지 않는다. 기다리는 동안 쓴 글은 뒤에 붙인다.
     * 카드와 단추가 넣은 글은 입력창에서 온 것이 아니라 되돌리지 않는다.
     */
    const returnToComposer = () => {
      if (selectionVersion.current !== version) return;
      restoreFailedMessage();
      if (replacementText !== undefined && !notices) return;
      setDraft((current) =>
        current === text || text.length === 0
          ? current
          : current.trim().length === 0
            ? text
            : `${text}\n${current}`,
      );
      notices?.onReturned();
    };
    const refreshAfterStartedFailure = async (): Promise<boolean> => {
      if (conversationIdRef.current === null) return false;
      try {
        await refreshMessages(conversationIdRef.current, version);
        return true;
      } catch {
        // `started` 뒤에는 서버에 질문이 남는다. 다만 새 이력을 못 받았을 때 임시 질문을 저장된 판처럼
        // 보이면 다음 다시 시도가 무엇을 대상으로 하는지 알 수 없으므로 화면에서 치운다.
        setTurns((previous) =>
          previous.filter(
            (turn) => turn.id !== pendingId && turn.id !== assistantPendingId,
          ),
        );
        return false;
      }
    };
    const stream = newTurnStreamState();
    const reportStartedFailure = (message: string, refreshed: boolean) =>
      reportTurnError(message, {
        executionId: currentExecutionId.current,
        historyRead: refreshed,
        unreadNote: refreshed
          ? undefined
          : "대화 이력을 다시 읽지 못했어요. 아래에서 다시 시도하거나 대화를 새로고침해 주세요.",
      });

    /** 끝 사건 없이 끊긴 스트림을 마무리한다. 돌고 있거나 답이 저장됐으면 오류로 끝내지 않는다. */
    const finishInterrupted = async (
      failure?: ErrorPayload,
    ): Promise<boolean> => {
      // 질문이 이미 저장돼 글을 되돌리지 않았으면 전송이 끝난 것으로 알린다. 입력창이 첨부 미리보기를 남기지 않게 한다.
      let questionKept = false;
      const kind = await settleInterruptedStream(
        version,
        savedBefore,
        assistantPendingId,
        {
          onMissing: async (history) => {
            finishFailedActivity();
            const message = describeError(
              failure?.code ?? "STREAM_INTERRUPTED",
              failure?.message ?? "응답 연결이 끊겼어요.",
            );
            const questionSaved =
              stream.started ||
              (history !== null && lastQuestionIsNew(history, savedBefore));
            if (questionSaved && conversationIdRef.current !== null) {
              questionKept = true;
              const refreshed =
                history !== null || (await refreshAfterStartedFailure());
              if (selectionVersion.current === version)
                reportStartedFailure(message, refreshed);
            } else {
              restoreFailedMessage();
              if (selectionVersion.current === version)
                reportComposerTurnError(message, {
                  historyRead: history !== null,
                });
            }
          },
        },
      );
      if (kind === "observing") handedOff = true;
      if (kind === "answered") needsCreationRefresh = false;
      return (
        kind === "observing" ||
        kind === "answered" ||
        stream.started ||
        questionKept
      );
    };

    /** 스트림 사건·HTTP 오류의 수락 전 거절을 알린다. 없는 스킬은 입력창 위에 이름으로 알린다. */
    const reportRejected = (code: string, message: string) => {
      const command =
        code === "SKILL_COMMAND_UNKNOWN" ? parseSkillCommand(text) : null;
      if (command === null) {
        setError(describeError(code, message));
      } else if (selectionVersion.current === version) {
        setUnknownSkill(command.name);
      }
    };

    const goneDropper = createGoneDropper(attachmentIds, (gone) => {
      notices?.onAttachmentsGone(gone);
      setTurns((previous) => withoutGoneAttachments(previous, pendingId, gone));
      setActivity(emptyActivity(Date.now()));
    });
    const dropGone = (code: string, ids?: number[] | null) =>
      goneDropper.drop(code, ids) &&
      (text.length > 0 || goneDropper.ids().length > 0);

    /** `started` 전에 거절된 글을 대기 메시지로 넣었다. 전송이 끝난 것으로 알린다. */
    let queuedInstead = false;
    /**
     * `started` 전에 거절된 보내기를 마무리한다.
     * <p>`CONVERSATION_BUSY` 는 자동 turn 이 막 열린 순간에 보낸 경우다. 화면은 아직 그 turn 을 모른다. 글을
     * 입력창에 되돌리지 않고 대기 메시지로 넣는다. 사진을 실었으면 대기 메시지가 글만 받으므로 되돌린다.
     */
    const rejectBeforeStart = async (
      code: string,
      message: string,
    ): Promise<boolean> => {
      if (
        code === "CONVERSATION_BUSY" &&
        goneDropper.ids().length === 0 &&
        (!reply || reply.cardAnswer === true || reply.planEdit !== undefined) &&
        conversationIdRef.current !== null
      ) {
        // 띄운 말풍선은 서버가 받아 대기 말풍선이 생기는 같은 렌더에서 뺀다. 말풍선이 사라졌다 다시 생기지 않는다(instant-bubble 스펙 DECISION18).
        // 입력창이 이미 비었으므로 비우지 않는다. 출처는 처음 보낸 글 그대로 넘긴다.
        const adopt = () =>
          setTurns((previous) =>
            adoptQueued(previous, [pendingId, assistantPendingId]),
          );
        if (
          await queueMessage(
            text,
            false,
            queueSourceOf(replacementText),
            adopt,
            reply ? reply.messageId : null,
            reply?.planEdit?.(),
            undefined,
            pressed,
          )
        ) {
          queuedInstead = true;
          return true;
        }
        // 대기 메시지로도 넣지 못했다. 까닭은 대기 경로가 이미 알렸으므로 글만 되돌린다.
        restoreFailedMessage();
        return false;
      }
      if (code === "SHARED_QUOTA_EXHAUSTED") returnToComposer();
      else restoreFailedMessage();
      reportRejected(code, message);
      return false;
    };
    /** 하루 정리로 지운 첨부를 뺐으니 같은 보내기에서 한 번 더 요청한다. */
    let retryWithoutGone = false;
    const callbacks: TurnStreamCallbacks = {
      onStarted: (event) => {
        if (!event.conversationId) return;
        if (conversationIdRef.current === null)
          window.history.replaceState(
            null,
            "",
            `/chat/${event.conversationId}`,
          );
        assignConversationId(event.conversationId);
        needsCreationRefresh = false;
        void refresh();
      },
      onDelta: answer.onDelta,
      onReset: answer.onReset,
      onReplace: answer.onReplace,
      onDone: async (event) => {
        await answer.finish();
        assignConversationId(event.conversationId!);
        needsCreationRefresh = false;
        await Promise.all([
          refresh(),
          readFinishedTurn(event.conversationId!, version),
        ]);
      },
      onError: async (event) => {
        const code = event.code ?? "INTERNAL_ERROR";
        const fallback = event.message ?? "요청을 처리하지 못했어요.";
        if (stream.started && conversationIdRef.current !== null) {
          const refreshed = await refreshAfterStartedFailure();
          reportStartedFailure(describeError(code, fallback), refreshed);
        } else if (dropGone(code, event.goneAttachmentIds)) {
          retryWithoutGone = true;
        } else {
          await rejectBeforeStart(code, fallback);
        }
      },
    };
    try {
      // 송신 응답을 잃어도 실행 상태를 물을 주소가 있도록 먼저 대화를 확보한다.
      let targetConversationId: string | null;
      try {
        targetConversationId = await ensureConversation(false);
      } catch {
        throw new Error(
          "대화를 시작하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
        );
      }
      if (targetConversationId === null || selectionVersion.current !== version)
        return false;
      // 하루 정리로 지운 첨부만 거절되면 그 번호를 빼고 한 번 더 돈다. `dropGone` 이 두 번째부터 거짓이라 많아야 두 번이다.
      for (;;) {
        let response: Response;
        try {
          response = await startChatStream({
            conversationId: targetConversationId,
            text,
            agentCode,
            attachmentIds: goneDropper.ids(),
            reply: reply ? replyRequestOf(reply) : null,
            // 계획 카드의 「고칠게요」 를 누른 계획의 일 번호와 고르던 조건이다. 실행 입력에만 들어가고 메시지에 남지 않는다(plan-preview spec DECISION25)
            ...reply?.planEdit?.(),
            ...pressed,
          });
        } catch {
          // fetch 예외로는 수락 전 실패와 수락 뒤 응답 유실을 구분하지 못한다. 별도 POST를 보내지 않는다.
          return await finishInterrupted();
        }
        if (selectionVersion.current !== version) return false;
        if (!response.ok) {
          const payload = await readPayload<ErrorPayload>(response).catch(
            () => null,
          );
          // 중계나 서버의 5xx는 오류 코드가 있어도 수락 전 거절이라는 증거가 아니다.
          if (response.status >= 500 || !payload?.code)
            return await finishInterrupted(payload ?? undefined);
          if (dropGone(payload.code, payload.goneAttachmentIds)) continue;
          return await rejectBeforeStart(payload.code, payload.message);
        }

        retryWithoutGone = false;
        try {
          await consumeTurnStream(response, version, stream, callbacks);
        } catch {
          if (!retryWithoutGone) {
            if (!stream.done && !stream.reportedError)
              return await finishInterrupted();
            return queuedInstead || stream.started || stream.done;
          }
        }
        if (retryWithoutGone) {
          stream.reportedError = false;
          continue;
        }
        if (!stream.done && !stream.reportedError)
          return await finishInterrupted();
        return queuedInstead || stream.started || stream.done;
      }
    } catch (reason) {
      finishFailedActivity();
      restoreFailedMessage();
      if (selectionVersion.current === version)
        setError(
          reason instanceof Error ? reason.message : "요청을 보내지 못했어요.",
        );
      return false;
    } finally {
      // started를 받지 못해도 확보한 빈 대화나 관찰 중인 실행은 목록에 보인다.
      if (
        needsCreationRefresh &&
        conversationIdRef.current !== null &&
        selectionVersion.current === version
      )
        void refresh();
      if (selectionVersion.current === version && !handedOff) setSending(false);
      void finishSentTurn(pendingId);
    }
  }
  return { send };
}
export type { ConversationSend } from "./use-conversation-send-types";
