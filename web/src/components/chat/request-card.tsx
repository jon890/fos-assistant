"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { cn } from "cn";

/** 끝난 요청 카드가 접히는 시간(ms)이다. 클래스의 `duration-300` 과 같다. */
const CLOSE_MS = 300;

/**
 * 요청 하나의 카드 자리다. 그 답의 브라우저 그림 카드나 로그인, 넘기기 카드 가운데 지금 단계 하나를 담는다.
 * `closing` 이 참이 되면 높이와 투명도를 줄여 미끄러지듯 접은 뒤 `onClosed` 를 부른다. 끝났다는 줄은 남기지 않는다.
 * 동작은 `docs/features/connectors/chat-service-connection/spec.md` 의 DECISION97 부터 DECISION99 가 갖는다.
 *
 * <p>상태 줄이 이 자리로 옮겨 가도록 `data-browser-card-execution` 을 단다.
 */
export function RequestCard({
  executionId,
  closing,
  onClosed,
  children,
}: {
  executionId: number;
  closing: boolean;
  onClosed(): void;
  children: ReactNode;
}) {
  // 처음 그린 뒤 한 프레임 지나 접어야 펼친 높이에서 줄어드는 움직임이 보인다.
  const [folding, setFolding] = useState(false);
  // 부르는 쪽이 그릴 때마다 새 함수를 넘겨도 접기 시계를 다시 시작하지 않는다.
  const closed = useRef(onClosed);
  useEffect(() => {
    closed.current = onClosed;
  });
  useEffect(() => {
    if (!closing) return;
    const frame = window.requestAnimationFrame(() => setFolding(true));
    const timer = window.setTimeout(() => closed.current(), CLOSE_MS);
    return () => {
      window.cancelAnimationFrame(frame);
      window.clearTimeout(timer);
    };
  }, [closing]);
  const folded = closing && folding;

  return (
    <div
      data-testid="request-card"
      data-request-card={executionId}
      data-browser-card-execution={executionId}
      data-closing={closing ? "true" : undefined}
      className={cn(
        "grid transition-[grid-template-rows,opacity] duration-300 ease-out motion-reduce:transition-none",
        folded ? "grid-rows-[0fr] opacity-0" : "grid-rows-[1fr] opacity-100",
      )}
    >
      <div className={cn("min-h-0", closing && "overflow-hidden")}>
        {children}
      </div>
    </div>
  );
}
