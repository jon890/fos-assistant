/**
 * 같은 단추가 휴대폰 위 막대와 넓은 화면의 머리 줄에 함께 그려지고 CSS 가 한쪽을 숨긴다. 그 가운데 보이는 것에 초점을 준다.
 */
export function focusVisible(testId: string): void {
  const found = [
    ...document.querySelectorAll<HTMLElement>(`[data-testid="${testId}"]`),
  ].find((node) => node.getClientRects().length > 0);
  found?.focus();
}
