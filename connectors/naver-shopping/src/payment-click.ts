import type { PaymentEvidence, SheetExpect } from "./purchase-payment.ts";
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

/**
 * 승인한 카드의 라벨을 한 번 누른다. 라벨은 실측한 레이아웃의 식(`findLabel`)이 기대값과 카드 참조로 찾는다.
 * 그 식은 승인한 카드가 등록 카드에 하나 있고 아직 고르지 않았을 때만 라벨을 돌려준다. 결제 단추는 누르지 않는다.
 * 누른 뒤 그 카드가 골라졌는지는 부른 쪽이 주문서를 다시 읽어 확인한다.
 */
export function clickApprovedCard(
  page: Pick<Page, "evaluate">,
  findLabel: string,
  expect: SheetExpect,
  cardRef: string,
  boundary: { host: string; pathPrefix: string },
) {
  return page
    .evaluate(
      `(() => {
    if (window !== window.top || location.protocol !== "https:"
        || location.host !== ${JSON.stringify(boundary.host)}
        || !location.pathname.startsWith(${JSON.stringify(boundary.pathPrefix)})) return false;
    const label = (${findLabel})(${JSON.stringify(expect)}, ${JSON.stringify(cardRef)});
    if (!label || label.ownerDocument !== document || !label.isConnected
        || label.closest("[inert], [aria-hidden=true], [aria-disabled=true]")) return false;
    label.click();
    return true;
  })()`,
    )
    .then((result) => result === true);
}
