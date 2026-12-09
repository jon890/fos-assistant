/**
 * 네이버페이 주문서의 결제 레이아웃(purchase-flow 설계 「승인 이후 실행」). 2026-12-09 실제 주문서를 읽기 전용으로 쟀다(구조만).
 *
 * 주문서는 승인과 맞춰 보고 결제를 막는 안전 경계라 고정 칸으로 읽는다(docs/code-architecture.md 「모델 판단을 구조로 정하는 범위」 의 예외).
 * 결제 단추 선택자는 플러그인에서 이 파일에만 있다. 이 파일은 누르지 않고, 누르기는 `payment-click.ts` 가 승인값과 같은 순간의 증거를 대조한 뒤 한 번 한다.
 * 검사(`tests/checkout-guard.test.ts`)가 다른 파일에 결제 단추 선택자가 없는지 본다.
 *
 * 쟀지 못한 것은 고르지 않고 넘긴다. 아래에 하나라도 걸리면 `null` 이고 열린 탭을 사람에게 넘긴다.
 * - 포인트 잔액이 있는 주문서. 잰 계정은 잔액이 0 이라 포인트를 쓰는 칸과 단추를 보지 못했다
 * - 지금 고른 카드 말고 다른 카드로 바꾸기. 카드를 바꾸는 조작은 결제수단 변경이라 실측에서 누르지 않았다. 그래서 지금 고른 카드 하나만 승인 후보로 낸다
 * - 주문 상품 줄이 둘 이상이거나 옵션 줄이 둘 이상인 주문서, 후불결제가 켜진 주문서, 카드 간편결제가 아닌 결제수단
 * - 보이는 대화상자나 비밀번호 칸이 있는 화면
 * 결제 단추를 누른 뒤의 화면(결제 비밀번호, 완료)은 결제하지 않아 재지 못했다. 그래서 누른 뒤는 늘 결제 인증 넘기기로 사람에게 돌리고,
 * 그 뒤의 주문 확인은 결과를 모르는 것으로 둔다. 사람 계정의 결제 왕복에서 이 둘을 잰다.
 */
import { z } from "zod";
import { ORDER_SHEET } from "./fields.ts";
import type {
  PaymentEvidence,
  PaymentLayout,
  Sheet,
  SheetExpect,
} from "./purchase-payment.ts";
import { waitReady, type Page } from "./tab.ts";

/** 주문서의 결제 칸(2026-12-09 실측, 구조만). CSS module 클래스라 뒤의 해시를 빼고 접두로 고른다. */
export const PAYMENT_SHEET = {
  /** 포인트 절 머리의 「N pay 포인트」 금액 칸. 잔액 0 계정에서 「0원」 이었다. 잔액이 있을 때의 뜻은 재지 못해 0 일 때만 읽는다. */
  points: '#POINT_SECTION [class*="Summary_area-value"]',
  /** 후불결제 체크 칸. 꺼져 있어야 카드 결제다. */
  payLater: "#pay_later_checkbox",
  /** 결제수단 「카드 간편결제」 라디오. */
  easyCard: "#easycard-payment-item",
  /** 등록 카드 라디오. 카드마다 하나이고 `id` 가 카드 이름과 식별 글을 붙인 고유 값이다. 고른 카드만 `checked` 다. */
  card: 'input[name="easy-card-payment"]',
  cardPlate: '[class*="EasyPaymentPlate_article"]',
  /** 카드 이름. 안에 가린 안내 글이 있어 글 마디만 읽는다. */
  cardName: '[class*="EasyPaymentPlate_name"]',
  /** 「신용」 과 카드 번호 끝 네 자리 줄. 글 마디만 숫자인 줄이 번호다. */
  cardInfo: '[class*="EasyPaymentPlate_item-info"]',
  /** 결제 단추 위의 동의 절. 잰 주문서에는 체크 칸이 없었다(단추 옆 글로 동의한다). */
  agreement: '[class*="Agreement_section-agreement"]',
  /** 결제 단추. 안의 가린 글(`.blind`)이 결제 금액 숫자다. 굴러가는 숫자 묶음은 읽지 않는다. */
  button: 'button[class*="SubmitButton_button-pay"]',
};

const FIELDS = { ...ORDER_SHEET, ...PAYMENT_SHEET };

/**
 * 주문서를 읽는 함수 식. 기대값(`{tab, options}`)을 받아 `{button, sheet}` 을 돌려주고, 하나라도 읽지 못하면 `null` 이다.
 * 같은 식을 읽기(`readSheet`, `evidence`)와 결제 직전 대조(`readButton`)가 함께 쓴다. 누르지 않고 화면 글을 바꾸지 않는다.
 * 이름, 주소, 전화번호 칸은 읽지 않는다. 문서 지문은 이 문서가 열린 시각(`performance.timeOrigin`)이라 새로 고치면 바뀐다.
 */
export const READ_PAYMENT_SHEET = `((expect) => {
  const S = ${JSON.stringify(FIELDS)};
  const TOKEN = /^[a-zA-Z0-9_-]{1,128}$/;
  if (window !== window.top || location.protocol !== "https:" || location.hostname !== S.host
      || !location.pathname.startsWith(S.pathPrefix)) return null;
  const ref = location.pathname.slice(S.pathPrefix.length).split("/").filter(Boolean).at(-1) ?? "";
  if (!TOKEN.test(ref)) return null;
  const visible = (e) => !!e && e.getClientRects().length > 0;
  const own = (e) => e ? [...e.childNodes].filter((n) => n.nodeType === 3).map((n) => n.textContent).join("").replace(/\\s+/g, " ").trim() : "";
  const won = (text) => { const m = /^([0-9]{1,3}(?:,[0-9]{3})*)원$/.exec((text ?? "").replace(/\\s+/g, "")); return m ? Number(m[1].replace(/,/g, "")) : null; };
  if ([...document.querySelectorAll('[role="dialog"], [aria-modal="true"], input[type="password"]')].some(visible)) return null;
  const rows = [...document.querySelectorAll(S.item)].filter((e) => e.getAttribute(S.itemProductAttribute) !== null);
  if (rows.length !== 1) return null;
  const row = rows[0];
  let product = null;
  try { const no = JSON.parse(row.getAttribute(S.itemProductAttribute) ?? "null")?.[S.itemProductKey]; product = typeof no === "string" && /^[0-9]{1,20}$/.test(no) ? no : null; } catch { product = null; }
  if (!product) return null;
  const title = own(row.querySelector(S.itemTitle)).slice(0, 160);
  const optionRows = row.querySelectorAll(S.itemOptionRow);
  if (optionRows.length !== 1) return null;
  const optionText = (optionRows[0].querySelector(S.itemOption)?.textContent ?? "").replace(/\\s+/g, " ").trim();
  const segments = optionText ? optionText.split("/").map((s) => s.trim()) : [];
  const same = segments.length === expect.options.length
    && segments.every((s, i) => s === expect.options[i] || s.endsWith(": " + expect.options[i]));
  const options = same ? expect.options : segments;
  const count = /^([0-9]{1,2})개$/.exec((optionRows[0].querySelector(S.itemQuantity)?.textContent ?? "").replace(/\\s+/g, ""));
  if (!count) return null;
  const buttons = document.querySelectorAll(S.button);
  if (buttons.length !== 1) return null;
  const button = buttons[0];
  const shown = (button.querySelector(".blind")?.textContent ?? "").trim();
  const paid = /^[0-9]{1,9}$/.test(shown) ? Number(shown) : null;
  const total = won(document.querySelector(S.total)?.textContent);
  if (total === null || total !== won(document.querySelector(S.methodSummary)?.textContent) || total !== paid) return null;
  const classes = (button.className ?? "").split(/\\s+/).filter(Boolean);
  const print = classes.join("--");
  if (classes.length < 1 || classes.length > 8 || !classes.every((c) => TOKEN.test(c)) || !TOKEN.test(print)) return null;
  if (won(document.querySelector(S.points)?.textContent) !== 0) return null;
  const later = document.querySelector(S.payLater);
  const easy = document.querySelector(S.easyCard);
  if (!later || later.checked || !easy || !easy.checked) return null;
  const chosen = [...document.querySelectorAll(S.card)].filter((i) => i.checked);
  if (chosen.length !== 1 || !chosen[0].id || chosen[0].id.length > 160) return null;
  const plate = chosen[0].closest(S.cardPlate);
  const name = own(plate?.querySelector(S.cardName)).slice(0, 40);
  const digits = [...(plate?.querySelectorAll(S.cardInfo) ?? [])].map(own).find((t) => /^[0-9]{2,4}$/.test(t));
  if (!name || !digits) return null;
  const agreement = document.querySelector(S.agreement);
  const requiresConsent = !agreement || [...agreement.querySelectorAll('input[type="checkbox"]')].some((i) => !i.checked);
  return { button, sheet: {
    tab: expect.tab, document: Math.round(performance.timeOrigin * 1000).toString(36), checkoutRef: ref,
    button: print, product, title, options, quantity: Number(count[1]), currency: "KRW",
    orderTotalKrw: total, requiresConsent, card: { ref: chosen[0].id, label: name + " ••" + digits.slice(-2) },
  } };
})`;

/** 결제 직전 대조 식(`payment-click.ts`). 승인값의 탭과 옵션으로 읽고 증거와 단추를 함께 돌려준다. 포인트 사용은 0 만 읽는다. */
export const READ_PAYMENT_BUTTON = `((approved) => {
  const found = ${READ_PAYMENT_SHEET}({ tab: approved.tab, options: approved.options });
  // 첫 확인 뒤에 필수 동의 칸이 생기거나 풀렸으면 누르지 않는다
  if (!found || found.sheet.requiresConsent) return null;
  const s = found.sheet;
  return { button: found.button, evidence: {
    tab: s.tab, document: s.document, checkoutRef: s.checkoutRef, button: s.button, product: s.product, options: s.options,
    quantity: s.quantity, currency: s.currency, orderTotalKrw: s.orderTotalKrw, pointsKrw: 0, chargeKrw: s.orderTotalKrw, cardRef: s.card.ref,
  } };
})`;

const token = z.string().regex(/^[a-zA-Z0-9_-]{1,128}$/);
const read = z.strictObject({
  tab: token,
  document: token,
  checkoutRef: token,
  button: token,
  product: z.string().regex(/^[0-9]{1,20}$/),
  title: z.string().max(160),
  options: z.array(z.string().min(1).max(160)).max(3),
  quantity: z.int().min(1).max(99),
  currency: z.literal("KRW"),
  orderTotalKrw: z.int().min(0).max(999_999_999),
  requiresConsent: z.boolean(),
  card: z.strictObject({
    ref: z.string().min(1).max(160),
    label: z.string().min(1).max(60),
  }),
});
type Read = z.infer<typeof read>;

/** 주문서를 다 그릴 때까지 기다려 한 번 읽는다. 결제 칸이 늦게 그려져 몇 번 다시 읽는다. 끝내 못 읽으면 `null` 이다. */
async function readOnce(
  page: Page,
  expect: SheetExpect,
  stepMs: number,
  waitMs: number,
): Promise<Read | null> {
  await waitReady(page, stepMs);
  const source = `(() => { const found = ${READ_PAYMENT_SHEET}(${JSON.stringify(expect)}); return found ? found.sheet : null; })()`;
  const until = Date.now() + Math.min(waitMs, page.remaining());
  while (true) {
    const parsed = read.safeParse(
      await page.evaluate(source).catch(() => null),
    );
    if (parsed.success) return parsed.data;
    if (Date.now() >= until) return null;
    await Bun.sleep(stepMs);
  }
}

/** 실측한 결제 레이아웃. 포인트는 잔액 0 일 때만, 카드는 지금 고른 카드만 승인 후보로 낸다. 바꾸는 조작이 없다. */
export function naverPaymentLayout(
  stepMs = 200,
  waitMs = 5_000,
): PaymentLayout {
  return {
    async readSheet(page, expect): Promise<Sheet | null> {
      const found = await readOnce(page, expect, stepMs, waitMs);
      if (!found) return null;
      const { card, ...sheet } = found;
      return {
        ...sheet,
        usablePointsKrw: 0,
        allAvailable: true,
        noneAvailable: true,
        cards: [card],
      };
    },
    /** 포인트를 쓰지 않고 지금 고른 카드로 결제할 때만 이미 맞다. 그 밖은 바꾸는 조작을 재지 않아 넘긴다. */
    async apply(page, expect, pointsKrw, cardRef) {
      if (pointsKrw !== 0 || cardRef === null) return false;
      const found = await readOnce(page, expect, stepMs, waitMs);
      return found !== null && found.card.ref === cardRef;
    },
    async evidence(page, approved): Promise<PaymentEvidence | null> {
      const found = await readOnce(
        page,
        { tab: approved.tab, options: approved.options },
        stepMs,
        waitMs,
      );
      if (!found || found.requiresConsent) return null;
      return {
        tab: found.tab,
        document: found.document,
        checkoutRef: found.checkoutRef,
        button: found.button,
        product: found.product,
        options: found.options,
        quantity: found.quantity,
        currency: found.currency,
        orderTotalKrw: found.orderTotalKrw,
        pointsKrw: 0,
        chargeKrw: found.orderTotalKrw,
        cardRef: found.card.ref,
      };
    },
    readButton: READ_PAYMENT_BUTTON,
    /**
     * 누른 뒤의 화면(결제 비밀번호, 완료)은 재지 못했다. 누른 직후에는 결제 인증 넘기기로 사람에게 돌리고, 인증 뒤 주문 확인(`CONFIRM`)은
     * 이 결제의 주문 참조를 읽지 못해 결과를 모르는 것으로 둔다. Control Plane 이 결제 내역 확인을 안내한다.
     */
    async result() {
      return { status: "AUTH_REQUIRED" as const };
    },
  };
}
