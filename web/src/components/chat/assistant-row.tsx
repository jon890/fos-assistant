"use client";

import { createContext, useContext } from "react";
import { cn } from "cn";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import {
  AnswerAgentProvider,
  useAnswerAgent,
  type AgentIdentity,
} from "@/components/agent/agent-badge";

/** 이 답 줄이 기본 비서의 이름을 숨겼는가. 맡김 줄이 앞 이름을 뺄 때 읽는다 */
const AnswerNameHidden = createContext(false);

export function useAnswerNameHidden(): boolean {
  return useContext(AnswerNameHidden);
}

/** 답을 쓰는 에이전트의 이름표와 이름을 먼저 그리고, 그 아래 칸에 기다림 점이나 작업 과정이나 답을 받는다. */
export function AssistantRow({
  header,
  children,
  className,
  agent: answeredBy,
  room = false,
  ...props
}: React.ComponentProps<"li"> & {
  /** 이름 옆에 두는 것이다. 보낸 시각이 여기 온다 */
  header?: React.ReactNode;
  /** `@` 로 맡긴 답처럼 대화의 에이전트가 아닌 에이전트가 쓴 답이면 그 에이전트다. 안쪽의 맡긴 줄도 이 이름으로 그린다 */
  agent?: AgentIdentity;
  /** 기본 대화의 답이다. 대화의 에이전트(기본 비서)가 쓴 답이면 이름표와 이름을 그리지 않는다 */
  room?: boolean;
}) {
  const conversationAgent = useAnswerAgent();
  // 기본 대화에서 기본 비서가 쓴 답이면 이름표와 이름을 그리지 않는다(chat-service-connection spec REQ13)
  const hideName = room && answeredBy === undefined;
  const agent = answeredBy ?? conversationAgent;
  return (
    <AnswerAgentProvider value={agent}>
      <AnswerNameHidden.Provider value={hideName}>
        <li
          className={cn(
            "group grid min-w-0 gap-2",
            hideName ? "grid-cols-1" : "grid-cols-[2rem_minmax(0,1fr)]",
            className,
          )}
          {...props}
        >
          {hideName ? null : (
            <AgentAvatar
              agent={agent}
              mood="idle"
              motion="still"
              className="size-8"
            />
          )}
          <div className="min-w-0">
            <div className="mb-1 flex min-h-8 min-w-0 items-center gap-2">
              {hideName ? null : (
                <span
                  data-testid="answer-agent-name"
                  className="truncate text-sm font-medium"
                >
                  {agent.name}
                </span>
              )}
              {header}
            </div>
            {children}
          </div>
        </li>
      </AnswerNameHidden.Provider>
    </AnswerAgentProvider>
  );
}
