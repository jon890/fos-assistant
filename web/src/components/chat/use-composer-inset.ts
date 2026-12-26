"use client";

import { useLayoutEffect, useRef } from "react";

/**
 * 대화 위에 떠 있는 입력창 묶음이 가리는 높이를 대화 열의 `--composer-inset` 에 둔다(docs/features/platform/ui-redesign/design.md 의
 * "떠 있는 메뉴와 입력창(PR 8)").
 *
 * <p>글이 길어지거나 사진과 안내가 생기면 묶음의 높이가 바뀌므로 바뀔 때마다 다시 잰다. 메시지 목록은 그만큼 아래를 비워 마지막 줄이
 * 입력창에 가리지 않는다. React 상태로 두지 않아 높이가 바뀌어도 대화가 다시 그려지지 않는다. 재기 전의 값은 쓰는 쪽이 갖는다.
 */
export function useComposerInset() {
  const columnRef = useRef<HTMLDivElement>(null);
  const composerRef = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const column = columnRef.current;
    const composer = composerRef.current;
    if (!column || !composer) return;
    const measure = () =>
      column.style.setProperty(
        "--composer-inset",
        `${composer.offsetHeight}px`,
      );
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(composer);
    return () => observer.disconnect();
  }, []);
  return { columnRef, composerRef };
}
