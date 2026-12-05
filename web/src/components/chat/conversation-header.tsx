"use client";

import type { ReactNode } from "react";
import { cn } from "cn";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import type { AgentIdentity } from "@/components/agent/agent-badge";
import { agentLabel } from "@/lib/format";
import {
  AssistantPresence,
  PresenceFade,
} from "@/components/shell/assistant-presence";
import type {
  PresenceFloat,
  ShellPresence,
} from "@/components/shell/chat-chrome";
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
  /** 기본 대화다. 가운데에 비서 묶음을 둔다(assistant-presence spec REQ3) */
  room?: boolean;
  /** 기본 대화의 이름 아래 한 줄이다. 대화 화면이 상태 줄, 지금 하는 일, 맡긴 일 한 줄 가운데 하나를 골랐다 */
  line?: ReactNode;
  /** 기본 비서에게 지은 이름이다. 기본 대화에서만 그린다. 짓기 전이면 null 이다(assistant-presence spec DECISION12) */
  assistantName?: string | null;
  /** 기본 대화의 비서 얼굴 모습이다. 위 막대 얼굴과 같다(assistant-presence spec REQ4) */
  face?: FaceLook;
  /** 기본 대화의 가운데 묶음을 보일지다. 위 막대와 같은 값이다 */
  presence?: ShellPresence;
  /** 기본 대화의 가운데 묶음 모양과 누르는 동작이다. 위 막대와 같은 값이다 */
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
 * 기본 대화의 머리 줄이다. 예전 높이(45px, 단추 32px 와 아래 여백, 선) 한 줄로 오른쪽 끝에 「할 일」 단추를 둔다.
 * 가운데 비서 묶음은 레이아웃 흐름 밖에서 머리 줄 위에 겹쳐 띄워 대화 영역을 밀어내지 않는다
 * (docs/features/chat/assistant-presence/spec.md 의 DECISION25). 좌우에 같은 폭을 비워 묶음의 가운데가 머리 줄 가운데와 같다.
 * 이력을 읽는 동안과 새 대화 화면(`start`)은 묶음을 그리지 않는다(스펙 DECISION21). 높이는 묶음과 상관없이 같다.
 */
function RoomHeader({
  entry,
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
        "relative flex min-w-0 items-center justify-end border-b border-border pb-3",
        hideOnMobile && "max-md:hidden",
      )}
    >
      {presence === "shown" && face ? (
        <>
          <PresenceFade className="h-8" />
          <AssistantPresence
            data-testid="header-presence"
            className="absolute inset-x-16 -top-4"
            look={face}
            title={assistantName}
            line={line}
            compact={float?.compact}
            onOpen={float?.onOpen}
            faceTestId="header-assistant-face"
            titleTestId="header-assistant-name"
          />
        </>
      ) : null}
      <div className="flex min-h-8 items-center justify-end">{entry}</div>
    </div>
  );
}

/** 기본 대화가 아닌 대화의 머리 줄이다. 그 대화의 이름표와 이름, 이름 아래 맡긴 일 한 줄, 오른쪽 끝 「할 일」 단추를 둔다 */
function AgentHeader({
  answerAgent,
  agentLocked,
  agentMissing,
  agentName,
  progress,
  entry,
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
      {entry}
    </div>
  );
}
