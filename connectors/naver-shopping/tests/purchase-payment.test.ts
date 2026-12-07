import { expect, test } from "bun:test";
import { takeApproval } from "../src/approval.ts";
import { clickApprovedPayment } from "../src/payment-click.ts";
import {
  executePayment,
  submitApprovedPayment,
  type PaymentEvidence,
} from "../src/purchase-payment.ts";

const approved: PaymentEvidence = {
  tab: "TAB1",
  document: "SHEET1",
  checkoutRef: "DRAFT1",
  button: "BUTTON1",
  product: "1234567",
  options: ["담백"],
  quantity: 2,
  currency: "KRW",
  orderTotalKrw: 18_900,
  pointsKrw: 3_000,
  chargeKrw: 15_900,
  cardRef: "CARD1",
};

function sheet(table = approved) {
  return {
    ...table,
    title: "두유",
    usablePointsKrw: 3_000,
    allAvailable: true,
    noneAvailable: true,
    requiresConsent: false,
    cards: [{ ref: "CARD1", label: "카드 ••12" }],
  };
}

function fixture(observed = approved) {
  const steps: string[] = [];
  let clicks = 0;
  const page = {
    sheet: async () => sheet(),
    apply: async (points: number, card: string | null) => {
      steps.push(`${points}:${card}`);
      return true;
    },
    evidence: async () => observed,
    submit: async () => {
      steps.push("click");
      clicks++;
      return true;
    },
    result: async () => ({ status: "AUTH_REQUIRED" as const }),
  };
  const claim = async (proof: PaymentEvidence) => {
    expect(proof).toEqual(approved);
    steps.push("claim");
  };
  return { page, claim, steps, clicks: () => clicks };
}

test("최종 승인 권한 없이 직접 결제 도구를 부르면 브라우저 전에 막는다", async () => {
  await expect(executePayment({}, takeApproval({}), approved)).rejects.toThrow(
    "NAVER_SHOPPING_CLAIM_REJECTED",
  );
});

test("포인트와 카드를 적용해 증거를 확인한 뒤 한 번만 누르고 인증을 넘긴다", async () => {
  const { page, claim, steps, clicks } = fixture();
  expect(
    await submitApprovedPayment(page, approved, claim, 2, () => 1),
  ).toEqual({ status: "AUTH_REQUIRED" });
  expect(steps).toEqual(["3000:CARD1", "claim", "click"]);
  expect(clicks()).toBe(1);
});

test("결제 수단을 바꾸다가 실패하면 주문서 확인을 넘기고 결제에는 닿지 않는다", async () => {
  const { page, claim, steps, clicks } = fixture();
  page.apply = async () => false;
  expect(
    await submitApprovedPayment(page, approved, claim, 2, () => 1),
  ).toEqual({
    status: "HANDOFF",
    paymentOptionsTouched: true,
  });
  expect(steps).toEqual([]);
  expect(clicks()).toBe(0);
});

test.each([-1, 1])(
  "청구액이 같아도 주문 금액이 %i원 바뀌면 claim 전에 멈춘다",
  async (delta) => {
    const { page, claim, steps } = fixture({
      ...approved,
      orderTotalKrw: approved.orderTotalKrw + delta,
      pointsKrw: approved.pointsKrw + delta,
    });
    const result = await submitApprovedPayment(
      page,
      approved,
      claim,
      2,
      () => 1,
    );
    expect(result).toMatchObject({
      status: "CHANGED",
      paymentOptionsTouched: true,
    });
    expect(steps).toEqual(["3000:CARD1"]);
  },
);

test.each([-1, 1])(
  "주문 금액이 같아도 청구액이 %i원 바뀌면 claim 전에 멈춘다",
  async (delta) => {
    const { page, claim, steps } = fixture({
      ...approved,
      chargeKrw: approved.chargeKrw + delta,
      pointsKrw: approved.pointsKrw - delta,
    });
    expect(
      (await submitApprovedPayment(page, approved, claim, 2, () => 1)).status,
    ).toBe("CHANGED");
    expect(steps).toEqual(["3000:CARD1"]);
  },
);

test("다른 탭, 문서, 단추, 카드, 상품, 옵션은 같은 금액이어도 멈춘다", async () => {
  for (const update of [
    { tab: "TAB2" },
    { document: "SHEET2" },
    { checkoutRef: "DRAFT2" },
    { button: "BUTTON2" },
    { cardRef: "CARD2" },
    { product: "123" },
    { options: ["다른 맛"] },
  ]) {
    const { page, claim, clicks } = fixture({ ...approved, ...update });
    expect(
      (await submitApprovedPayment(page, approved, claim, 2, () => 1)).status,
    ).toBe("CHANGED");
    expect(clicks()).toBe(0);
  }
});

test("claim 응답을 잃거나 만료되면 누르지 않는다", async () => {
  const { page, steps } = fixture();
  await expect(
    submitApprovedPayment(
      page,
      approved,
      async () => {
        throw new Error("lost");
      },
      2,
      () => 1,
    ),
  ).rejects.toThrow("lost");
  expect(steps).toEqual(["3000:CARD1"]);
  let now = 1;
  expect(
    await submitApprovedPayment(
      page,
      approved,
      async () => {
        now = 2;
      },
      2,
      () => now,
    ),
  ).toEqual({ status: "UNKNOWN" });
  expect(steps).toEqual(["3000:CARD1", "3000:CARD1"]);
});

test("결제 뒤 결과가 불명이면 같은 요청에서 다시 누르지 않는다", async () => {
  const { page, claim, clicks } = fixture();
  const result = await submitApprovedPayment(
    { ...page, result: async () => ({ status: "UNKNOWN" }) },
    approved,
    claim,
    2,
    () => 1,
  );
  expect(result).toEqual({ status: "UNKNOWN" });
  expect(clicks()).toBe(1);
});

test("브라우저에서 직전 조건과 단추가 그대로인 경우에만 누른다", async () => {
  let clicks = 0;
  const document = {};
  const button = {
    ownerDocument: document,
    isConnected: true,
    disabled: false,
    closest: () => null,
    getClientRects: () => [{}],
    click: () => clicks++,
  };
  let current: PaymentEvidence = { ...approved, cardRef: "CARD2" };
  const page = {
    evaluate: async (source: string) => {
      const browser = { top: null as unknown };
      browser.top = browser;
      return Function(
        "window",
        "location",
        "document",
        "current",
        "button",
        `return ${source}`,
      )(
        browser,
        {
          protocol: "https:",
          host: "checkout.example.test",
          pathname: "/sheet/1",
        },
        document,
        current,
        button,
      );
    },
  };
  const expression = "() => ({ evidence: current, button })";
  const boundary = { host: "checkout.example.test", pathPrefix: "/sheet/" };
  expect(
    await clickApprovedPayment(
      page,
      expression,
      approved,
      Date.now() + 60_000,
      boundary,
    ),
  ).toBe(false);
  current = approved;
  expect(
    await clickApprovedPayment(
      page,
      expression,
      approved,
      Date.now() - 1,
      boundary,
    ),
  ).toBe(false);
  button.disabled = true;
  expect(
    await clickApprovedPayment(
      page,
      expression,
      approved,
      Date.now() + 60_000,
      boundary,
    ),
  ).toBe(false);
  button.disabled = false;
  expect(clicks).toBe(0);
  expect(
    await clickApprovedPayment(
      page,
      expression,
      approved,
      Date.now() + 60_000,
      boundary,
    ),
  ).toBe(true);
  expect(clicks).toBe(1);
});
