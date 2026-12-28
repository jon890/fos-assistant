"use client";

import type { ReactNode } from "react";
import { cn } from "cn";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import type { AgentIdentity } from "@/components/agent/agent-badge";
import { agentLabel } from "@/lib/format";
import {
  AssistantPresence,
  PresenceVeil,
} from "@/components/shell/assistant-presence";
import type {
  PresenceFloat,
  ShellPresence,
} from "@/components/shell/chat-chrome";
import type { FaceLook } from "@/lib/avatar-look";

type Props = {
  answerAgent: AgentIdentity;
  agentLocked: boolean;
  agentMissing: boolean;
  /** 목록에서 찾은 대화 에이전트의 이름이다. 목록에 없으면 undefined, 대화나 목록을 아직 읽는 중이면 null 이다 */
  agentName: string | null | undefined;
  /** 이름 아래 위 막대 한 줄이다. 셀 것이 없으면 null 이다 */
  progress: ReactNode;
  /** 기본 대화는 휴대폰에서 머리 줄을 숨기고 위 막대가 같은 줄을 보인다(single-chat-ui spec REQ6) */
  hideOnMobile: boolean;
  /** 기본 대화다. 왼쪽 위에 비서 묶음을 둔다(assistant-presence spec REQ3) */
  room?: boolean;
  /** 기본 대화의 이름 아래 한 줄이다. 대화 화면이 상태 줄, 지금 하는 일, 맡긴 일 한 줄 가운데 하나를 골랐다 */
  line?: ReactNode;
  /** 기본 비서에게 지은 이름이다. 기본 대화에서만 그린다. 짓기 전이면 null 이다(assistant-presence spec DECISION12) */
  assistantName?: string | null;
  /** 기본 대화의 비서 얼굴 모습이다. 위 막대 얼굴과 같다(assistant-presence spec REQ4) */
  face?: FaceLook;
  /** 기본 대화의 가운데 묶음을 보일지다. 위 막대와 같은 값이다 */
  presence?: ShellPresence;
  /** 기본 대화의 위쪽 배치와 누르는 동작이다. 위 막대와 같은 값이다 */
  float?: PresenceFloat;
};

/**
 * 메시지가 있는 대화와 기본 대화의 머리 줄이다(docs/features/chat/app-shell/spec.md 의 REQ10, single-chat-ui design 「위 막대 한 줄」).
 * 대화의 에이전트는 바뀌지 않는다.
 */
export function ConversationHeader(props: Props) {
  return props.room ? <RoomHeader {...props} /> : <AgentHeader {...props} />;
}

/**
 * 기본 대화의 위쪽이다. 머리 줄 없이 대화가 위 끝까지 올라가고, 위쪽 84px 만 바탕색 그러데이션으로 옅게 덮은 위에
 * 왼쪽 위에 비서 묶음이 떠 있다. 가운데에는 메뉴가 떠 있다(docs/features/platform/ui-redesign/spec.md 의 DECISION12). 오른쪽 위에 떠 있던 「할 일」 단추는
 * 없앴고 메인 내비게이션의 「할 일」 곳이 대신한다(todo-screen spec REQ6, 사용자 2026-12-05).
 * 레이아웃 흐름 밖이라 대화 영역을 밀어내지 않고, 묶음이 아닌 곳은 누르기를 대화로 통과시킨다. 메뉴 아래 끝보다 이름이 낮아
 * 이름과 한 줄이 길어도 메뉴와 겹치지 않는다. 이력을 읽는 동안과 새 대화 화면(`start`)은 묶음을 그리지 않는다(스펙 DECISION21).
 */
function RoomHeader({
  answerAgent,
  hideOnMobile,
  line = null,
  assistantName = null,
  face,
  presence = "pending",
  float,
}: Props) {
  return (
    <div
      data-testid="header-bar"
      className={cn(
        "pointer-events-none absolute inset-x-0 top-0 z-30 h-[84px]",
        hideOnMobile && "max-md:hidden",
      )}
    >
      {presence === "start" ? null : <PresenceVeil />}
      {presence === "shown" && face ? (
        <AssistantPresence
          data-testid="header-presence"
          className="absolute top-[calc(0.5rem+var(--presence-drop,0px))] left-0 max-w-[min(20rem,calc(100%-3rem))]"
          align="start"
          look={face}
          // 목록에서 온 `assistantName` 은 목록을 읽기 전과 비서가 꺼졌을 때 비어, 얼굴은 답 줄과 같은 대화 줄의 이름을 쓴다.
          name={answerAgent.name}
          title={assistantName}
          line={line}
          onOpen={float?.onOpen}
          faceTestId="header-assistant-face"
          titleTestId="header-assistant-name"
        />
      ) : null}
    </div>
  );
}

/** 기본 대화가 아닌 대화의 머리 줄이다. 그 대화의 이름표와 이름, 이름 아래 맡긴 일 한 줄을 둔다 */
function AgentHeader({
  answerAgent,
  agentLocked,
  agentMissing,
  agentName,
  progress,
  hideOnMobile,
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
        <AgentAvatar
          agent={answerAgent}
          mood="idle"
          motion="still"
          className="size-6"
        />
        <div className="flex min-h-8 min-w-0 flex-col justify-center">
          {/* 읽는 중에는 이름 칸을 그리지 않는다. 모르는 동안 "등록된 에이전트가 없어요" 가 잠깐 보이지 않게 한다 */}
          {agentName === null ? null : (
            <div
              data-testid="conversation-agent-name"
              className="flex min-w-0 items-center gap-2"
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
    </div>
  );
}
