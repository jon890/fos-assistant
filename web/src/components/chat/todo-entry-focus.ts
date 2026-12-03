/**
 * 같은 단추가 휴대폰 위 막대와 넓은 화면의 머리 줄에 함께 그려지고 CSS 가 한쪽을 숨긴다. 그 가운데 보이는 것에 초점을 준다.
 */
export function focusVisible(testId: string): void {
  const found = [
    ...document.querySelectorAll<HTMLElement>(`[data-testid="${testId}"]`),
  ].find((node) => node.getClientRects().length > 0);
  found?.focus();
}

/**
 * 대화 흐름에 그린 승인 카드 가운데 맨 위의 것으로 간다. 승인 카드는 패널이 아니라 대화 흐름에 있다(사용자 2026-12-03). 없으면 거짓이다.
 */
export function scrollToFlowApproval(): boolean {
  const found = document.querySelector<HTMLElement>(
    '[data-testid="message-scroll"] [data-approvals-in-flow]',
  );
  found?.scrollIntoView({ block: "nearest" });
  return found !== null;
}
