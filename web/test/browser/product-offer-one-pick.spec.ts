import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";

const OFFER_ID = "2b3c4d5e-0000-4000-8000-000000000071";
const EXPIRES = "2099-01-01T00:00:00Z";
const main = {
  id: "main",
  title: "합성 머그컵",
  store: "합성 상점 A",
  url: "https://shop.example/a",
  compareUrl: "https://shop.example/compare",
  priceKrw: 18000,
  shippingKrw: 1000,
  lastPriceKrw: 20000,
  lastPaidAt: "2026.12.23",
  available: true,
  options: [],
};
const other = {
  ...main,
  id: "other",
  store: "합성 상점 B",
  url: "https://shop.example/b",
  difference: "두 개 묶음이에요",
  lastPriceKrw: undefined,
  lastPaidAt: undefined,
};

function listing(overrides: Record<string, unknown>) {
  return {
    offerId: OFFER_ID,
    status: "OPEN",
    expiresAt: EXPIRES,
    rootExecutionId: null,
    snapshot: { title: "합성 구매" },
    choice: null,
    actionId: null,
    purchaseApproval: null,
    lastChoice: {
      stage: "CANDIDATES",
      revision: 1,
      expiresAt: EXPIRES,
      intent: "BUY",
      candidates: [main, other],
      quantity: 1,
      requestedQuantity: 1,
      optionIds: [],
      loading: false,
      pointsKrw: 0,
      canPreview: true,
      canCommit: false,
      canConfirmPrice: false,
      canCancel: true,
      canRetry: false,
      ...overrides,
    },
  };
}

const showtime = (id: string, slotGroup: string, slotLabel: string) => ({
  id,
  title: "합성 영화",
  store: "합성 예매",
  url: "https://cinema.example/",
  available: true,
  options: [],
  noShipping: true,
  slotGroup,
  slotLabel,
});

test("두 폭에서 추천과 상세를 펼쳐 보고 같은 이름의 후보나 극장의 시간을 바로 고른다 @both", async ({
  page,
}, testInfo) => {
  // 두 폭에서 여러 상태를 같은 대화에 차례로 띄우므로 각 화면의 로딩 시간까지 둔다.
  test.slow();
  const created = await page.request.post("/api/chat", {
    data: { text: "합성 구매 후보", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = await created.json();
  let cardData = listing({});
  const previews: unknown[] = [];
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    () => new Promise(() => {}),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/product-offers`,
    (route) => route.fulfill({ json: [cardData] }),
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) => route.fulfill({ json: [] }),
  );
  await page.route(`**/api/product-offers/${OFFER_ID}/preview`, (route) => {
    const body = route.request().postDataJSON();
    previews.push(body);
    return route.fulfill({
      json: {
        ...cardData,
        lastChoice: {
          ...cardData.lastChoice,
          candidateId: body.candidateId,
          stage: "READING",
          revision: 2,
        },
      },
    });
  });

  const card = page.getByTestId("purchase-choice-card");
  const picks = card.getByRole("button", { name: "고르기", exact: true });
  let opened = false;
  const open = async (overrides: Record<string, unknown>) => {
    cardData = listing(overrides);
    if (opened) await page.reload();
    else await page.goto(`/chat/${conversationId}`);
    opened = true;
    await expect(card).toBeVisible({ timeout: 10000 });
  };

  await test.step("추천과 다른 후보의 쿠폰은 바로, 판매처 상세와 조건부 적립은 펼쳐 본다", async () => {
    await open({
      recommendation: {
        candidateId: main.id,
        optionIds: [],
        reason: "내일 도착해요",
      },
      comparisons: [
        {
          candidateId: main.id,
          title: main.title,
          expectedTotalKrw: 18900,
          expectedRewardKrw: 790,
          conditionalRewardKrw: 100,
          discountKrw: 100,
          consentCouponKrw: 500,
          unitCount: 6,
          unitLabel: "개",
        },
        {
          candidateId: other.id,
          title: other.title,
          expectedTotalKrw: 19000,
          consentCouponKrw: 700,
          unitCount: 2,
          unitLabel: "개",
        },
      ],
    });
    const featured = card.locator("[data-featured]");
    await expect(featured.getByText("추천", { exact: true })).toBeVisible();
    await expect(featured.getByText("내일 도착해요")).toBeVisible();
    await expect(
      featured.getByText("적립 790원을 빼면 18,110원인 셈이에요"),
    ).toBeVisible();
    await expect(featured.getByText("개당 3,150원")).toBeVisible();
    await expect(
      featured.getByTestId("purchase-choice-planned-coupon"),
    ).toContainText("합성 상점 A");
    await expect(
      featured.getByRole("link", { name: "가격비교 보기" }),
    ).toBeHidden();
    await expect(picks).toHaveCount(1);
    await card.screenshot({
      path: testInfo.outputPath("추천.png"),
      animations: "disabled",
    });
    await featured.getByText("자세히", { exact: true }).click();
    await expect(
      featured.getByRole("link", { name: "가격비교 보기" }),
    ).toBeVisible();
    await expect(featured.getByText("조건부 적립 100원")).toBeVisible();

    await card.getByText("다른 후보 1개 보기").click();
    await expect(picks).toHaveCount(2);
    const alternative = card
      .getByTestId("purchase-choice-candidate")
      .filter({ hasText: other.store });
    await expect(alternative.getByText(other.difference)).toBeVisible();
    await expect(
      alternative.getByTestId("purchase-choice-planned-coupon"),
    ).toContainText("합성 상점 B");
    const fits = await card.evaluate((el) => el.scrollWidth <= el.clientWidth);
    expect(fits).toBe(true);
    await card.screenshot({
      path: testInfo.outputPath("다른-후보.png"),
      animations: "disabled",
    });
    await clickAndWaitForResponse(
      page,
      alternative.getByRole("button", { name: "고르기" }),
      "POST",
      /\/preview$/,
    );
    expect(previews.at(-1)).toMatchObject({
      candidateId: other.id,
      optionIds: [],
      quantity: 1,
    });
    await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
  });

  await test.step("추천이 없거나 고를 수 없으면 같은 줄로 열고, 하나만 살 수 있으면 추천 표시 없이 크게 보인다", async () => {
    await open({});
    await expect(picks).toHaveCount(2);
    await expect(card.locator("[data-featured]")).toHaveCount(0);
    await open({
      candidates: [main, other, { ...main, id: "sold", available: false }],
      recommendation: {
        candidateId: "sold",
        optionIds: [],
        reason: "합성 추천",
      },
    });
    await expect(picks).toHaveCount(2);
    await expect(card.locator("[data-featured]")).toHaveCount(0);
    await open({
      candidates: [main],
      recommendation: {
        candidateId: main.id,
        optionIds: [],
        reason: "지난번에 산 상품이에요",
      },
    });
    await expect(card.locator("[data-featured]")).toHaveCount(1);
    await expect(card.getByText("지난번에 산 상품이에요")).toBeVisible();
    await expect(card.getByTestId("purchase-choice-recommended")).toHaveCount(
      0,
    );
  });

  await test.step("모두 고를 수 없으면 까닭과 링크를 펼쳐 보인다", async () => {
    await open({
      candidates: [{ ...main, available: false }, other],
      budgetKrw: 10000,
    });
    await expect(picks).toHaveCount(0);
    await expect(
      card.getByTestId("purchase-choice-unavailable").first(),
    ).toBeVisible();
    await expect(card.getByText("예산 10,000원을 넘어요.")).toBeVisible();
    await expect(card.getByRole("link", { name: /합성 상점 B/ })).toBeVisible();
  });

  await test.step("배송비를 모르는 후보에는 상품 값과 예산 안내를 보이고 적립을 뺀 값은 숨긴다", async () => {
    await open({
      candidates: [{ ...main, shippingKrw: undefined }],
      budgetKrw: 18000,
      comparisons: [
        {
          candidateId: main.id,
          title: main.title,
          expectedTotalKrw: 19000,
          expectedRewardKrw: 790,
        },
      ],
    });
    await expect(card.getByTestId("purchase-choice-total")).toHaveText(
      "18,000원",
    );
    await expect(card.getByText("상품 값", { exact: true })).toHaveCount(1);
    await expect(card.getByText(/배송비는 아직 몰라요/)).toBeVisible();
    await expect(card.getByText(/배송비에 따라 예산 18,000원/)).toBeVisible();
    await expect(card.getByText("무료배송")).toHaveCount(0);
    await expect(card.getByTestId("purchase-choice-reward")).toHaveCount(0);
    await expect(picks).toBeEnabled();
  });

  await test.step("회차는 극장별 시간 단추로 묶고 인원 전체의 금액을 보인다", async () => {
    await open({
      candidates: [
        {
          ...showtime("first", "합성 극장 A, 화요일", "10:00 1관"),
          priceKrw: 15000,
        },
        {
          ...showtime("second", "합성 극장 A, 화요일", "12:00 2관"),
          priceKrw: 15000,
        },
        {
          ...showtime("third", "합성 극장 A, 화요일", "14:00 2관"),
          priceKrw: 16000,
        },
        {
          ...showtime("unread", "합성 극장 B, 화요일", "11:30 3관"),
          title: "다른 합성 영화",
        },
        {
          ...showtime("sold", "합성 극장 B, 화요일", "15:00 3관"),
          title: "다른 합성 영화",
          available: false,
        },
      ],
      quantity: 2,
      requestedQuantity: 2,
      quantityUnit: "명",
      comparisons: [
        {
          candidateId: "second",
          title: "합성 영화",
          expectedTotalKrw: 30000,
          expectedRewardKrw: 500,
        },
      ],
      recommendation: {
        candidateId: "first",
        optionIds: [],
        reason: "이른 시간",
      },
    });
    await expect(card.getByTestId("purchase-choice-total")).toHaveText(
      "2명 30,000원",
    );
    await expect(card.getByRole("button", { name: /12:00/ })).toBeHidden();
    await card.getByText("다른 시간", { exact: true }).click();
    const group = card.getByRole("group", { name: "합성 극장 A, 화요일" });
    await expect(group.getByText("2명 · 30,000원")).toBeVisible();
    await expect(
      group.getByRole("button", { name: "12:00 2관", exact: true }),
    ).toBeVisible();
    await expect(
      group.getByRole("button", { name: /14:00 2관.*32,000원/ }),
    ).toBeVisible();
    await expect(
      group.getByText("적립 500원을 빼면 29,500원인 셈이에요"),
    ).toBeVisible();
    await expect(
      card
        .getByRole("group", { name: "합성 극장 B, 화요일" })
        .getByText("다른 합성 영화"),
    ).toBeVisible();
    await expect(
      card.getByRole("button", { name: /15:00 3관/ }),
    ).toBeDisabled();
    await expect(card.getByText(/배송비|사진 없음|수량/)).toHaveCount(0);
    await card.screenshot({
      path: testInfo.outputPath("영화-회차.png"),
      animations: "disabled",
    });
    await clickAndWaitForResponse(
      page,
      card.getByRole("button", { name: "11:30 3관" }),
      "POST",
      /\/preview$/,
    );
    expect(previews.at(-1)).toMatchObject({
      candidateId: "unread",
      quantity: 2,
    });
    await expect(card.getByTestId("purchase-choice-commit")).toHaveCount(0);
  });
});

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});
