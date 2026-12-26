"use client";

/**
 * 대화 화면은 두 겹이다.
 *
 * <p>`ChatPanel` 은 에이전트 목록, 새 대화에서 고른 에이전트, 지금 대화의 식별자, 대화 상태를 몇 번째로
 * 만들었는지를 갖는다. 경로가 바뀔 때 Next.js 가 새로 만든다.
 *
 * <p>`ConversationSession` 은 메시지, 보내는 중인 turn, 작업 과정, 옆 패널, 오류 문구, 쓰던 글, 입력창과
 * 올린 사진, 대기 줄, 대화 단위 SSE 연결을 갖는다. `ChatPanel` 이 `key` 를 올릴 때 새로 만들어진다.
 *
 * <p>`key` 는 받은 대화 식별자가 다른 대화로 바뀌었을 때만 올린다. 대화 식별자가 새로 생긴 것은 여기 들지 않는다.
 * 그때 새로 만들면 흘러오던 답과 올리던 사진을 잃는다. 대화는 기본 대화 하나라 「새 대화」 는 없다.
 */

import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
} from "react";
import { ConversationSession } from "./chat/conversation-session";
import { useRouter } from "next/navigation";
import { requestConversation, type Conversation } from "@/lib/conversation";
import { fetchChatAgents } from "@/lib/chat-api";
import { primaryCode, type AgentView } from "@/lib/agent";
import { Button } from "@/components/ui/button";

export function ChatPanel({
  initialConversationId,
}: {
  initialConversationId: string | null;
}) {
  const [agents, setAgents] = useState<AgentView[]>([]);
  const [agentsError, setAgentsError] = useState(false);
  const agentsRequest = useRef(0);
  const agentsInFlight = useRef<number | null>(null);
  const [agentsLoading, setAgentsLoading] = useState(true);
  const [agentCode, setAgentCode] = useState<string>("");
  /** `generation` 은 `ConversationSession` 의 `key` 다. 올리면 대화별 상태가 모두 새로 만들어진다 */
  const [session, setSession] = useState({
    generation: 0,
    initialConversationId,
  });
  const [conversationId, setConversationId] = useState<string | null>(
    initialConversationId,
  );
  const [seenInitialId, setSeenInitialId] = useState(initialConversationId);

  // 응답을 기다리는 동안 사진이나 메시지로 대화가 생겨도 그 에이전트를 유지한다.
  const activeConversationId = useRef(conversationId);
  useLayoutEffect(() => {
    activeConversationId.current = conversationId;
  }, [conversationId]);

  const readAgents = useCallback(async (): Promise<void> => {
    if (agentsInFlight.current !== null) return;
    const request = ++agentsRequest.current;
    agentsInFlight.current = request;
    const valid = () => agentsRequest.current === request;
    const fetching = Promise.resolve().then(fetchChatAgents);
    // 외부 요청의 비동기 처리에서 읽기 상태와 결과를 반영한다.
    return Promise.resolve()
      .then(async () => {
        if (valid()) {
          setAgentsLoading(true);
          setAgentsError(false);
        }
        const response = await fetching;
        if (!response.ok) throw new Error("에이전트 목록 읽기 실패");
        const data: AgentView[] = await response.json();
        if (!Array.isArray(data)) throw new Error("에이전트 목록 형식 오류");
        if (!valid()) return;
        setAgents(data);
        // 새 대화는 늘 기본 비서다(docs/features/chat/assistant-hub/spec.md 의 REQ4). `?agent=` 는 읽지 않는다.
        if (activeConversationId.current === null)
          setAgentCode(primaryCode(data));
      })
      .catch(() => {
        if (valid()) setAgentsError(true);
      })
      .finally(() => {
        if (valid()) {
          agentsInFlight.current = null;
          setAgentsLoading(false);
        }
      });
  }, []);

  useEffect(() => {
    void readAgents();
    return () => {
      // Strict Mode의 다음 setup과 화면 이동 뒤 응답을 이전 요청에서 분리한다.
      ++agentsRequest.current;
      agentsInFlight.current = null;
    };
  }, [readAgents]);

  const router = useRouter();
  const [conversation, setConversation] = useState<Conversation>();
  const [failedConversationId, setFailedConversationId] = useState<
    string | null
  >(null);
  const conversationRequest = useRef(0);
  const refresh = useCallback(async () => {
    const id = activeConversationId.current;
    if (!id) return;
    const request = ++conversationRequest.current;
    const current = () =>
      conversationRequest.current === request &&
      activeConversationId.current === id;
    try {
      const response = await requestConversation(id);
      if (!response.ok) {
        const error =
          response.status === 404
            ? ((await response.json()) as { code?: string })
            : null;
        if (current()) {
          if (error?.code === "CONVERSATION_NOT_FOUND") router.replace("/");
          else setFailedConversationId(id);
        }
        return;
      }
      const row = (await response.json()) as Conversation;
      if (!current()) return;
      if (row.id !== id || row.purpose !== "ROOM") {
        router.replace("/");
        return;
      }
      setConversation(row);
      setFailedConversationId(null);
    } catch {
      if (current()) setFailedConversationId(id);
    }
  }, [router]);
  useEffect(() => {
    void refresh();
    return () => {
      ++conversationRequest.current;
    };
  }, [conversationId, refresh]);
  const replace = useCallback((row: Conversation) => {
    if (activeConversationId.current !== row.id) return;
    ++conversationRequest.current;
    setConversation(row);
    setFailedConversationId(null);
  }, []);
  const currentConversation =
    conversation?.id === conversationId ? conversation : undefined;
  // 대화 줄이 바뀌면 그리는 중에 그 대화의 에이전트로 맞춘다. 처음 그릴 때 이미 줄이 있으면 그때도 맞춘다.
  const [seenConversation, setSeenConversation] =
    useState<typeof currentConversation>(undefined);
  if (seenConversation !== currentConversation) {
    setSeenConversation(currentConversation);
    if (currentConversation) setAgentCode(currentConversation.agentCode ?? "");
  }

  if (seenInitialId !== initialConversationId) {
    setSeenInitialId(initialConversationId);
    if (initialConversationId !== null) {
      setSession((previous) => ({
        generation: previous.generation + 1,
        initialConversationId,
      }));
      setConversationId(initialConversationId);
    }
  }
  return (
    <div className="flex h-full min-h-0 flex-col">
      {failedConversationId !== null &&
        failedConversationId === conversationId && (
          <div
            role="alert"
            className="flex shrink-0 items-center justify-between gap-2 px-2 pt-(--menu-top) text-sm"
          >
            대화 정보를 읽지 못했어요.
            <Button
              type="button"
              variant="ghost"
              size="sm"
              onClick={() => void refresh()}
            >
              대화 정보 다시 읽기
            </Button>
          </div>
        )}
      <div className="min-h-0 flex-1">
        {(session.initialConversationId === null || currentConversation) && (
          <ConversationSession
            key={session.generation}
            initialConversationId={session.initialConversationId}
            conversationId={conversationId}
            onConversationIdChange={setConversationId}
            agents={agents}
            agentsLoading={agentsLoading}
            agentsError={agentsError}
            onRetryAgents={() => void readAgents()}
            agentCode={agentCode}
            currentConversation={currentConversation}
            refresh={refresh}
            replace={replace}
          />
        )}
      </div>
    </div>
  );
}
