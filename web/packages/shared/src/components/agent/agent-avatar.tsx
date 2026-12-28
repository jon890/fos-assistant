"use client";

import { createContext, useContext } from "react";
import { cn } from "cn";
import { avatarTintClass } from "../../lib/agent-badge.ts";
import type { AvatarMood, AvatarMotion } from "../../lib/avatar-look.ts";
import type { AgentIdentity } from "./agent-badge";
import { AvatarFigure } from "./avatar-figure";

const PrimaryAgentContext = createContext<string | null>(null);

/**
 * 기본 비서의 code 를 캐릭터에 알린다. 카드와 결과 줄의 이름표 값에는 기본 비서인지가 없어 code 로 비교한다
 * (docs/features/chat/agent-avatar/design.md 의 DECISION12). 모르면 null 이고 모든 캐릭터를 전문 에이전트로 그린다.
 */
export const PrimaryAgentProvider = PrimaryAgentContext.Provider;

/**
 * 에이전트 하나의 캐릭터다(docs/features/chat/agent-avatar/spec.md 의 DECISION1, DECISION27, design.md 의 「캐릭터 색과 배지(PR3)」).
 *
 * <p>그림은 사용자가 고른 아바타 팩이다. 기본 비서는 팩의 본래 색 그대로다. 그 밖의 에이전트는 이름표와 같은 색으로 칠하고 왼쪽 위에 고른 이모지 배지를 단다. 이모지를 고르지 않았으면
 * 배지 없는 색 캐릭터다(docs/features/chat/assistant-presence/spec.md 의 DECISION5, DECISION7). 이름 첫 글자는 그리지 않는다.
 * 기본 비서인지는 `primary` 를 주면 그 값을, 아니면 대화 화면의 문맥(`PrimaryAgentProvider`)을 따른다(assistant-presence 설계 DECISION11).
 * 크기는 놓이는 자리가 `className` 으로 정한다. `data-testid` 는 PR2 의 얼굴처럼 `data-mood` 가 있는 그림에 단다. 그림과 배지는 읽기 프로그램에 숨긴다. 이름은 옆 글이 말한다(스펙 DECISION16).
 */
export function AgentAvatar({
  agent,
  primary: primaryProp,
  mood,
  motion,
  className,
  "data-testid": testId,
}: {
  agent: AgentIdentity;
  /** 기본 비서인가. 대화 화면 밖(목록, 설정)이 준다. 주지 않으면 문맥의 기본 비서 code 와 비교한다 */
  primary?: boolean;
  mood: AvatarMood;
  motion: AvatarMotion;
  className?: string;
  "data-testid"?: string;
}) {
  const primaryCode = useContext(PrimaryAgentContext);
  const primary =
    primaryProp ?? (agent.code !== null && agent.code === primaryCode);
  return (
    <span
      aria-hidden="true"
      data-primary={primary ? "true" : undefined}
      className={cn(
        "agent-avatar",
        primary ? null : avatarTintClass(agent.color, agent.code),
        className,
      )}
    >
      <AvatarFigure
        data-testid={testId}
        mood={mood}
        motion={motion}
        name={agent.name}
        className="size-full"
      />
      {primary || !agent.icon ? null : (
        <span data-testid="agent-avatar-badge" className="agent-avatar-badge">
          {agent.icon}
        </span>
      )}
    </span>
  );
}
