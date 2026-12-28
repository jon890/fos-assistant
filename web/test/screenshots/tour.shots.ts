import { mkdir } from "node:fs/promises";
import { join } from "node:path";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import type { DemoScript } from "../../../test/e2e/fake-hermes.ts";
import { CONNECTOR_DEFAULTS } from "../browser/connector-fixture.ts";
import {
  expect,
  hermesBaseUrl,
  PERSONA_AGENT_CODE,
  PERSONA_EMPTY_AGENT_CODE,
  SWITCH_AGENT_CODE,
  setSession,
  test,
} from "../browser/fixtures.ts";
import { saveGroupModelTiers, usePrimary } from "../browser/helpers.ts";
import { asPage, messagePages } from "../browser/message-pages.ts";
import {
  CONTROL_PLANE_BASE_URL,
  JWT_SECRET,
  TEST_EMAIL,
} from "../browser/settings.ts";

/**
 * README 에 넣는 화면을 README 에 나오는 순서로 찍는다.
 *
 * <p>화면에 보이는 값은 모두 이 파일이 넣은 지어낸 데이터다. 사람 이름은 `Alex` 이고 가게, 상품, 카드, 사이트 이름도
 * 지어냈다. 대화의 글과 작업 과정은 가짜 Hermes 에 대본으로 넣어 실제 흐름으로 만든다. 가짜 Hermes 로 만들 수 없는 카드
 * (제안, 상품 고르기, 결제 승인, 로그인)와 연결 목록만 브라우저 테스트와 같이 응답을 정해 준다.
 */

const IMAGE_DIR = join(import.meta.dirname, "../../../docs/images");
const USER = { email: TEST_EMAIL, name: "Alex" };

/** 휴대폰 사진의 화면 크기다. 브라우저 검사의 mobile 프로젝트와 같다. */
const PHONE = { width: 390, height: 844 };

/** 대화 사진의 폭이다. 대화 칸의 폭은 정해져 있어 화면이 넓으면 양옆이 비고 글이 작게 보인다. */
const CHAT_WIDTH = 1080;

/**
 * 그룹의 다섯 단계다. 브라우저 검사는 셋만 채우지만 사진에는 Instant 부터 Pro 까지 모두 보인다. 모델은 가짜 Hermes 의
 * 모델 목록에 있는 것만 저장된다.
 */
const ALL_TIERS = [
  ["INSTANT", "example-fast", "low"],
  ["MEDIUM", "example-balanced", "medium"],
  ["HIGH", "example-deep", "high"],
  ["EXTRA_HIGH", "example-deep", "xhigh"],
  ["PRO", "example-deep", "max"],
].map(([tier, model, reasoningEffort]) => ({
  tier,
  provider: "openai-codex",
  model,
  reasoningEffort,
}));

/** 브라우저 검사가 심어 둔 에이전트다. 화면에 검사용 이름이 나오지 않게 끈다. */
const SEEDED_AGENT_CODES = [
  "browser",
  SWITCH_AGENT_CODE,
  PERSONA_AGENT_CODE,
  PERSONA_EMPTY_AGENT_CODE,
];

/** 부탁 하나와 그 답이다. */
type Exchange = { question: string; answer: string };

const LUNCH: Exchange[] = [
  {
    question:
      "토요일에 부모님이랑 점심 먹을 곳 좀 찾아 줘. 엄마는 매운 걸 못 드셔",
    answer: [
      "맵지 않은 메뉴가 있고 주차가 되는 곳으로 세 곳을 골랐어요.",
      "",
      "| 식당 | 대표 메뉴 | 차로 | 주차 | 토요일 예약 |",
      "| --- | --- | --- | --- | --- |",
      "| 구름밥상 | 들깨버섯탕, 보리굴비 | 15분 | 무료 | 12시, 1시 가능 |",
      "| 솔숲한상 | 한정식 | 25분 | 무료 | 1시 30분만 가능 |",
      "| 달빛손칼국수 | 바지락칼국수 | 10분 | 2시간 무료 | 예약 없이 대기 |",
      "",
      "저는 **구름밥상**을 권해요. 방이 따로 있어 조용하고, 어머니가 드실 만한 맵지 않은 탕이 많아요.",
    ].join("\n"),
  },
  {
    question: "구름밥상 12시로 할게. 금요일 저녁에 한 번 더 알려 줘",
    answer:
      "금요일 저녁 7시에 가는 길과 주차 안내를 함께 알려 드릴게요. 예약 전화번호는 할 일에 적어 두었어요.",
  },
];

const TRIP: Exchange = {
  question: "이번 주말에 1박 2일로 바다 보러 가고 싶어. 계획 좀 짜 줘",
  answer: "주말 여행 계획을 정리했어요.",
};
const TRIP_EVENTS: Record<string, unknown>[] = [
  { event: "tool.started", tool: "memory_read", preview: "여행 취향" },
  { event: "tool.completed", tool: "memory_read", duration: 0.2, error: false },
  { event: "tool.started", tool: "web_search", preview: "주말 바닷가 날씨" },
  { event: "tool.completed", tool: "web_search", duration: 1.4, error: false },
  {
    event: "subagent.start",
    goal: "바다가 보이고 주차가 되는 숙소를 찾는다",
    model: "example-fast",
    child_session_id: "child-stay",
  },
  {
    event: "subagent.complete",
    goal: "바다가 보이고 주차가 되는 숙소를 찾는다",
    model: "example-fast",
    child_session_id: "child-stay",
    status: "completed",
    duration_seconds: 6.2,
    input_tokens: 12300,
    output_tokens: 410,
  },
  {
    event: "subagent.start",
    goal: "토요일 아침 출발 기준으로 가는 길을 비교한다",
    model: "example-fast",
    child_session_id: "child-route",
  },
  { event: "tool.started", tool: "web_extract", preview: "해안 산책로 안내" },
];

/** 브리핑 앞에 남아 있는 어제저녁의 대화다. */
const LAST_NIGHT: Exchange = {
  question: "내일 치과 몇 시였지?",
  answer: "내일 오후 3시예요. 아침에 나갈 시간도 같이 알려 드릴게요.",
};
const BRIEFING: Exchange = {
  question: "아침 브리핑",
  answer: [
    "좋은 아침이에요, Alex. 오늘은 오후에 비가 와서 치과 가실 때 우산을 챙기시면 좋겠어요.",
    "",
    '<result title="오늘 챙길 일">',
    '<item emoji="🦷" note="오후 3시. 2시 30분에 나가면 여유 있어요">치과 정기 검진</item>',
    '<item emoji="🌧️" note="오후 2시부터 저녁까지, 낮 기온 17도">비 소식</item>',
    '<item emoji="📦" note="오늘 저녁 전에 문 앞에 놓아 준대요">주문한 화분 도착</item>',
    '<item emoji="🧾" note="내일이 마감이에요">관리비 내기</item>',
    "</result>",
  ].join("\n"),
};
const BRIEFING_SUGGESTION = {
  id: "0190f5b4-0000-7000-8000-00000000b001",
  title: "금요일 소풍 준비물 챙기기",
  status: "PROPOSED",
  dueAt: null,
  waiting: false,
  conversationId: null,
  proposed: true,
  createdAt: "2026-12-04T00:00:00Z",
  acceptedAt: null,
  closedAt: null,
  startText:
    "금요일 소풍 준비물을 장보기 목록으로 정리해 줘. 집에 있는 건 빼고 알려 줘",
  proposal: {
    reason: "어제 온 학교 안내 메일에 도시락과 돗자리, 여벌 옷이 적혀 있어요.",
    source: "메일",
    offer: "준비물을 장보기 목록으로 정리해 드릴게요.",
  },
};

const SOYMILK: Exchange = {
  question: "두유 다 떨어졌어. 지난번에 산 걸로 찾아 줘",
  answer:
    "지난달에 산 검은콩 두유를 세 곳에서 찾았어요. 배송비까지 더하면 **구름장터**가 가장 싸요.",
};
const SOYMILK_ORDER: Exchange = {
  question: "두유는 구름장터에서 살게",
  answer:
    "주문서까지 준비했어요. 금액과 배송지를 확인하고 결제를 눌러 주세요. 누르기 전에는 결제하지 않아요.",
};
const OFFER_ID = "1a2b3c4d-0000-4000-8000-000000000001";
const FAR = "2099-01-01T00:00:00Z";
const IMAGE_URL = "https://images.example.com/soymilk.svg";
/** 상품 사진 자리에 넣는 그림이다. 실제 상품 사진을 쓰지 않으려고 직접 그렸다. */
const SOYMILK_IMAGE = [
  '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">',
  '<rect width="64" height="64" fill="#efe4d2"/>',
  '<path d="M20 20l5-9h14l5 9z" fill="#5b4a3f"/>',
  '<rect x="20" y="20" width="24" height="36" rx="2" fill="#fffaf0"/>',
  '<rect x="20" y="30" width="24" height="16" fill="#7a6455"/>',
  '<ellipse cx="28" cy="38" rx="4" ry="5" fill="#2f2621"/>',
  '<ellipse cx="36" cy="39" rx="4" ry="5" fill="#2f2621"/>',
  "</svg>",
].join("");

function seller(
  store: string,
  path: string,
  price: number,
  shipping: { fee_krw: number; free_over_krw: number | null },
  sweetExtra = 0,
) {
  return {
    store,
    url: `https://shop.example.com/${path}`,
    price_krw: price,
    options: [
      {
        name: "맛",
        values: [
          { label: "담백한 맛", extra_krw: 0, sold_out: false },
          { label: "달콤한 맛", extra_krw: sweetExtra, sold_out: false },
        ],
      },
    ],
    options_unknown: false,
    shipping,
    regional_extra: false,
  };
}

const CLOUD_MARKET = seller("구름장터", "cloud/1", 17900, {
  fee_krw: 0,
  free_over_krw: null,
});
const OFFER = {
  offerId: OFFER_ID,
  status: "OPEN",
  expiresAt: FAR,
  snapshot: {
    v: 1,
    title: "고소한 검은콩 두유 190ml 24팩",
    image_url: IMAGE_URL,
    last_purchase: { amount_krw: 18500, paid_at: "2026.11.20" },
    compare_url: "https://compare.example.com/soymilk",
    sellers: [
      CLOUD_MARKET,
      seller("들판마켓", "field/2", 16900, {
        fee_krw: 3000,
        free_over_krw: 40000,
      }),
      seller(
        "별빛상회",
        "star/3",
        19800,
        { fee_krw: 0, free_over_krw: null },
        500,
      ),
    ],
    others: [
      {
        store: "나무가게",
        price_krw: 18200,
        url: "https://shop.example.com/tree/4",
      },
    ],
    defaults: { options: ["담백한 맛"], quantity: 2 },
  },
  choice: null,
  actionId: null,
};
/** 구름장터를 고른 뒤 주문서에서 읽은 값으로 결제를 묻는 카드다. */
const PURCHASE = {
  ...OFFER,
  status: "CHOSEN",
  snapshot: {
    ...OFFER.snapshot,
    last_purchase: null,
    compare_url: null,
    sellers: [CLOUD_MARKET],
    others: [],
  },
  choice: { store: "구름장터", total_krw: 35800, quantity: 2 },
  purchaseApproval: {
    offerId: OFFER_ID,
    revision: 1,
    expiresAt: FAR,
    title: OFFER.snapshot.title,
    options: ["담백한 맛"],
    quantity: 2,
    orderTotalKrw: 35800,
    usablePointsKrw: 1300,
    status: "READY",
    facts: [
      { kind: "shipping", text: "집 (기본 배송지)" },
      { kind: "delivery", text: "모레 도착 예정" },
    ],
    choices: [
      {
        kind: "points",
        selected: "ALL",
        options: [
          {
            id: "ALL",
            label: "모두 쓰기",
            pointsKrw: 1300,
            chargeKrw: 34500,
            enabled: true,
          },
          {
            id: "NONE",
            label: "쓰지 않기",
            pointsKrw: 0,
            chargeKrw: 35800,
            enabled: true,
          },
        ],
      },
      {
        kind: "payment_method",
        selected: "2a2b3c4d-0000-4000-8000-0000000000a1",
        options: [
          {
            id: "2a2b3c4d-0000-4000-8000-0000000000a1",
            label: "구름카드 (끝자리 1234)",
          },
        ],
      },
    ],
  },
};

const DELIVERY: Exchange = {
  question: "구름장터에서 어제 시킨 거 언제 오는지 봐 줘",
  answer:
    "구름장터에 로그인해야 배송 상태를 볼 수 있어요. 아래 카드에서 로그인해 주시면 바로 이어서 확인할게요.",
};
const LOGIN_HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000aa",
  connectorId: "demo-shop",
  connectorTitle: "구름장터",
  need: "LOGIN",
  tab: "ABC123",
  createdAt: "2026-12-04T00:00:00Z",
};
const LOGIN_STATE = {
  site: "cloud-market.example",
  siteName: "구름장터",
  step: "CREDENTIALS",
  fields: ["username", "password"],
  notice: null,
  tab: "ABC123",
  savesLogin: true,
};

const DINNER: Exchange = {
  question: "냉장고에 두부랑 애호박, 달걀 있어. 저녁 뭐 해 먹지?",
  answer: [
    "20분이면 되는 **애호박 두부 달걀찌개** 어때요? 맵지 않아서 아이도 같이 먹을 수 있어요.",
    "",
    "1. 애호박 반 개와 두부 반 모를 한입 크기로 썰어요.",
    "2. 물 500ml에 새우젓 반 숟갈을 넣고 끓여요.",
    "3. 애호박을 3분 끓인 뒤 두부를 넣어요.",
    "4. 달걀 두 개를 풀어 두르고 불을 꺼요.",
    "",
    "대파가 있으면 마지막에 조금 올려 주세요. 새우젓이 없으면 국간장 한 숟갈로 바꿔도 돼요.",
  ].join("\n"),
};

const EXCHANGES = [
  ...LUNCH,
  LAST_NIGHT,
  BRIEFING,
  SOYMILK,
  SOYMILK_ORDER,
  DELIVERY,
  DINNER,
];

async function controlPlaneToken(): Promise<string> {
  return new SignJWT({ name: USER.name })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(TEST_EMAIL)
    .setIssuedAt()
    .setExpirationTime("5m")
    .sign(new TextEncoder().encode(JWT_SECRET));
}

async function script(body: DemoScript): Promise<void> {
  const response = await fetch(`${await hermesBaseUrl()}/__test/script`, {
    method: "POST",
    body: JSON.stringify(body),
  });
  if (!response.ok) throw new Error(`대본을 넣지 못했다: ${response.status}`);
}

async function disableSeededAgents(): Promise<void> {
  const token = await controlPlaneToken();
  for (const code of SEEDED_AGENT_CODES) {
    const response = await fetch(
      `${CONTROL_PLANE_BASE_URL}/api/v1/admin/agents/${code}`,
      {
        method: "PATCH",
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          enabled: false,
          ownerEmail: TEST_EMAIL,
        }),
      },
    );
    if (!response.ok)
      throw new Error(
        `검사용 에이전트를 끄지 못했다: ${code} ${response.status}`,
      );
  }
}

async function createAgent(page: Page, name: string): Promise<string> {
  const response = await page.request.post("/api/agents", { data: { name } });
  expect(response.status()).toBe(201);
  return ((await response.json()) as { code: string }).code;
}

async function shot(page: Page, name: string): Promise<void> {
  await mkdir(IMAGE_DIR, { recursive: true });
  // 깜빡이는 커서와 도는 표시가 찍는 순간마다 달라지지 않게 움직임을 멈춘다.
  await page.screenshot({
    path: join(IMAGE_DIR, `${name}.png`),
    animations: "disabled",
    caret: "hide",
  });
}

test.describe.configure({ mode: "serial" });

let lifeAgent = "";

test.beforeEach(async ({ context }) => {
  await setSession(context, USER);
});

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("데모 데이터를 넣는다", async ({ page }) => {
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  lifeAgent = await createAgent(page, "생활 비서");
  await createAgent(page, "여행 계획");
  await createAgent(page, "자료 조사");
  // 대화는 기본 비서로만 열린다. 생활 비서를 기본 비서로 둔 뒤에 검사용 에이전트를 끈다.
  await usePrimary(TEST_EMAIL, lifeAgent);
  await disableSeededAgents();
  await saveGroupModelTiers(page, ALL_TIERS, "MEDIUM");

  await script({
    input: TRIP.question,
    output: TRIP.answer,
    events: TRIP_EVENTS,
    pause: true,
  });
  for (const { question, answer } of EXCHANGES)
    await script({ input: question, output: answer, events: [] });
});

/** 부탁을 보내 답까지 저장한다. 화면을 열기 전에 응답을 정할 수 있게 웹 API 로 보낸다. */
async function talk(page: Page, { question, answer }: Exchange) {
  const created = await page.request.post("/api/chat", {
    data: { text: question, agentCode: lifeAgent },
  });
  expect(created.ok(), await created.text()).toBeTruthy();
  const turn = (await created.json()) as {
    conversationId: string;
    executionId: number;
  };
  // 답이 저장된 뒤에 화면을 열어야 쓰는 중 표시가 사진에 남지 않는다.
  await expect
    .poll(
      async () =>
        (
          await page.request.get(
            `/api/chat/conversations/${turn.conversationId}/messages/page`,
          )
        ).text(),
      { timeout: 30_000 },
    )
    .toContain(JSON.stringify(answer).slice(1, 30));
  return turn;
}

/** 그 대화의 카드 목록 응답을 정한다. */
async function cards(
  page: Page,
  conversationId: string,
  kind: string,
  json: unknown,
) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/${kind}`,
    (route) => route.fulfill({ json }),
  );
}

/**
 * 대화를 열고 처음부터 `target` 까지 한 화면에 온전히 보이는지 확인한 뒤 찍는다. 카드는 답보다 먼저 떴다가 답 아래로 옮겨질 수 있어 답을
 * 먼저 기다린다.
 */
async function shotConversation(
  page: Page,
  conversationId: string,
  target: Locator,
  name: string,
  prepare?: () => Promise<void>,
) {
  await page.goto(`/chat/${conversationId}`);
  const answer = page.getByTestId("assistant-message").first();
  await expect(answer).toBeVisible({ timeout: 30_000 });
  await prepare?.();
  await expect(target).toBeVisible();
  await page.mouse.move(0, 0);
  const question = page.getByTestId("user-message").first();
  if ((await question.count()) > 0)
    await expect(question).toBeInViewport({ ratio: 0.99 });
  await expect(answer).toBeInViewport({ ratio: 0.99 });
  await expect(target).toBeInViewport({ ratio: 0.99 });
  await shot(page, name);
}

test("기본 비서와의 대화", async ({ page }) => {
  await page.setViewportSize({ width: CHAT_WIDTH, height: 960 });
  let conversationId = "";
  for (const exchange of LUNCH)
    ({ conversationId } = await talk(page, exchange));
  await shotConversation(
    page,
    conversationId,
    page.getByTestId("assistant-message").last(),
    "tour-01-conversation",
  );
});

test("답을 만드는 중", async ({ page, hermes }) => {
  await page.setViewportSize({ width: CHAT_WIDTH, height: 760 });
  await page.goto("/");
  const composer = page.getByRole("textbox", { name: "메시지" });
  await expect(composer).toBeEnabled({ timeout: 30_000 });
  await composer.fill(TRIP.question);
  await page.getByRole("button", { name: "보내기" }).click();
  const block = page.getByTestId("activity-block").last();
  await expect(block).toBeVisible({ timeout: 30_000 });
  await block.getByTestId("activity-toggle").click();
  await expect(block.getByText("웹 페이지를 읽고 있어요").last()).toBeVisible();
  // 맡긴 일은 한 줄로 묶여 있다. 펼쳐서 일마다의 줄을 보인다.
  await block.getByTestId("activity-group-toggle").click();
  await expect(block.getByText(/가는 길을 비교한다/)).toBeVisible();
  // 방금 시작한 0초가 아니라 조금 일한 뒤의 모습을 찍는다.
  await expect(block.getByTestId("activity-toggle")).toContainText(/[8-9]초/, {
    timeout: 20_000,
  });
  await page.mouse.move(0, 0);
  await shot(page, "tour-02-working");
  await hermes.releaseLongActivity();
  await expect(
    page.locator('[data-testid="activity-block"][data-mode="saved"]').last(),
  ).toBeVisible({ timeout: 30_000 });
});

/** 한국 시간으로 오늘에서 `days` 를 뺀 날의 그 시각이다. */
function koreanTime(days: number, time: string): string {
  const day = new Intl.DateTimeFormat("sv-SE", {
    timeZone: "Asia/Seoul",
  }).format(new Date(Date.now() - days * 86_400_000));
  return `${day}T${time}:00+09:00`;
}

test("비서가 먼저 남긴 아침 브리핑과 제안", async ({ page }) => {
  await page.setViewportSize({ width: CHAT_WIDTH, height: 1140 });
  await talk(page, LAST_NIGHT);
  const { conversationId, executionId } = await talk(page, BRIEFING);
  // 브리핑은 사람이 묻지 않아도 아침에 온다. 답을 만들려고 보낸 글은 빼고, 시각을 어제저녁과 오늘 아침으로 바꾼다.
  await page.route(messagePages(conversationId), async (route) => {
    const response = await route.fetch();
    const { messages } = (await response.json()) as {
      messages: { content: string; executionId: number | null }[];
    };
    await route.fulfill({
      response,
      json: asPage(
        messages
          .filter(({ content }) => content !== BRIEFING.question)
          .map((message) => ({
            ...message,
            createdAt:
              message.executionId === executionId
                ? koreanTime(0, "07:30")
                : koreanTime(1, "21:10"),
          })),
      ),
    });
  });
  await cards(page, conversationId, "follow-ups", [
    { followUp: BRIEFING_SUGGESTION, answerExecutionId: executionId },
  ]);
  await shotConversation(
    page,
    conversationId,
    page.getByTestId("follow-up-card"),
    "tour-03-briefing",
    async () => {
      await expect(page.getByTestId("result-card")).toBeInViewport({
        ratio: 0.99,
      });
    },
  );
});

test("상품 후보를 고르는 카드", async ({ page }) => {
  await page.setViewportSize({ width: CHAT_WIDTH, height: 1000 });
  const { conversationId, executionId } = await talk(page, SOYMILK);
  await page.route(IMAGE_URL, (route) =>
    route.fulfill({ contentType: "image/svg+xml", body: SOYMILK_IMAGE }),
  );
  await cards(page, conversationId, "product-offers", [
    { ...OFFER, rootExecutionId: executionId },
  ]);
  await shotConversation(
    page,
    conversationId,
    page.getByTestId("product-offer-card"),
    "tour-04-product-offer",
  );
});

test("결제 전 구매 승인 카드", async ({ page }) => {
  await page.setViewportSize({ width: CHAT_WIDTH, height: 1160 });
  const { conversationId, executionId } = await talk(page, SOYMILK_ORDER);
  await page.route(IMAGE_URL, (route) =>
    route.fulfill({ contentType: "image/svg+xml", body: SOYMILK_IMAGE }),
  );
  await cards(page, conversationId, "product-offers", [
    { ...PURCHASE, rootExecutionId: executionId },
  ]);
  await shotConversation(
    page,
    conversationId,
    page.getByTestId("purchase-approval"),
    "tour-05-purchase-approval",
  );
});

test("대화 안의 로그인 카드", async ({ page }) => {
  await page.setViewportSize({ width: CHAT_WIDTH, height: 1000 });
  const { conversationId, executionId } = await talk(page, DELIVERY);
  await cards(page, conversationId, "handoffs", [
    { ...LOGIN_HANDOFF, originExecutionId: executionId },
  ]);
  await page.route(`**/handoffs/${LOGIN_HANDOFF.handoffId}/login`, (route) =>
    route.fulfill({ json: LOGIN_STATE }),
  );
  const card = page.getByTestId("login-card");
  await shotConversation(
    page,
    conversationId,
    card,
    "tour-06-login-card",
    async () => {
      // 대화를 열 때 이미 있던 카드는 접혀 있다.
      await card.getByRole("button", { name: "로그인하기" }).click();
      await card.getByLabel("아이디").fill("alex");
      await card.getByLabel("비밀번호").fill("example-password");
      await card.getByLabel("비밀번호").blur();
    },
  );
});

test("기억", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  for (const [title, content] of [
    ["장보는 날", "장은 금요일 저녁에 본다."],
    ["엄마 식성", "매운 음식을 드시지 못하고 들깨탕을 좋아하신다."],
    ["운동 시간", "월요일 저녁 7시에 요가 수업을 듣는다."],
  ]) {
    const saved = await page.request.post("/api/memories", {
      data: { scope: "USER", title, content, alwaysInject: false },
    });
    expect(saved.ok()).toBeTruthy();
  }
  // 화면이 부르는 웹 라우트가 없어 Control Plane 에서 바로 읽는다.
  const listed = await fetch(
    `${CONTROL_PLANE_BASE_URL}/api/v1/memory-collections`,
    { headers: { Authorization: `Bearer ${await controlPlaneToken()}` } },
  );
  expect(listed.ok).toBeTruthy();
  const collections = (await listed.json()) as {
    key: string;
    displayName: string;
  }[];
  for (const [area, documentKey, title, content] of [
    [
      "집",
      "weekly-routine",
      "주간 일과",
      "월요일 저녁 요가, 금요일 장보기, 토요일은 가족과 나들이.",
    ],
    [
      "건강",
      "health-notes",
      "건강 메모",
      [
        "- 봄에 꽃가루 알레르기가 있다.",
        "- 치과 정기 검진은 여섯 달마다 받는다.",
        "- 커피는 오후 2시 전에만 마신다.",
      ].join("\n"),
    ],
  ]) {
    const saved = await page.request.post("/api/memory-documents", {
      data: {
        collection: collections.find(({ displayName }) => displayName === area)!
          .key,
        documentKey,
        title,
        content,
      },
    });
    expect(saved.ok()).toBeTruthy();
  }
  await page.goto("/memory");
  await expect(
    page.getByRole("heading", { name: "건강 메모", exact: true }),
  ).toBeVisible({ timeout: 20_000 });
  await page.mouse.move(0, 0);
  await shot(page, "tour-07-memory");
});

/** 연결 목록에 보이는 플러그인이다. 실제 서비스의 이름과 로고를 쓰지 않고 색과 단순한 그림으로 그린다. */
function plugin(
  id: string,
  title: string,
  description: string,
  connected: boolean,
  color: string,
  lines: string,
) {
  const icon = [
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40 40">',
    `<rect width="40" height="40" rx="9" fill="${color}"/>`,
    '<g transform="translate(8 8)" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">',
    `<path d="${lines}"/></g></svg>`,
  ].join("");
  return {
    ...CONNECTOR_DEFAULTS,
    id,
    title,
    description,
    icon: `data:image/svg+xml;base64,${Buffer.from(icon).toString("base64")}`,
    myStatus: connected ? "READY" : "DISCONNECTED",
    available: true,
    bindings: connected
      ? [
          {
            agentCode: "life",
            agentName: "생활 비서",
            status: "READY",
            restartRequired: false,
            applyFailed: false,
            removed: false,
            skippedSkills: [],
            installStalled: false,
            preparing: false,
          },
        ]
      : [],
    tools: [],
    fields: [],
    tier: "stable",
  };
}

const PLUGINS = [
  plugin(
    "demo-mail",
    "메일",
    "메일을 찾아 읽고, 승인한 답장만 보내요.",
    true,
    "#c2553d",
    "M3 5h18v14H3zM3 6l9 7 9-7",
  ),
  plugin(
    "demo-calendar",
    "가족 캘린더",
    "일정을 읽고, 승인한 일정을 넣어요.",
    true,
    "#3f7d6b",
    "M4 5h16v16H4zM4 10h16M8 2v4M16 2v4",
  ),
  plugin(
    "demo-notes",
    "메모",
    "메모를 찾아 읽고, 승인한 메모를 남겨요.",
    true,
    "#b8842c",
    "M6 3h12v18H6zM9 8h6M9 12h6M9 16h3",
  ),
  plugin(
    "demo-map",
    "길 찾기",
    "장소를 찾고 걸리는 시간을 비교해요.",
    false,
    "#4a6fa5",
    "M12 21c5-6 7-9 7-12a7 7 0 0 0-14 0c0 3 2 6 7 12zM12 11.5a2.5 2.5 0 1 0 0-5 2.5 2.5 0 0 0 0 5z",
  ),
];

test("외부 서비스 연결", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 1000 });
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: PLUGINS }),
  );
  await page.route("**/api/browser", (route) =>
    route.fulfill({
      json: {
        enabled: true,
        exists: true,
        status: "STOPPED",
        agentControl: { enabled: true, adminAllowed: true },
      },
    }),
  );
  await page.route("**/api/browser/saved-logins", (route) =>
    route.fulfill({
      json: {
        available: true,
        items: [
          {
            site: "cloud-market.example",
            siteName: "구름장터",
            username: "alex",
            savedAt: "2026-11-30T01:00:00Z",
            lastUsedAt: null,
            status: "READY",
            enabled: true,
            history: [],
            method: null,
          },
        ],
        deleted: [],
      },
    }),
  );
  await page.goto("/connections");
  await expect(page.getByTestId("connector-card")).toHaveCount(PLUGINS.length, {
    timeout: 20_000,
  });
  await expect(page.getByTestId("saved-login")).toBeInViewport({ ratio: 0.99 });
  await expect(page.getByText("불러오는 중")).toHaveCount(0);
  await page.mouse.move(0, 0);
  await shot(page, "tour-08-connections");
});

test("휴대폰의 대화", async ({ page }) => {
  await page.setViewportSize(PHONE);
  const { conversationId } = await talk(page, DINNER);
  await shotConversation(
    page,
    conversationId,
    page.getByTestId("assistant-message").last(),
    "tour-09-phone",
  );
});

test("사용량과 비용", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 720 });
  const agents = (await (await page.request.get("/api/agents")).json()) as {
    code: string;
    name: string;
  }[];
  const codeOf = (name: string) =>
    agents.find((agent) => agent.name === name)!.code;
  const now = new Date();
  /** 이번 달 1일의 그 시각이다. 어느 날 찍어도 이번 달 합계에 들어간다. */
  const at = (hour: number) =>
    new Date(now.getFullYear(), now.getMonth(), 1, hour, 0, 0).toISOString();
  const seeds = [
    ...Array.from({ length: 14 }, (_, index) => ({
      agentCode: codeOf("생활 비서"),
      model: "example-balanced",
      startedAt: at(index),
      inputTokens: 8_200 + index * 310,
      outputTokens: 640 + index * 25,
      contextChars: 5_400,
      estimatedCostMicros: 31_000 + index * 1_200,
      actualCostMicros: null,
    })),
    ...Array.from({ length: 6 }, (_, index) => ({
      agentCode: codeOf("여행 계획"),
      model: "example-deep",
      startedAt: at(index + 8),
      inputTokens: 21_500 + index * 900,
      outputTokens: 2_300 + index * 110,
      contextChars: 9_800,
      estimatedCostMicros: 182_000 + index * 9_000,
      actualCostMicros: null,
    })),
    ...Array.from({ length: 9 }, (_, index) => ({
      agentCode: codeOf("자료 조사"),
      model: "example-fast",
      startedAt: at(index + 12),
      inputTokens: 4_100 + index * 150,
      outputTokens: 380 + index * 12,
      contextChars: 3_100,
      estimatedCostMicros: 6_400 + index * 300,
      actualCostMicros: 6_400 + index * 300,
    })),
  ];
  const headers = { Authorization: `Bearer ${await controlPlaneToken()}` };
  const support = `${CONTROL_PLANE_BASE_URL}/api/v1/test-support/usage/executions`;
  expect((await page.request.delete(support, { headers })).ok()).toBeTruthy();
  expect(
    (await page.request.post(support, { headers, data: seeds })).ok(),
  ).toBeTruthy();

  await page.goto("/admin/usage");
  await expect(page.getByTestId("breakdown-table")).toContainText("생활 비서");
  await shot(page, "tour-10-usage");
});
