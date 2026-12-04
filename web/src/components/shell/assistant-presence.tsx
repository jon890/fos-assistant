import type { ReactNode } from "react";
import { cn } from "cn";
import { AssistantFace } from "./assistant-face";
import type { FaceLook } from "@/lib/jelly-mood";

/**
 * 위 막대와 넓은 화면 머리 줄 가운데의 비서 묶음이다(docs/features/chat/assistant-presence/spec.md 의 REQ1, REQ3).
 * 44px 얼굴, 그 아래 이름, 그 아래 한 줄 자리를 세로로 쌓는다.
 *
 * <p>한 줄 자리는 비어도 높이를 잡아, 상태 줄과 지금 하는 일, 맡긴 일 한 줄이 바뀌거나 사라져도 묶음 높이가 같다(REQ2).
 * 얼굴은 읽기 프로그램에 숨기고 이름과 한 줄은 보이는 글이다. 한 줄이 바뀔 때 따로 알리지 않는다(DECISION15).
 */
export function AssistantPresence({
  look,
  title,
  line,
  lineRef,
  faceTestId,
  titleTestId,
  "data-testid": testId,
}: {
  look: FaceLook;
  /** 얼굴 아래 이름이다. null 이면 이름 줄을 그리지 않는다 */
  title: string | null;
  /** 이름 아래 한 줄로 그릴 노드다. 위 막대는 포털 자리(`lineRef`)를 대신 쓴다 */
  line?: ReactNode;
  /** 대화 화면이 `TopBarSlot` 으로 한 줄을 넣을 자리다 */
  lineRef?(node: HTMLElement | null): void;
  faceTestId: string;
  titleTestId: string;
  "data-testid"?: string;
}) {
  return (
    <div
      data-testid={testId}
      className="flex min-w-0 flex-col items-center text-center"
    >
      <AssistantFace look={look} className="size-11" data-testid={faceTestId} />
      {title === null ? null : (
        <span
          data-testid={titleTestId}
          className="block w-full min-w-0 truncate text-sm leading-5 font-medium text-foreground"
        >
          {title}
        </span>
      )}
      <div
        ref={lineRef}
        className={cn(
          "flex h-4 w-full min-w-0 justify-center text-xs leading-4",
          "[&>*]:max-w-full",
        )}
      >
        {line}
      </div>
    </div>
  );
}
