"use client";

import { forwardRef, type CSSProperties, type ReactNode } from "react";
import { cn } from "cn";

/**
 * 답 아래 카드가 함께 쓰는 틀이다. 머리(사이트나 서비스 이름과 상태 한 줄), 내용 자리, 단추 자리를 갖는다.
 * 로그인 카드, 넘기기 카드, 브라우저 카드가 이 틀을 쓴다(docs/features/connectors/chat-service-connection/design.md 의 「PR5 카드 틀과 이름」).
 * 로그인 카드는 머리를 서비스 색 띠(`head`)로 바꿔 그린다(docs/features/browser/in-chat-login/design.md 의 「로그인 카드 모양(시안 B)」).
 */
export const ChatCardFrame = forwardRef<
  HTMLElement,
  {
    /** 머리의 굵은 줄이다 */
    title?: ReactNode;
    /** 기본 머리 대신 그릴 머리다. 있으면 `title` 과 `status` 를 그리지 않는다 */
    head?: ReactNode;
    /** 머리의 작은 줄이다. 사이트나 서비스 이름, 또는 상태 한 줄이다 */
    status?: ReactNode;
    /** 화면 읽기 프로그램이 읽는 자리다. 맨 앞에 그려, 머리와 내용이 바뀌어도 같은 요소로 남는다 */
    announcer?: ReactNode;
    /** 내용 자리다 */
    children?: ReactNode;
    /** 단추 자리다. 없으면 그리지 않는다 */
    actions?: ReactNode;
    label?: string;
    testId?: string;
    /** 접고 펼치는 카드면 펼친 상태를 `data-expanded` 로 남긴다 */
    expanded?: boolean;
    className?: string;
    /** 카드 안 부품이 읽을 CSS 변수다. 로그인 카드의 서비스 색이 여기 온다 */
    style?: CSSProperties;
    /** 넘기기 카드면 그 넘기기 번호를 `data-handoff-card` 로 남긴다. 대화 흐름의 카드로 가기가 그 카드를 찾는다 */
    handoffId?: string;
  }
>(function ChatCardFrame(
  {
    title,
    head,
    status,
    announcer,
    children,
    actions,
    label,
    testId,
    expanded,
    className,
    style,
    handoffId,
  },
  ref,
) {
  return (
    <section
      ref={ref}
      aria-label={label}
      data-testid={testId}
      data-expanded={expanded}
      data-card-frame=""
      data-handoff-card={handoffId}
      style={style}
      className={cn(
        "flow-card space-y-2 rounded-lg border border-border bg-card p-3 text-sm text-card-foreground",
        className,
      )}
    >
      {announcer}
      {head ?? (
        <div className="min-w-0">
          <h3 className="truncate text-sm font-semibold">{title}</h3>
          {status ? (
            <p className="truncate text-xs text-muted-foreground">{status}</p>
          ) : null}
        </div>
      )}
      {children}
      {actions ? (
        <div className="flex flex-wrap gap-x-2 gap-y-3">{actions}</div>
      ) : null}
    </section>
  );
});
