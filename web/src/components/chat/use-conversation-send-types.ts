import type { ConversationSessionProps } from "./conversation-session-types";
import type { ConversationSessionState } from "./use-conversation-session-state";
import type { ConversationHistory } from "./use-conversation-history";
import type { ConversationQueue } from "./use-conversation-queue";
import type { ConversationEvents } from "./use-conversation-events";
import type { MessageAttachment } from "./message-types";
import type { SendNotices } from "./composer-types";
import type { ReplyTarget } from "@/lib/reply";
import type { PressedText } from "@/lib/pending-messages";

/** 보내기 hook 이 세션 상태와 다른 hook 에서 받아 쓰는 것이다. */
export type Context = Pick<
  ConversationSessionState,
  | "draft"
  | "sending"
  | "selectionVersion"
  | "turns"
  | "sentTurnToken"
  | "setSending"
  | "setError"
  | "reportComposerTurnError"
  | "reportTurnError"
  | "clearTurnFailure"
  | "setUnknownSkill"
  | "setDraft"
  | "setActivity"
  | "setLiveExpanded"
  | "liveExpandedRef"
  | "setExpandedOnDone"
  | "currentExecutionId"
  | "setExecutionId"
  | "setStopRequested"
  | "setTurns"
  | "conversationIdRef"
  | "refresh"
> &
  Pick<ConversationSessionProps, "conversationId" | "agentCode"> &
  Pick<
    ConversationHistory,
    | "refreshMessages"
    | "settleInterruptedStream"
    | "assignConversationId"
    | "ensureConversation"
  > &
  Pick<ConversationQueue, "queueMessage"> &
  Pick<
    ConversationEvents,
    "consumeTurnStream" | "readFinishedTurn" | "finishSentTurn"
  >;

export type ConversationSend = {
  send(
    attachmentIds: number[],
    replacementText?: string,
    attachments?: MessageAttachment[],
    reply?: ReplyTarget,
    notices?: SendNotices,
    pressed?: PressedText,
  ): Promise<boolean>;
};
