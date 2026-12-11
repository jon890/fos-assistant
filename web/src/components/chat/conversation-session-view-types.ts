import type { AgentView } from "@/lib/agent";
import type { AgentIdentity } from "@/components/agent/agent-badge";
import type { useStarterSuggestions } from "./use-starter-suggestions";
import type { ConversationSessionProps } from "./conversation-session-types";
import type { ConversationSessionState } from "./use-conversation-session-state";
import type { ConversationHistory } from "./use-conversation-history";
import type { ConversationQueue } from "./use-conversation-queue";
import type { ConversationSend } from "./use-conversation-send";
import type { ConversationRetry } from "./use-conversation-retry";
import type { ConversationControls } from "./use-conversation-controls";
import type { MessagePaging } from "./use-message-pages";

export type Props = Pick<
  ConversationSessionState,
  | "notFound"
  | "messagesLoading"
  | "turns"
  | "sending"
  | "activity"
  | "liveExpanded"
  | "liveExpandedRef"
  | "setLiveExpanded"
  | "expandedOnDone"
  | "turnError"
  | "setPanelTarget"
  | "selectedVersions"
  | "setSelectedVersions"
  | "deliveryRetrying"
  | "memoryCaptures"
  | "memoryUses"
  | "displayName"
  | "error"
  | "observing"
  | "approvalRefresh"
  | "taskPulse"
  | "pending"
  | "pendingBusy"
  | "draft"
  | "outgoing"
  | "setOutgoing"
  | "setDraft"
  | "executionId"
  | "liveDelegations"
  | "liveImages"
  | "stopRequested"
  | "setComposerBlocking"
  | "unknownSkill"
  | "composerBlocking"
  | "panelTarget"
  | "jumpTarget"
> & { paging: MessagePaging } & Pick<
    ConversationSessionProps,
    | "conversationId"
    | "currentConversation"
    | "replace"
    | "agents"
    | "agentCode"
    | "agentsLoading"
    | "agentsError"
    | "onRetryAgents"
  > &
  Pick<ConversationHistory, "ensureConversation"> &
  Pick<
    ConversationQueue,
    | "submit"
    | "answerCard"
    | "cancelPendingMessage"
    | "releasePendingMessages"
    | "steerPendingNow"
  > & {
    /** 서버가 대기 줄의 글로 연 turn 을 이 대화가 받게 한다(`followServerTurnOf`) */
    followServerTurn: (conversationId: string) => Promise<void>;
  } & ConversationSend &
  ConversationRetry &
  ConversationControls & {
    agentLocked: boolean;
    agentMissing: boolean;
    currentAgent: AgentView | undefined;
    /** 대화 줄이나 에이전트 목록을 아직 읽는 중이다. 머리 줄의 이름 칸을 비운다 */
    agentPending: boolean;
    /** 답 줄과 대화 머리에 그릴 그 대화의 에이전트 */
    answerAgent: AgentIdentity;
    startScreen: boolean;
    skillCommandsEnabled: boolean;
    skillNames: string[] | undefined;
    skillDescriptions: Readonly<Record<string, string>>;
    starters: ReturnType<typeof useStarterSuggestions>;
  };
