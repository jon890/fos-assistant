"use client";

import { useCallback, useEffect, useRef, type RefObject } from "react";

/**
 * 요소가 스크롤 상자 안에 한 점이라도 보이는지 알린다. 돌려준 콜백 ref 를 그 요소에 단다.
 *
 * <p>요소가 떨어지면 null 을 알린다. `IntersectionObserver` 가 없는 브라우저는 보이는 것으로 알린다
 * (docs/features/chat/agent-avatar/design.md 의 「실패와 일관성」).
 */
export function useInScrollView(
  scrollRef: RefObject<HTMLElement | null>,
  onChange: (visible: boolean | null) => void,
): (node: Element | null) => void {
  const onChangeRef = useRef(onChange);
  useEffect(() => {
    onChangeRef.current = onChange;
  }, [onChange]);
  const observer = useRef<IntersectionObserver | null>(null);
  useEffect(() => () => observer.current?.disconnect(), []);
  return useCallback(
    (node: Element | null) => {
      observer.current?.disconnect();
      observer.current = null;
      if (!node) {
        onChangeRef.current(null);
        return;
      }
      if (typeof IntersectionObserver === "undefined") {
        onChangeRef.current(true);
        return;
      }
      observer.current = new IntersectionObserver(
        (entries) => {
          const last = entries.at(-1);
          if (last) onChangeRef.current(last.isIntersecting);
        },
        { root: scrollRef.current, threshold: 0 },
      );
      observer.current.observe(node);
    },
    [scrollRef],
  );
}
