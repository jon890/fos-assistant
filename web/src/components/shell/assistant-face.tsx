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
  className,
  "data-testid": testId = "assistant-face",
}: {
  look?: FaceLook;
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
        className="size-full"
      />
    </span>
  );
}
