"use client";

import { useEffect, useRef } from "react";

/**
 * 대화 옆 자리를 쓰는 것(넘겨받은 화면, 보기 화면, 작업 과정 패널, 결과물 패널)은 한 번에 하나다. 나중에 연 것이 앞의 것을 닫고,
 * 닫아도 앞의 것은 다시 열지 않는다(`docs/features/browser/handoff-screen/README.md` 의 「정한 규칙」).
 */
let holder: { close(): void } | null = null;

/** `open` 이 참인 동안 옆 자리를 쥔다. `content` 가 바뀌면 다시 쥔다. */
export function useSideSlot(
  open: boolean,
  close: () => void,
  content?: unknown,
): void {
  const latest = useRef(close);
  useEffect(() => {
    latest.current = close;
  });
  useEffect(() => {
    if (!open) return;
    const entry = { close: () => latest.current() };
    holder?.close();
    holder = entry;
    return () => {
      if (holder === entry) holder = null;
    };
  }, [open, content]);
}
