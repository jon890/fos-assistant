"use client";

import type { ReactNode } from "react";
import { cn } from "cn";
import { AgentBadge, type AgentIdentity } from "@/components/agent/agent-badge";
import { agentLabel } from "@/lib/format";
import { AssistantFace } from "@/components/shell/assistant-face";
import type { FaceLook } from "@/lib/jelly-mood";

type Props = {
  answerAgent: AgentIdentity;
  agentLocked: boolean;
  agentMissing: boolean;
  /** 목록에서 찾은 대화 에이전트의 이름이다. 목록에 없으면 undefined, 대화나 목록을 아직 읽는 중이면 null 이다 */
  agentName: string | null | undefined;
  /** 이름 아래 위 막대 한 줄이다. 셀 것이 없으면 null 이다 */
  progress: ReactNode;
  /** 오른쪽 끝의 「할 일」 단추다 */
  entry: ReactNode;
  /** 기본 대화는 휴대폰에서 머리 줄을 숨기고 위 막대가 같은 줄을 보인다(single-chat-ui spec REQ6) */
  hideOnMobile: boolean;
  /** 기본 대화다. 이름표와 에이전트 이름 대신 상태 줄을 둔다(chat-service-connection spec REQ13) */
  room?: boolean;
  /** 상태 줄이다. 기본 대화에서만 그린다. 셀 것이 없으면 null 이다 */
  status?: ReactNode;
  /** 기본 비서에게 지은 이름이다. 기본 대화에서만 그린다. 짓기 전이면 null 이다(agent-avatar spec REQ2, DECISION13) */
  assistantName?: string | null;
  /** 기본 대화의 비서 얼굴 모습이다. 위 막대 얼굴과 같다(agent-avatar spec REQ6, DECISION13) */
  face?: FaceLook;
};

/**
 * 메시지가 있는 대화와 기본 대화의 머리 줄이다. 그 대화의 이름표와 이름, 이름 아래 맡긴 일 한 줄, 오른쪽 끝 「할 일」 단추를 둔다
 * (docs/features/chat/app-shell/spec.md 의 REQ10, single-chat-ui design 「위 막대 한 줄」). 대화의 에이전트는 바뀌지 않는다.
 */
export function ConversationHeader({
  answerAgent,
  agentLocked,
  agentMissing,
  agentName,
  progress,
  entry,
  hideOnMobile,
  room = false,
  status = null,
  assistantName = null,
  face,
}: Props) {
  return (
    <div
      className={cn(
        "flex min-w-0 items-center gap-3 border-b border-border pb-3",
        hideOnMobile && "max-md:hidden",
      )}
    >
      <div
        className={cn(
          "flex min-w-0 flex-1 items-center gap-3 overflow-hidden",
          "text-xs text-muted-foreground",
        )}
      >
        {/* 좁은 화면의 잠긴 대화는 글자를 숨기고 이름표만 보인다. 이름은 읽기 프로그램에 남긴다(spec 의 DECISION15) */}
        {room ? null : <AgentBadge agent={answerAgent} size="sm" />}
        {/* 기본 대화는 이름 앞에 비서 얼굴을 둔다. 상태 줄이 보이는 동안에도 얼굴은 남는다(agent-avatar spec DECISION13, DECISION20) */}
        {room ? (
          <AssistantFace look={face} data-testid="header-assistant-face" />
        ) : null}
        <div
          data-testid={room ? "conversation-status" : undefined}
          className="group/head flex min-h-8 min-w-0 flex-col justify-center"
        >
          {/* 브라우저 상태 줄이 보이는 동안은 그 줄이 이름 자리를 쓴다(chat-service-connection spec DECISION48) */}
          {room && assistantName ? (
            <span
              data-testid="header-assistant-name"
              className="min-w-0 truncate text-sm font-medium text-foreground group-has-[[data-status-line]]/head:hidden"
            >
              {assistantName}
            </span>
          ) : null}
          {room ? status : null}
          {/* 읽는 중에는 이름 칸을 그리지 않는다. 모르는 동안 "등록된 에이전트가 없어요" 가 잠깐 보이지 않게 한다 */}
          {agentName === null ? null : (
            <div
              data-testid="conversation-agent-name"
              className={room ? "hidden" : "flex min-w-0 items-center gap-2"}
            >
              <span
                className={agentLocked ? "shrink-0 max-md:hidden" : "shrink-0"}
              >
                에이전트
              </span>
              <span
                className={agentLocked ? "truncate max-md:sr-only" : "truncate"}
                title={agentMissing ? agentLabel(null) : agentName}
              >
                {agentMissing
                  ? agentLabel(null)
                  : (agentName ?? "등록된 에이전트가 없어요")}
              </span>
            </div>
          )}
          {progress}
        </div>
      </div>
      {entry}
    </div>
  );
}
