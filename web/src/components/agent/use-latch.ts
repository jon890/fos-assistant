import { useState } from "react";

/**
 * 부품이 사는 동안 한 번이라도 참이었으면 참이다. 끝난 카드와 결과 줄이 한 번만 움직이게 기억한다
 * (docs/features/chat/agent-avatar/design.md 의 「한 번 움직임(PR3)」).
 *
 * <p>ref 를 렌더에서 읽지 않으려고 렌더 중 상태 맞추기로 쓴다. 값이 처음 참이 되는 렌더에서 한 번만 상태를 바꾼다.
 */
export function useLatch(value: boolean): boolean {
  const [latched, setLatched] = useState(value);
  if (value && !latched) setLatched(true);
  return latched || value;
}
