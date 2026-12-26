import { HeldWaitNote } from "@/components/browser/held-wait-note";
import { heldWait, type SubtaskLine } from "@/lib/work-card";

/**
 * 브라우저를 기다리는 하위 작업 줄 아래에 붙는 것이다. 다른 작업이 확인을 기다리며
 * 붙잡았으면 그 대화로 가는 링크를 그린다(browser-single-screen 스펙 REQ6). 안내 글은 줄이 이미 보인다.
 */
export function BrowserWaitRow({
  line,
  className,
}: {
  line: Pick<SubtaskLine, "state" | "progress">;
  /** 줄의 자리(들여쓰기, 위 간격)다 */
  className: string;
}) {
  const held = heldWait(line);
  return held === undefined ? null : (
    <HeldWaitNote conversationId={held} className={className} />
  );
}
