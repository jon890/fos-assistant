import { cn } from "cn";
import type { AvatarMood, AvatarMotion } from "../../lib/avatar-look.ts";

/** 아바타 팩의 그림 하나가 받는 값이다. 모든 팩이 같은 값을 받아 놓는 자리가 팩을 구분하지 않는다 */
export type AvatarFigureProps = {
  mood: AvatarMood;
  motion: AvatarMotion;
  /**
   * 그리는 비서나 에이전트의 이름이다. 이름마다 다른 모습을 그리는 팩만 본다. 이름을 짓기 전이거나 견본이면 비우고,
   * 그때의 모습은 `src/avatars/name-seed.ts` 가 정한다.
   */
  name?: string | null;
  /** 크기다. 놓이는 자리가 정한다 */
  className?: string;
  "data-testid"?: string;
};

/**
 * 모든 아바타 팩의 그림이 쓰는 바탕이다(docs/features/chat/assistant-avatars/design.md 의 「그림의 바탕」).
 *
 * <p>64×64 자리에 상태와 움직임을 `data-mood` 와 `data-motion` 으로 알리고, 팩의 스타일은 `data-avatar-pack` 으로 자기 그림만 고른다.
 * 움직임 줄이기는 `globals.css` 가 `.avatar-figure` 를 보고 모든 팩에서 멈춘다. 꾸밈 그림이라 읽기 프로그램에는 숨긴다.
 * 상태는 옆의 글이 알린다(agent-avatar 스펙 DECISION16).
 */
export function AvatarCanvas({
  pack,
  mood,
  motion,
  className,
  "data-testid": testId,
  children,
}: AvatarFigureProps & {
  /** 이 그림을 가진 팩의 저장 이름이다 */
  pack: string;
  children: React.ReactNode;
}) {
  return (
    <svg
      viewBox="0 0 64 64"
      aria-hidden="true"
      focusable="false"
      data-testid={testId}
      data-avatar-pack={pack}
      data-mood={mood}
      data-motion={motion}
      className={cn("avatar-figure shrink-0", className)}
    >
      {children}
    </svg>
  );
}
