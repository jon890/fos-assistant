import { cn } from "cn";
import { AgentJelly } from "@/components/agent/agent-jelly";
import { STILL_FACE, type FaceLook } from "@/lib/jelly-mood";

/**
 * 위 막대와 넓은 화면 머리 줄의 비서 얼굴이다. 답 자리와 같은 비서 젤리 캐릭터다(agent-avatar 스펙 DECISION19).
 *
 * <p>모습은 기본 대화가 답의 상태와 답 자리가 보이는지로 정한다(같은 스펙 REQ6, DECISION5). 옆에 상태 글이 없는 꾸밈이라
 * 읽기 프로그램에는 숨긴다(DECISION16).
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
      <AgentJelly mood={look.mood} motion={look.motion} className="size-7" />
    </span>
  );
}
