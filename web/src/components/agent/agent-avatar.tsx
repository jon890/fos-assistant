"use client";

import { createContext, useContext } from "react";
import { cn } from "cn";
import { initialOf, jellyTintClass } from "@/lib/agent-badge";
import type { JellyMood, JellyMotion } from "@/lib/jelly-mood";
import type { AgentIdentity } from "./agent-badge";
import { AgentJelly } from "./agent-jelly";

const PrimaryAgentContext = createContext<string | null>(null);

/**
 * 기본 비서의 code 를 캐릭터에 알린다. 카드와 결과 줄의 이름표 값에는 기본 비서인지가 없어 code 로 비교한다
 * (docs/features/chat/agent-avatar/design.md 의 DECISION12). 모르면 null 이고 모든 캐릭터를 전문 에이전트로 그린다.
 */
export const PrimaryAgentProvider = PrimaryAgentContext.Provider;

/**
 * 에이전트 하나의 젤리 캐릭터다(docs/features/chat/agent-avatar/spec.md 의 DECISION1, DECISION27, design.md 의 「캐릭터 색과 배지(PR3)」).
 *
 * <p>기본 비서는 살구빛 젤리 그대로다. 그 밖의 에이전트는 이름표와 같은 색으로 칠하고 왼쪽 위에 고른 이모지나 이름 첫 글자 배지를 단다.
 * 크기는 놓이는 자리가 `className` 으로 정한다. `data-testid` 는 PR2 의 얼굴처럼 `data-mood` 가 있는 그림에 단다. 그림과 배지는 읽기 프로그램에 숨긴다. 이름은 옆 글이 말한다(스펙 DECISION16).
 */
export function AgentAvatar({
  agent,
  mood,
  motion,
  className,
  "data-testid": testId,
}: {
  agent: AgentIdentity;
  mood: JellyMood;
  motion: JellyMotion;
  className?: string;
  "data-testid"?: string;
}) {
  const primaryCode = useContext(PrimaryAgentContext);
  const primary = agent.code !== null && agent.code === primaryCode;
  return (
    <span
      aria-hidden="true"
      data-primary={primary ? "true" : undefined}
      className={cn(
        "agent-avatar",
        primary ? null : jellyTintClass(agent.color, agent.code),
        className,
      )}
    >
      <AgentJelly
        data-testid={testId}
        mood={mood}
        motion={motion}
        className="size-full"
      />
      {primary ? null : (
        <span data-testid="agent-avatar-badge" className="agent-avatar-badge">
          {agent.icon || initialOf(agent.name)}
        </span>
      )}
    </span>
  );
}
