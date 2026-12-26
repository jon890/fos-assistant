import { expect, test } from "./fixtures.ts";
import { HANDOFF, STATE } from "./login-card-fixture.ts";
import { taskCardFixture } from "./task-card-fixture.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

/*
 * 대화에 뜬 로그인, 연결, 결제 카드가 바깥 틀의 안쪽 폭을 넘지 않는지 잰다. 접히는 틀(`collapsible`)이 줄을 바꾸지 않는 긴 글만큼
 * 늘어나면 카드가 통째로 밀려 화살표와 단추가 화면 밖으로 나간다. 근거는 docs/features/browser/in-chat-login/design.md 의
 * 「로그인 카드 모양(시안 B)」 이다. 사이트 이름과 안내는 지어낸 값이다.
 */

const LONG_SITE = "customeraccountsignin.verylongexampleshop.example.com";
const LONG_CONNECTOR =
  "여러 판매처의 주문과 배송 내역을 한 번에 모아 읽는 아주 긴 이름의 쇼핑 플러그인";
const LONG_MESSAGE =
  "보안을 위해 등록된 휴대폰에서 본인 확인을 마친 뒤 처음 화면으로 돌아와 다시 로그인해 주세요.";
const LONG = { ...STATE, site: "example.com", siteName: LONG_SITE };
const OFFER_ID = "1a2b3c4d-0000-4000-8000-0000000000e1";
const FAR = "2099-01-01T00:00:00Z";
const AGENT = { code: "shopping", name: "쇼핑", icon: null, color: null };

/** 카드가 놓이는 자리다. 답 아래, 일 하나를 맡긴 카드, 하위 작업이 여럿인 카드의 줄이다. */
type Place = "answer" | "task" | "work";
const PLACES: Record<Place, string> = {
  answer: "답 아래",
  task: "맡긴 일 카드",
  work: "하위 작업 줄",
};

/** 자리마다 카드를 감싼 바깥 틀의 `data-testid` 다. */
const OUTER: Record<Place, string> = {
  answer: "assistant-message",
  task: "task-card",
  work: "task-card",
};

type Shown = {
  name: string;
  /** 잴 카드의 `data-testid` 다 */
  testId: string;
  /** 다 그려졌는지 볼 글이다 */
  text: string;
  /** 로그인 카드의 상태다 */
  login?: object;
  /** 넘기기에 덮을 칸이다 */
  handoff?: object;
  /** 접힌 카드를 눌러 펼친 뒤 잰다 */
  open?: string;
  offer?: object;
  /** 끝난 카드가 잠시 뒤 보내는 닫기를 거절해 마치지 못한 카드로 남긴다. 아니면 닫기의 답을 붙잡아 재는 동안 카드를 남긴다 */
  refuseClose?: boolean;
};

const LOGIN_CARDS: Shown[] = [
  {
    name: "접힌 카드",
    testId: "login-card",
    text: `${LONG_SITE} 로그인하기`,
    login: LONG,
  },
  {
    name: "저장 안내가 붙은 입력 카드",
    testId: "login-card",
    text: "로그인 정보를 저장해",
    login: {
      ...LONG,
      // 저장 안내는 서버가 저장한다고 답할 때만 보인다
      savesLogin: true,
      providers: [
        {
          id: "00112233aabbccdd",
          name: "아주 긴 이름의 간편 로그인 서비스",
          label: "아주 긴 이름의 간편 로그인 서비스로 계속하기",
        },
      ],
    },
    open: "로그인하기",
  },
  {
    name: "사람이 할 단계의 카드",
    testId: "login-card",
    text: "본인 확인을 마친 뒤",
    login: { ...LONG, step: "HUMAN", fields: [], siteMessage: LONG_MESSAGE },
  },
  {
    name: "로그인하는 중의 한 줄",
    testId: "login-card",
    text: "로그인해 볼게요",
    login: { ...LONG, step: "WORKING", fields: [], working: "credentials" },
  },
  {
    name: "저장 안내가 붙은 끝난 카드",
    testId: "login-card",
    text: "로그인 정보를 저장했어요",
    login: { ...LONG, step: "DONE", fields: [], notice: "saved", tab: null },
  },
  {
    name: "마침이 거절된 끝난 카드",
    testId: "login-card",
    text: "로그인을 아직 마치지 못했어요",
    login: { ...LONG, step: "DONE", fields: [], notice: "saved", tab: null },
    refuseClose: true,
  },
  {
    name: "거부 카드",
    testId: "login-card",
    text: "저장해 둘게요(확인 안 됨)",
    login: {
      ...LONG,
      step: "REJECTED",
      fields: [],
      screen: "primary",
      siteMessage: LONG_MESSAGE,
      saved: "unverified",
    },
  },
];

const CONNECTION = {
  connectorId: "career",
  connectorTitle: LONG_CONNECTOR,
  status: "READY",
  saved: false,
  available: true,
  oauth: null,
  fields: [
    {
      key: "token",
      label: "GitHub token",
      description: LONG_MESSAGE,
      secret: true,
      required: true,
      pattern: null,
      options: false,
      guideUrl: "https://example.com/settings/tokens/new",
      guideText: LONG_MESSAGE,
    },
  ],
  examples: ["커리어 기록 찾기", "이력서 초안 쓰기", "프로필 고치기"],
  actionSummary: "DIRECT",
  secretCopied: false,
};

const CONNECTION_CARDS: Shown[] = [
  {
    name: "접힌 연결 카드",
    testId: "connection-card",
    text: "연결이 필요해요",
    handoff: { need: "CONNECTION", tab: null },
  },
  {
    name: "펼친 연결 카드",
    testId: "connection-card",
    text: "만드는 방법",
    handoff: { need: "CONNECTION", tab: null },
    open: "연결하기",
  },
];

/** 결제를 승인하는 카드다 */
const APPROVAL_CARD: Shown = {
  name: "최종 결제 확인 카드",
  testId: "product-offer-card",
  text: "18,900원",
  offer: {
    offerId: OFFER_ID,
    status: "OPEN",
    expiresAt: FAR,
    snapshot: {
      v: 1,
      title: LONG_CONNECTOR,
      image_url: null,
      last_purchase: null,
      compare_url: null,
      sellers: [],
      others: [],
      defaults: null,
    },
    choice: null,
    actionId: null,
    purchaseApproval: {
      offerId: OFFER_ID,
      revision: 1,
      expiresAt: FAR,
      title: LONG_CONNECTOR,
      options: [LONG_MESSAGE],
      quantity: 1,
      orderTotalKrw: 18900,
      usablePointsKrw: 0,
      status: "READY",
      facts: [],
      choices: [
        {
          kind: "points",
          selected: "NONE",
          options: [
            {
              id: "NONE",
              label: "쓰지 않기",
              pointsKrw: 0,
              chargeKrw: 18900,
              enabled: true,
            },
          ],
        },
      ],
    },
  },
};

/** 맡긴 구매의 결제 조건 단계 카드다 */
const CHOICE_CARD: Shown = {
  name: "구매 고르기 카드",
  testId: "purchase-choice-card",
  text: "18,900원",
  offer: {
    offerId: OFFER_ID,
    status: "OPEN",
    expiresAt: FAR,
    snapshot: { title: LONG_CONNECTOR },
    choice: null,
    actionId: null,
    purchaseApproval: null,
    lastChoice: {
      stage: "READY",
      revision: 1,
      expiresAt: FAR,
      intent: "BUY",
      candidateId: "mug",
      candidates: [
        {
          id: "mug",
          title: LONG_CONNECTOR,
          store: "아주 긴 이름의 예시 판매처 공식 온라인 매장",
          url: "https://shop.example/a/mug",
          priceKrw: 15900,
          shippingKrw: 3000,
          available: true,
          options: [],
        },
      ],
      quantity: 1,
      budgetKrw: 20000,
      optionIds: [],
      loading: false,
      pointsKrw: 0,
      conditions: {
        shippingKrw: 3000,
        discountKrw: 0,
        destination: "집",
        pointsSupported: false,
        cardsSupported: true,
        cards: [
          {
            id: "2b3c4d5e-0000-4000-8000-0000000000a1",
            label: "아주 긴 이름의 합성 제휴 신용카드 •••• 1234",
          },
        ],
        ready: true,
        combinations: [
          { pointsKrw: 0, discountKrw: 0, orderTotalKrw: 18900 },
          { discountKrw: 0, orderTotalKrw: 18900 },
        ],
      },
      orderTotalKrw: 18900,
      chargeKrw: 18900,
      canPreview: true,
      canCommit: true,
      canConfirmPrice: false,
      canCancel: true,
      canRetry: false,
    },
  },
};

/** 끝난 로그인 카드가 닫기를 보내기까지의 시간이다(`use-login-card.ts` 의 `DONE_DELAY_MS`). */
const DONE_DELAY_MS = 1_500;

const handoffIdOf = (index: number) =>
  `0190f5b4-0000-7000-8000-${String(index + 1).padStart(12, "0")}`;
const offerIdOf = (index: number) =>
  `1a2b3c4d-0000-4000-8000-${String(index + 1).padStart(12, "0")}`;

/** 대화 하나를 만들고 카드를 모두 함께 띄운다. 카드마다 번호가 다르고, 맡긴 일은 카드마다 하나씩 둔다. */
async function openCards(page: Page, place: Place, cards: Shown[]) {
  const created = await page.request.post("/api/chat", {
    data: { text: "사이트에서 확인해 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  const api = `**/api/chat/conversations/${conversationId}`;
  await page.route(`${api}/events`, () => new Promise<void>(() => {}));
  await page.route(`${api}/connector-actions`, (route) =>
    route.fulfill({ json: [] }),
  );
  await page.route(`${api}/handoffs`, (route) =>
    route.fulfill({
      json: cards.flatMap((shown, index) =>
        shown.offer
          ? []
          : [
              {
                ...HANDOFF,
                handoffId: handoffIdOf(index),
                connectorTitle: LONG_CONNECTOR,
                originExecutionId: executionId,
                ...shown.handoff,
              },
            ],
      ),
    }),
  );
  await page.route(`${api}/product-offers`, (route) =>
    route.fulfill({
      json: cards.flatMap((shown, index) =>
        shown.offer
          ? [offerOf(shown.offer, offerIdOf(index), executionId)]
          : [],
      ),
    }),
  );
  await page.route(`${api}/tasks`, (route) =>
    route.fulfill({
      json: {
        cards:
          place === "answer"
            ? []
            : cards.map((shown, index) =>
                taskOf(executionId, place, shown, index),
              ),
        recheckAt: null,
      },
    }),
  );
  for (const [index, shown] of cards.entries()) {
    const handoff = `**/handoffs/${handoffIdOf(index)}`;
    await page.route(`${handoff}/login`, (route) =>
      route.fulfill({ json: shown.login }),
    );
    await page.route(`${handoff}/connection`, (route) =>
      route.fulfill({ json: CONNECTION }),
    );
    await page.route(`${handoff}/close`, (route) =>
      shown.refuseClose
        ? route.fulfill({ status: 500, json: { code: "INTERNAL_ERROR" } })
        : new Promise<void>(() => {}),
    );
  }
  await page.goto(`/chat/${conversationId}`);
}

/** 승인 칸의 번호까지 그 카드의 번호로 맞춘 상품 고르기다. */
function offerOf(offer: object, offerId: string, rootExecutionId: number) {
  const { purchaseApproval } = offer as { purchaseApproval: object | null };
  return {
    ...offer,
    offerId,
    rootExecutionId,
    purchaseApproval: purchaseApproval && { ...purchaseApproval, offerId },
  };
}

/** 그 번호의 카드다. 자리(`place`)의 틀 안에서만 찾는다. */
function cardOf(page: Page, place: Place, shown: Shown, index: number) {
  const slot = shown.offer
    ? `[data-product-offer="${offerIdOf(index)}"]`
    : `[data-card-slot="${handoffIdOf(index)}"]`;
  return page.getByTestId(OUTER[place]).locator(slot).getByTestId(shown.testId);
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

function taskOf(
  answerExecutionId: number,
  place: Place,
  shown: Shown,
  index: number,
) {
  const line = (subtaskId: number, name: string, waits: boolean) => ({
    subtaskId,
    asks: [],
    lastStepAt: null,
    name,
    agent: AGENT,
    state: waits ? ("NEEDS_ACTION" as const) : ("RUNNING" as const),
    progress: null,
    handoffIds: waits && !shown.offer ? [handoffIdOf(index)] : [],
    approvalIds: [],
    offerIds: waits && shown.offer ? [offerIdOf(index)] : [],
    report: null,
    stepCount: 1,
  });
  return taskCardFixture({
    workId: 91 + index,
    answerExecutionId,
    state: "NEEDS_ACTION",
    agent: AGENT,
    startedAt: "2026-12-08T00:00:00Z",
    handoffIds: shown.offer ? [] : [handoffIdOf(index)],
    title: "주문 내역 확인",
    subtasks: [
      line(601 + index * 2, "주문 내역 확인", true),
      ...(place === "work" ? [line(602 + index * 2, "배송 확인", false)] : []),
    ],
  });
}

/**
 * 카드와 바깥 틀의 안쪽, 카드에서 가장 오른쪽에 있는 단추와 줄이지 않은 글의 오른쪽 끝을 잰다. 말줄임하는 글은 상자만 보고, 화면 읽기만
 * 읽는 1px 상자는 뺀다.
 */
function measure(card: Locator, place: Place) {
  return card.evaluate((card, outerId) => {
    const outer = card.closest(`[data-testid="${outerId}"]`)!;
    const style = getComputedStyle(outer);
    const box = card.getBoundingClientRect();
    const inner =
      outer.getBoundingClientRect().right -
      parseFloat(style.paddingRight) -
      parseFloat(style.borderRightWidth);
    let widest = { right: 0, what: "" };
    const see = (right: number, what: string) => {
      if (right > widest.right) widest = { right, what };
    };
    for (const element of card.querySelectorAll("*")) {
      const rect = element.getBoundingClientRect();
      if (rect.width <= 1 || !element.checkVisibility()) continue;
      see(rect.right, element.tagName.toLowerCase());
    }
    const texts = document.createTreeWalker(card, NodeFilter.SHOW_TEXT);
    for (let node = texts.nextNode(); node; node = texts.nextNode()) {
      const parent = node.parentElement!;
      if (!node.textContent?.trim() || !parent.checkVisibility()) continue;
      if (parent.clientWidth === 1) continue;
      if (getComputedStyle(parent).textOverflow === "ellipsis") continue;
      const range = document.createRange();
      range.selectNodeContents(node);
      see(
        range.getBoundingClientRect().right,
        `글 "${node.textContent.slice(0, 20)}"`,
      );
    }
    return {
      right: box.right,
      inner,
      widest: widest.right,
      what: widest.what,
    };
  }, OUTER[place]);
}

for (const place of Object.keys(PLACES) as Place[])
  test(`${PLACES[place]}에 뜬 카드는 긴 이름과 안내에도 바깥 틀의 안쪽을 넘지 않는다 @both`, async ({
    page,
  }) => {
    // 답 아래에 바로 뜬 결제 카드는 접히는 틀에 들지 않고, 그 폭은 구매 카드 spec 이 360px 에서 본다
    const payments = place === "answer" ? [] : [APPROVAL_CARD, CHOICE_CARD];
    const cards = [...LOGIN_CARDS, ...CONNECTION_CARDS, ...payments];
    await page.clock.install();
    await openCards(page, place, cards);
    const check = (shown: Shown, index: number) =>
      test.step(shown.name, async () => {
        const card = cardOf(page, place, shown, index);
        if (shown.open)
          await card.getByRole("button", { name: shown.open }).click();
        await expect(card).toContainText(shown.text);
        const size = await measure(card, place);
        // 카드는 바깥 틀의 안쪽을 꼭 채운다. 소수점 자리의 배치만큼은 봐준다
        expect
          .soft(
            Math.abs(size.right - size.inner),
            `${shown.name}: 카드의 오른쪽 끝 ${size.right}, 틀의 안쪽 ${size.inner}`,
          )
          .toBeLessThanOrEqual(1);
        expect
          .soft(size.widest, `${shown.name}: 카드 안 ${size.what}`)
          .toBeLessThanOrEqual(size.right + 1);
        if (shown.name !== "접힌 카드") return;
        // 화살표는 접힌 카드 단추의 맨 오른쪽에 있다. 옆으로 밀린 것을 되돌리지 않게 세로로만 옮겨 본다
        await card.evaluate((element) => {
          const scroll = element.closest('[data-testid="message-scroll"]')!;
          scroll.scrollTop +=
            element.getBoundingClientRect().top -
            scroll.getBoundingClientRect().top -
            scroll.clientHeight / 2;
        });
        const arrow = card.getByTestId("login-card-open").locator("svg").last();
        await expect.soft(arrow).toBeInViewport({ ratio: 1 });
      });

    const refused = cards.findIndex((shown) => shown.refuseClose);
    for (const [index, shown] of cards.entries())
      if (index !== refused) await check(shown, index);
    // 끝난 카드가 닫기를 보내 거절되게 시간을 넘긴다. 카드가 끝난 것을 읽은 뒤라야 그 시간을 센다. 앞 카드를 재는 동안 시간이 흘러 이미
    // 거절됐어도 된다
    await expect(cardOf(page, place, cards[refused]!, refused)).toContainText(
      /로그인 정보를 저장했어요|로그인을 아직 마치지 못했어요/,
    );
    await page.clock.fastForward(DONE_DELAY_MS);
    await check(cards[refused]!, refused);
  });
