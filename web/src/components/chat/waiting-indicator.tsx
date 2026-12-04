import type { ReactNode } from "react";
import { PRIMARY_AGENT_NAME, subjectOf } from "@/lib/agent";

const DOT = "size-1.5 animate-pulse rounded-full bg-foreground-soft";

/**
 * 첫 사건을 기다리는 동안 답이 들어올 자리에 두는 점 셋이다. 높이는 답 본문 한 줄과 같다.
 *
 * <p>글과 읽기 이름은 기본 비서에게 지은 이름을 쓰고, 짓기 전이면 "비서" 다(docs/features/chat/agent-avatar/spec.md 의 REQ2, DECISION21).
 * 기본 비서 대화는 점 대신 생각 중 모습의 비서 캐릭터(`avatar`)를 둔다(같은 스펙 REQ4). 움직임 줄이기에서는 글이 캐릭터 옆에 함께 보인다(DECISION26).
 */
export function WaitingIndicator({
  assistantName = null,
  avatar = null,
}: {
  /** 기본 비서와의 대화에서 지은 이름이다. 짓기 전이거나 다른 에이전트의 대화면 null 이다 */
  assistantName?: string | null;
  /** 점 셋 대신 둘 캐릭터다. 없으면 점 셋이다 */
  avatar?: ReactNode;
}) {
  const label = `${subjectOf(assistantName ?? PRIMARY_AGENT_NAME)} 답을 준비하고 있어요.`;
  return (
    <div
      role="status"
      aria-label={label}
      data-testid="waiting-indicator"
      className="flex min-h-7 items-center gap-2 text-sm text-muted-foreground"
    >
      {avatar ?? (
        <span
          className="flex items-center gap-1 motion-reduce:hidden"
          aria-hidden="true"
        >
          <span className={DOT} />
          <span className={`${DOT} [animation-delay:150ms]`} />
          <span className={`${DOT} [animation-delay:300ms]`} />
        </span>
      )}
      <span className="hidden motion-reduce:inline">{label}</span>
    </div>
  );
}
