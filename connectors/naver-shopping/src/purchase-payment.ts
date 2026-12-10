import { createHash } from "node:crypto";
import { isDeepStrictEqual } from "node:util";
import { z } from "zod";
import { verifyApproval, type Authority } from "./approval.ts";
import { ToolError } from "./errors.ts";
import { confirmPaidOrder, type OrderCheckDeps } from "./order-check.ts";
import { clickApprovedPayment } from "./payment-click.ts";
import { isOrderSheet } from "./fill-sheet.ts";
import { ORDER_SHEET } from "./fields.ts";
import { browserUrl, type Env } from "./session.ts";
import { attachPage, listTabs, workInTab, type Page } from "./tab.ts";
import { classifyUrl } from "./urls.ts";

export const PURCHASE_READ_TOOL = "prepare_purchase";
export const PAYMENT_TOOL = "execute_payment";

const token = z.string().regex(/^[a-zA-Z0-9_-]{1,128}$/);
const text = z.string().min(1).max(160);
const amount = z.number().int().min(0).max(999_999_999);
const options = z.array(text).max(3);
const quantity = z.int().min(1).max(99);

export const paymentFields = {
  tab: token,
  document: token,
  checkoutRef: token,
  button: token,
  product: text,
  options,
  quantity,
  currency: z.literal("KRW"),
  orderTotalKrw: amount,
  pointsKrw: amount,
  chargeKrw: amount,
  cardRef: text.nullable(),
};
const paymentEvidence = z
  .strictObject(paymentFields)
  .refine(
    (value) =>
      value.orderTotalKrw === value.pointsKrw + value.chargeKrw &&
      (value.chargeKrw === 0) === (value.cardRef === null),
  );
export type PaymentEvidence = z.infer<typeof paymentEvidence>;

const choice = z.object({ url: z.string().max(400), options, quantity });
const purchaseRead = z.discriminatedUnion("stage", [
  z.strictObject({ v: z.literal(1), stage: z.literal("START"), choice }),
  z.strictObject({
    v: z.literal(1),
    stage: z.literal("READ"),
    choice,
    productTab: token,
  }),
  z.strictObject({
    v: z.literal(1),
    stage: z.literal("CONFIRM"),
    tab: token,
    document: token,
    checkoutRef: token,
    product: text,
    chargeKrw: amount,
    sinceMs: z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
  }),
]);

export type Sheet = Omit<
  PaymentEvidence,
  "pointsKrw" | "chargeKrw" | "cardRef"
> & {
  title: string;
  usablePointsKrw: number;
  allAvailable: boolean;
  noneAvailable: boolean;
  requiresConsent: boolean;
  cards: { ref: string; label: string }[];
  lastCardRef?: string;
  /** 주문서에 보인 주소록의 배송지 이름 한 줄(예: 「집 (기본 배송지)」). 받는 사람, 주소, 연락처는 읽지 않는다. 승인 카드의 확인 정보이고 결제 직전 대조에 쓰지 않는다 */
  shipping?: string;
};
type Receipt = {
  status: "CONFIRMED";
  document: string;
  checkoutRef: string;
  orderRef: string;
};

type PaymentPage = {
  sheet(): Promise<Sheet | null>;
  apply(pointsKrw: number, cardRef: string | null): Promise<boolean>;
  evidence(): Promise<PaymentEvidence | null>;
  submit(approved: PaymentEvidence, expires: number): Promise<boolean>;
  result(
    document: string,
    checkoutRef: string,
  ): Promise<Receipt | { status: "AUTH_REQUIRED" | "UNKNOWN" }>;
};

function sameOrder(sheet: Sheet, approved: PaymentEvidence) {
  return (
    sheet.tab === approved.tab &&
    sheet.document === approved.document &&
    sheet.checkoutRef === approved.checkoutRef &&
    sheet.button === approved.button &&
    sheet.product === approved.product &&
    isDeepStrictEqual(sheet.options, approved.options) &&
    sheet.quantity === approved.quantity &&
    sheet.currency === approved.currency &&
    !sheet.requiresConsent
  );
}

/** 결제 페이지 구현이 증거를 읽는 동안에는 결제 권한을 소비하지 않는다. */
export async function submitApprovedPayment(
  page: PaymentPage,
  approved: PaymentEvidence,
  claim: (evidence: PaymentEvidence) => Promise<void>,
  expires: number,
  now: () => number = Date.now,
) {
  const before = await page.sheet();
  if (!before || !sameOrder(before, approved)) return { status: "HANDOFF" };
  const useAll =
    approved.pointsKrw ===
    Math.min(before.usablePointsKrw, before.orderTotalKrw);
  if (before.orderTotalKrw !== approved.orderTotalKrw)
    return {
      status: "CHANGED",
      orderTotalKrw: before.orderTotalKrw,
      chargeKrw:
        before.orderTotalKrw -
        (useAll ? Math.min(before.usablePointsKrw, before.orderTotalKrw) : 0),
    };
  if (
    (approved.pointsKrw > 0
      ? !before.allAvailable || !useAll
      : !before.noneAvailable && !before.allAvailable) ||
    (approved.cardRef !== null &&
      before.cards.filter((card) => card.ref === approved.cardRef).length !==
        1) ||
    now() >= expires
  )
    return { status: "HANDOFF" };
  const stoppedDuringOptions = {
    status: "HANDOFF" as const,
    paymentOptionsTouched: true,
  };
  let evidence: ReturnType<typeof paymentEvidence.safeParse>;
  try {
    if (!(await page.apply(approved.pointsKrw, approved.cardRef)))
      return stoppedDuringOptions;
    evidence = paymentEvidence.safeParse(await page.evidence());
  } catch {
    return stoppedDuringOptions;
  }
  if (!evidence.success) return stoppedDuringOptions;
  if (!isDeepStrictEqual(evidence.data, approved))
    return {
      status: "CHANGED",
      paymentOptionsTouched: true,
      orderTotalKrw: evidence.data.orderTotalKrw,
      chargeKrw: evidence.data.chargeKrw,
    };
  await claim(evidence.data);
  if (now() >= expires || !(await page.submit(evidence.data, expires)))
    return { status: "UNKNOWN" };
  return await page.result(approved.document, approved.checkoutRef);
}

/** 주문서에서 맞춰 볼 값. 탭은 CDP 로 붙은 탭이고, 옵션은 고른 옵션 글이다. 레이아웃이 옵션 글을 이 값과 맞추면 이 값 그대로 돌려준다. */
export type SheetExpect = { tab: string; options: string[] };

/** 실측한 주문서를 읽고 결제 직전 증거를 만드는 사이트별 부분. 읽을 수 없는 주문서는 `null` 이고 열린 탭을 넘긴다. */
export type PaymentLayout = {
  readSheet(page: Page, expect: SheetExpect): Promise<Sheet | null>;
  apply(
    page: Page,
    expect: SheetExpect,
    pointsKrw: number,
    cardRef: string | null,
  ): Promise<boolean>;
  evidence(
    page: Page,
    approved: PaymentEvidence,
  ): Promise<PaymentEvidence | null>;
  /** 승인값을 받아 실제 결제 단추와 그 순간의 증거를 함께 찾는 고정 함수 식이다(`payment-click.ts`). */
  readButton: string;
  result(
    page: Page,
    document: string,
    checkoutRef: string,
  ): ReturnType<PaymentPage["result"]>;
};

type Tab = Awaited<ReturnType<typeof listTabs>>[number];
const remaining = (until: number) => () => {
  if (Date.now() >= until) throw new Error("purchase page timeout");
  return until - Date.now();
};

async function withTab<T>(
  cdp: string,
  tab: Tab,
  deadline: number,
  run: (page: Page) => Promise<T>,
) {
  const page = await attachPage(cdp, tab, remaining(deadline));
  try {
    if (!page.evaluateIsolated)
      throw new Error("purchase browser isolation unavailable");
    return await run({ ...page, evaluate: page.evaluateIsolated });
  } finally {
    page.close();
  }
}

export async function preparePurchase(
  env: Env,
  input: unknown,
  layout?: PaymentLayout,
  orders?: OrderCheckDeps,
) {
  const request = purchaseRead.parse(input);
  const cdp = browserUrl(env);
  if (request.stage === "START") {
    const product = classifyUrl(request.choice.url);
    if (product?.kind !== "store" || product.url !== request.choice.url)
      return { status: "HANDOFF" };
    try {
      return await workInTab(cdp, product.url, async (page) => {
        const raw = await page.evaluate(
          'location.href + "\\n" + String(performance.timeOrigin)',
        );
        if (typeof raw !== "string") return { status: "HANDOFF" };
        const document = createHash("sha256").update(raw, "utf8").digest("hex");
        page.keep();
        return { status: "NAVIGATE", tab: page.id, document };
      });
    } catch (error) {
      if (error instanceof ToolError && error.handoff)
        return {
          status: "HANDOFF",
          tab: error.handoff.tab,
          need: error.handoff.need,
        };
      throw error;
    }
  }
  // 인증 뒤 주문 확인은 주문서 탭이 아니라 결제 내역을 새 탭에서 읽는다. 결제 뒤 화면은 실측하지 못했고, 결제 내역은 운영에서 읽고 있다
  if (request.stage === "CONFIRM")
    return confirmPaidOrder(env, request, orders);
  const deadline = Date.now() + 10_000;
  const tabs = await listTabs(cdp, remaining(deadline)());
  const own = tabs.find((item) => item.id === request.productTab);
  if (!own) return { status: "HANDOFF" };
  const children = tabs.filter(
    (item) => item.openerId === own.id && isOrderSheet(item.url),
  );
  const tab = isOrderSheet(own.url)
    ? own
    : children.length === 1
      ? children[0]
      : undefined;
  if (!tab) return { status: "NOT_SHEET", tab: own.id };
  if (!layout) return { status: "HANDOFF", tab: tab.id };
  const sheet = await withTab(cdp, tab, deadline, (page) =>
    layout.readSheet(page, { tab: tab.id, options: request.choice.options }),
  );
  const expected = new URL(request.choice.url).pathname.split("/").at(-1);
  if (
    !sheet ||
    sheet.tab !== tab.id ||
    sheet.product !== expected ||
    sheet.quantity !== request.choice.quantity ||
    !isDeepStrictEqual(sheet.options, request.choice.options)
  )
    return { status: "HANDOFF", tab: tab.id };
  return { ...sheet, status: "READY" };
}

export async function executePayment(
  env: Env,
  authority: Authority,
  input: unknown,
  layout?: PaymentLayout,
) {
  const approved = paymentEvidence.parse(input);
  const claim = verifyApproval(authority, PAYMENT_TOOL, approved);
  if (!layout) return { status: "HANDOFF" };
  const cdp = browserUrl(env);
  const deadline = Math.min(claim.expiresAt, Date.now() + 15_000);
  const tab = (await listTabs(cdp, remaining(deadline)())).find(
    (item) => item.id === approved.tab && isOrderSheet(item.url),
  );
  if (!tab) return { status: "HANDOFF" };
  const expect = { tab: tab.id, options: approved.options };
  return await withTab(cdp, tab, deadline, (page) =>
    submitApprovedPayment(
      {
        sheet: () => layout.readSheet(page, expect),
        apply: (points, card) => layout.apply(page, expect, points, card),
        evidence: () => layout.evidence(page, approved),
        submit: (proof, expires) =>
          clickApprovedPayment(
            page,
            layout.readButton,
            proof,
            expires,
            ORDER_SHEET,
          ),
        result: (document, checkoutRef) =>
          layout.result(page, document, checkoutRef),
      },
      approved,
      claim,
      claim.expiresAt,
    ),
  );
}
