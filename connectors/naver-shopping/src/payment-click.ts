import type { PaymentEvidence } from "./purchase-payment.ts";
import type { Page } from "./tab.ts";

/**
 * 실측한 레이아웃의 판정 식만 받는다. 식은 승인값을 인자로 받아 현재 문서의 증거와 단추를 같이 찾아야 한다.
 * 승인값은 옵션 글과 탭처럼 화면만으로 정할 수 없는 기대값을 맞춰 보는 데만 쓴다.
 * 같은 브라우저 실행에서 비교하고 누르므로 네트워크를 왕복하는 동안 다른 단추가 들어올 틈이 없다.
 */
export function clickApprovedPayment(
  page: Pick<Page, "evaluate">,
  readButton: string,
  evidence: PaymentEvidence,
  expiresAt: number,
  boundary: { host: string; pathPrefix: string },
) {
  const expected = JSON.stringify(evidence);
  return page
    .evaluate(
      `(() => {
    if (Date.now() >= ${expiresAt} || window !== window.top || location.protocol !== "https:"
        || location.host !== ${JSON.stringify(boundary.host)}
        || !location.pathname.startsWith(${JSON.stringify(boundary.pathPrefix)})) return false;
    const approved = ${expected};
    const found = (${readButton})(approved);
    if (!found || !found.button || found.button.ownerDocument !== document || !found.button.isConnected
        || found.button.disabled || found.button.closest("[inert], [aria-hidden=true], [aria-disabled=true]")
        || !found.button.getClientRects().length) return false;
    if (!found.evidence || Object.keys(found.evidence).length !== Object.keys(approved).length
        || !Object.entries(approved).every(([key, value]) => JSON.stringify(found.evidence[key]) === JSON.stringify(value))
        || Date.now() >= ${expiresAt}) return false;
    found.button.click();
    return true;
  })()`,
    )
    .then((result) => result === true);
}
