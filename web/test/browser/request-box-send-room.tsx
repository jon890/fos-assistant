import { useRef, useState } from "react";
import { flushSync } from "react-dom";
import { createRoot, type Root } from "react-dom/client";
import { AvatarFigureProvider } from "@/components/agent/avatar-figure";
import { MessageList } from "@/components/chat/message-list";
import type { Turn } from "@/components/chat/message-types";
import { useConversationSend } from "@/components/chat/use-conversation-send";

/*
 * request-box.spec.ts 가 질문 카드의 답을 보내는 길을 서버 없이 띄운다.
 * 목록은 제품 코드이고, 보내기는 `useConversationSend` 다. 전송 요청은 테스트가 끝내지 않는다.
 */

const PAGING = {
  pages: { ranges: [] },
  edges: [],
  edgeStatus: {},
  tailStart: 1,
  openFailed: false,
  clearJump() {},
  loadEdge() {},
  moveTo() {},
} as never;

const ignore = () => {};

let root: Root | null = null;

function SendList({ turns }: { turns: Turn[] }) {
  const [live, setLive] = useState(turns);
  const [sending, setSending] = useState(false);
  const sentTurnToken = useRef<string | null>(null);
  const liveExpandedRef = useRef(false);
  const currentExecutionId = useRef<number | null>(null);
  const conversationIdRef = useRef<string | null>("conversation");
  const { send } = useConversationSend({
    draft: "",
    sending,
    selectionVersion: { current: 0 },
    turns: live,
    sentTurnToken,
    setSending,
    setError: ignore,
    reportTurnError: ignore,
    reportComposerTurnError: ignore,
    clearTurnFailure: ignore,
    setUnknownSkill: ignore,
    setDraft: ignore,
    setActivity: ignore,
    setLiveExpanded: ignore,
    liveExpandedRef,
    setExpandedOnDone: ignore,
    currentExecutionId,
    setExecutionId: ignore,
    setStopRequested: ignore,
    setTurns: setLive,
    conversationIdRef,
    refresh: ignore,
    conversationId: "conversation",
    agentCode: "assistant",
    refreshMessages: async () => {},
    settleInterruptedStream: async () => "missing" as never,
    queueMessage: async () => false,
    assignConversationId: ignore,
    ensureConversation: async () => "conversation",
    consumeTurnStream: async () => {},
    readFinishedTurn: async () => {},
    finishSentTurn: async () => {},
  });
  return (
    <AvatarFigureProvider value={() => null}>
      <MessageList
        turns={live}
        outgoing={null}
        loading={false}
        sending={sending}
        activity={null}
        conversationId={null}
        liveExpanded={false}
        onLiveExpandedChange={ignore}
        expandedOnDone={null}
        turnError={null}
        onOpenSaved={ignore}
        onOpenLive={ignore}
        onRetry={ignore}
        selectedVersions={{}}
        onVersionChange={ignore}
        onOpenArtifact={ignore}
        skillCommandChips={false}
        onAnswer={(text, _replyTo, askMessageId) => {
          void send(
            [],
            text,
            undefined,
            undefined,
            undefined,
            askMessageId === null ? undefined : { askMessageId },
          );
        }}
        tasksVersion=""
        cardsVersion=""
        waitingVersion=""
        paging={PAGING}
        jumpTarget={null}
      />
    </AvatarFigureProvider>
  );
}

const sendRoom = {
  /** 카드가 열린 대화를 띄운다. 선택지를 누르면 제품의 보내기가 낙관적 줄을 더한다 */
  open(turns: Turn[]) {
    root?.unmount();
    root = createRoot(document.getElementById("room")!);
    flushSync(() => root!.render(<SendList turns={turns} />));
  },
};

declare global {
  interface Window {
    sendRoom: typeof sendRoom;
  }
}
window.sendRoom = sendRoom;
