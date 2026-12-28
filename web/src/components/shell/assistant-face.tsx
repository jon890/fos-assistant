import { cn } from "cn";
import { AvatarFigure } from "@/components/agent/avatar-figure";
import { STILL_FACE, type FaceLook } from "@/lib/avatar-look";

/**
 * 위 막대와 넓은 화면 머리 줄의 비서 얼굴이다. 답 자리와 같은 비서 캐릭터다(agent-avatar 스펙 DECISION19).
 *
 * <p>모습은 기본 대화가 답의 상태와 확인할 일로 정한다(assistant-presence 스펙 DECISION6). 꾸밈이라 읽기 프로그램에는 숨긴다
 * (agent-avatar 스펙 DECISION16). 크기는 놓는 자리의 `className` 이 정하고 기본은 28px 다.
 */
export function AssistantFace({
  look = STILL_FACE,
  name,
  className,
  "data-testid": testId = "assistant-face",
}: {
  look?: FaceLook;
  /** 비서에게 지은 이름이다. 이름마다 다른 모습을 그리는 아바타 팩이 쓴다. 짓기 전이면 null 이다 */
  name: string | null;
  className?: string;
  "data-testid"?: string;
}) {
  return (
    <span
      data-testid={testId}
      aria-hidden="true"
      className={cn(
        "flex size-7 shrink-0 items-center justify-center",
        className,
      )}
    >
      <AvatarFigure
        mood={look.mood}
        motion={look.motion}
        name={name}
        className="size-full"
      />
    </span>
  );
}
