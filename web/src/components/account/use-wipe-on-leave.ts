import { useEffect, type RefObject } from "react";

/**
 * 화면을 떠날 때 요소에 든 계좌번호를 지운다. 부품이 사라질 때와, 다른 주소로 가며 브라우저가 화면을 통째로 보관할 때(`pagehide`)를 함께 본다. 보관한 화면은
 * 뒤로 가기로 그대로 되살아나므로 떠날 때 지워야 한다.
 */
export function useWipeOnLeave<T extends HTMLElement>(
  ref: RefObject<T | null>,
  wipe: (element: T) => void,
) {
  useEffect(() => {
    // 부품이 사라진 뒤에는 ref 가 비므로 요소를 잡아 둔다
    const element = ref.current;
    if (!element) return;
    const leave = () => wipe(element);
    window.addEventListener("pagehide", leave);
    return () => {
      window.removeEventListener("pagehide", leave);
      leave();
    };
    // oxlint-disable-next-line react/exhaustive-deps -- 요소와 지우는 일은 부품이 사는 동안 같다
  }, []);
}
