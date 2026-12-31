import { LINK_CLASS } from "@/lib/link-class";
import Link from "next/link";
import { cn } from "cn";

/**
 * 다른 작업이 사용자의 확인을 기다리며 브라우저를 붙잡고 있을 때 기다리는 줄 아래에 붙는 안내다. 그
 * 작업의 대화로 가는 링크만 둔다(browser-single-screen 스펙 REQ6). 열 수 없는 대화면 링크를 그리지 않는다.
 */
export function HeldWaitNote({
  conversationId,
  text = null,
  className,
}: {
  /** 브라우저를 붙잡은 작업의 대화 공개 번호다 */
  conversationId: string | null;
  /** 안내 글이다. 줄이 이미 그 글을 보이면 비워 링크만 그린다 */
  text?: string | null;
  /** 안내를 감싼 줄의 자리(들여쓰기, 위 간격)다 */
  className?: string;
}) {
  if (text === null && conversationId === null) return null;
  return (
    <span
      data-testid="held-wait-note"
      className={cn(
        "flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground",
        className,
      )}
    >
      {text !== null ? <span>{text}</span> : null}
      {conversationId !== null ? (
        <Link
          data-testid="held-wait-link"
          href={`/chat/${conversationId}`}
          className={cn(LINK_CLASS, "inline-flex min-h-11 items-center")}
        >
          그 대화 열기
        </Link>
      ) : null}
    </span>
  );
}

/** 도는 답의 기다리는 줄에 붙이는 안내 글이다. 하위 작업 줄은 서버가 준 같은 글을 줄에 이미 보인다 */
export const HELD_WAIT_TEXT =
  "다른 작업이 확인을 기다리며 브라우저를 붙잡고 있어요";

/** 같은 공개 번호를 가진 진행 중 대화 제목만 안내 글로 쓴다. */
export function heldWaitText(
  conversationId: string | null,
  title?: string | null,
): string {
  return conversationId && title?.trim()
    ? `‘${title}’ 대화의 작업이 확인을 기다리며 브라우저를 붙잡고 있어요`
    : HELD_WAIT_TEXT;
}
