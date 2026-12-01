import { mkdir } from "node:fs/promises";
import { join } from "node:path";
import { SignJWT } from "../../node_modules/jose/dist/webapi/index.js";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import type { DemoScript } from "../../../test/e2e/fake-hermes.ts";
import {
  expect,
  hermesBaseUrl,
  PERSONA_AGENT_CODE,
  PERSONA_EMPTY_AGENT_CODE,
  PERSONA_GROUP_AGENT_CODE,
  SWITCH_AGENT_CODE,
  setSession,
  test,
} from "../browser/fixtures.ts";
import {
  CONTROL_PLANE_BASE_URL,
  JWT_SECRET,
  TEST_EMAIL,
} from "../browser/settings.ts";
import { reloadMemoryListBySaving } from "../browser/memory-page.ts";
import {
  openTodo,
  saveGroupModelTiers,
  usePrimary,
} from "../browser/helpers.ts";

/**
 * README 의 「한눈에 보기」 에 넣는 화면을 찍는다.
 *
 * <p>화면에 보이는 값은 모두 이 파일이 넣은 지어낸 데이터다. 사람 이름은 `Alex` 이고 대화는 주간 일정과 장보기
 * 같은 흔한 예시다. 답과 작업 과정은 가짜 Hermes 에 대본으로 넣어 실제 흐름으로 만들고, 실제 흐름으로 만들 수 없는
 * 승인 카드와 기억 제안만 브라우저 검사와 같이 응답을 정해 준다.
 */

const IMAGE_DIR = join(import.meta.dirname, "../../../docs/images");
const USER = { email: TEST_EMAIL, name: "Alex" };

/** 휴대폰 사진의 화면 크기다. 브라우저 검사의 mobile 프로젝트와 같다. */
const PHONE = { width: 390, height: 844 };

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
  PERSONA_GROUP_AGENT_CODE,
  PERSONA_EMPTY_AGENT_CODE,
];

const PLAN_QUESTION = "이번 주 일정 정리해 줘";
const PLAN_ANSWER = [
  "이번 주 일정을 정리했어요.",
  "",
  "| 요일 | 일정 | 준비할 것 |",
  "| --- | --- | --- |",
  "| 월 | 저녁 7시 요가 수업 | 매트 |",
  "| 수 | 치과 정기 검진 | 예약 문자 확인 |",
  "| 금 | 장보기 | 장보기 목록 |",
  "| 토 | 근교 나들이 | 도시락, 돗자리 |",
  "",
  "토요일은 낮 기온이 22도 안팎이고 비 소식이 없어요.",
  "나들이 장소는 **호수 공원**과 **수목원** 두 곳을 찾아 두었어요. 어느 쪽이 좋을지 알려 주시면 가는 길도 정리할게요.",
].join("\n");

const PLAN_EVENTS: Record<string, unknown>[] = [
  { event: "tool.started", tool: "memory_read", preview: "주간 일정" },
  { event: "tool.completed", tool: "memory_read", duration: 0.2, error: false },
  { event: "tool.started", tool: "web_search", preview: "이번 주 토요일 날씨" },
  { event: "tool.completed", tool: "web_search", duration: 1.4, error: false },
  {
    event: "subagent.start",
    goal: "토요일 근교 나들이 장소 후보를 찾는다",
    model: "example-fast",
    child_session_id: "child-places",
  },
  {
    event: "subagent.complete",
    goal: "토요일 근교 나들이 장소 후보를 찾는다",
    model: "example-fast",
    child_session_id: "child-places",
    status: "completed",
    duration_seconds: 6.2,
    input_tokens: 12300,
    output_tokens: 410,
  },
  {
    event: "subagent.start",
    goal: "두 장소까지 가는 길과 걸리는 시간을 비교한다",
    model: "example-fast",
    child_session_id: "child-route",
  },
  { event: "tool.started", tool: "web_extract", preview: "수목원 안내" },
];

/** 도는 중인 화면을 찍으려고 멈추는 대본과, 같은 답을 끝까지 흘리는 대본이다. */
const RUNNING_QUESTION = PLAN_QUESTION;
const FINISHED_QUESTION = "이번 주 일정을 표로 정리해 줘";

const SHOPPING_QUESTION = "금요일 장보기 목록을 메모에 저장해 줘";
const SHOPPING_ANSWER =
  "장보기 목록을 메모로 저장하려고 해요. 아래 내용을 확인하고 승인해 주세요.";

const PHONE_QUESTION = "토요일 나들이는 어디가 좋을까?";
const PHONE_ANSWER = [
  "토요일은 맑고 낮 기온이 22도 안팎이라 걷기 좋아요.",
  "",
  "- **호수 공원**: 한 바퀴 40분, 돗자리를 펼 잔디밭이 넓어요.",
  "- **수목원**: 입장 예약이 필요하고, 봄꽃 길이 지금 한창이에요.",
  "",
  "도시락을 챙긴다면 호수 공원이 더 편해요.",
].join("\n");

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
          visibility: "PRIVATE",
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

test("데모 데이터를 넣는다", async ({ page }) => {
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  lifeAgent = await createAgent(page, "생활 비서");
  await createAgent(page, "여행 계획");
  await createAgent(page, "자료 조사");
  // 대화는 기본 비서로만 열린다. 생활 비서를 기본 비서로 둔 뒤에 검사용 에이전트를 끈다.
  await usePrimary(TEST_EMAIL, lifeAgent);
  await disableSeededAgents();
  await saveGroupModelTiers(page, ALL_TIERS, "MEDIUM");

  const delta = {
    event: "message.delta",
    delta: "이번 주 일정을 정리했어요.\n\n",
  };
  await script({
    input: RUNNING_QUESTION,
    output: PLAN_ANSWER,
    events: [delta, ...PLAN_EVENTS],
    pause: true,
  });
  await script({
    input: FINISHED_QUESTION,
    output: PLAN_ANSWER,
    events: [
      ...PLAN_EVENTS,
      {
        event: "tool.completed",
        tool: "web_extract",
        duration: 0.9,
        error: false,
      },
      {
        event: "subagent.complete",
        goal: "두 장소까지 가는 길과 걸리는 시간을 비교한다",
        model: "example-fast",
        child_session_id: "child-route",
        status: "completed",
        duration_seconds: 4.8,
        input_tokens: 8400,
        output_tokens: 350,
      },
      delta,
    ],
  });
  await script({ input: PHONE_QUESTION, output: PHONE_ANSWER, events: [] });
  await script({
    input: SHOPPING_QUESTION,
    output: SHOPPING_ANSWER,
    events: [],
  });
});

/** 기본 대화를 열고 글을 보낸다. 단계는 그룹 기본 단계(Medium)다. */
async function send(page: Page, text: string): Promise<void> {
  await page.goto("/");
  const composer = page.getByRole("textbox", { name: "메시지" });
  await expect(composer).toBeEnabled({ timeout: 30_000 });
  await composer.fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
}

test("기본 비서와의 대화", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeEnabled({
    timeout: 30_000,
  });
  // 추천 질문은 가짜 Hermes 가 답한다. 다 그려진 뒤에 단계 목록을 연다.
  await expect(
    page.getByRole("button", { name: PLAN_QUESTION, exact: true }),
  ).toBeVisible({ timeout: 20_000 });
  const picker = page.getByTestId("model-tier-picker");
  await expect(picker).toBeEnabled();
  await picker.click();
  const list = page.getByTestId("model-tier-list");
  await expect(list.getByRole("radio", { name: "Pro", exact: true })).toBeVisible();
  await page.mouse.move(0, 0);
  await shot(page, "tour-01-conversation");
  await page.keyboard.press("Escape");
});

test("답을 만드는 중", async ({ page, hermes }) => {
  await send(page, RUNNING_QUESTION);
  const block = page.getByTestId("activity-block").last();
  await expect(block).toBeVisible({ timeout: 30_000 });
  await block.getByTestId("activity-toggle").click();
  await expect(block.getByText("웹 페이지를 읽고 있어요").last()).toBeVisible();
  await shot(page, "tour-02-working");
  await hermes.releaseLongActivity();
  await expect(
    page.locator('[data-testid="activity-block"][data-mode="saved"]').last(),
  ).toBeVisible({ timeout: 30_000 });
});

test("실행 트리 패널", async ({ page }) => {
  await send(page, FINISHED_QUESTION);
  const block = page
    .locator('[data-testid="activity-block"][data-mode="saved"]')
    .last();
  await expect(block).toBeVisible({ timeout: 30_000 });
  await block.getByTestId("activity-toggle").click();
  await block.getByTestId("activity-open-panel").click();
  await expect(page.getByTestId("execution-tree")).toBeVisible();
  await expect(page.getByTestId("execution-tree")).toContainText("도우미");
  await shot(page, "tour-03-run-tree");
});

test("플러그인 쓰기 승인 카드", async ({ page }) => {
  const created = await page.request.post("/api/chat", {
    data: { text: SHOPPING_QUESTION, agentCode: lifeAgent },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  // 승인 줄은 실제 플러그인 호출이 만든다. 가짜 Hermes 로는 그 호출을 만들 수 없어 브라우저 검사와 같이 응답을 정해 준다.
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route) =>
      route.fulfill({
        json: [
          {
            actionId: "0f0e0d0c-0b0a-4908-8706-050403020100",
            connectorId: "demo-notes",
            toolName: "write_note",
            title: "메모 쓰기",
            risk: "WRITE",
            status: "PENDING",
            argsJson: JSON.stringify({
              title: "금요일 장보기",
              body: "우유, 달걀, 사과, 두부, 현미",
            }),
            resultText: null,
            errorCode: null,
            createdAt: new Date().toISOString(),
            expiresAt: new Date(Date.now() + 86_400_000).toISOString(),
            grantAllowed: true,
          },
        ],
      }),
  );
  await page.goto(`/chat/${conversationId}`);
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  // 승인 카드는 옆 패널의 「할 일」 탭에 있다.
  await openTodo(page);
  await expect(page.getByTestId("approval-card")).toBeVisible();
  await shot(page, "tour-04-approval");
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("Memory", async ({ page }) => {
  for (const memory of [
    {
      scope: "GROUP",
      title: "장보는 날",
      content: "장은 금요일 저녁에 본다.",
      alwaysInject: true,
    },
    {
      scope: "USER",
      title: "음식 취향",
      content: "매운 음식을 잘 먹지 못한다.",
      alwaysInject: false,
    },
  ]) {
    const saved = await page.request.post("/api/memories", { data: memory });
    expect(saved.ok()).toBeTruthy();
  }
  // 제안은 에이전트가 MCP 도구로 만든다. 가짜 Hermes 로는 그 호출을 만들 수 없어 목록 응답에 제안 둘을 더한다.
  await page.route("**/api/memories", async (route) => {
    if (route.request().method() !== "GET") return route.continue();
    const response = await route.fetch();
    const saved = (await response.json()) as unknown[];
    await route.fulfill({
      response,
      json: [
        ...saved,
        {
          id: 9001,
          scope: "USER",
          ownerUserId: 1,
          title: "운동 시간",
          content: "월요일 저녁 7시에 요가 수업을 듣는다.",
          alwaysInject: false,
          status: "PROPOSED",
          proposedByExecutionId: 1,
          sourceAgentName: "생활 비서",
          sourceAgentDeleted: false,
          omittedFromContext: false,
          createdAt: new Date().toISOString(),
          updatedAt: new Date().toISOString(),
        },
        {
          id: 9002,
          scope: "USER",
          ownerUserId: 1,
          title: "나들이 취향",
          content: "걷기 좋은 공원과 수목원을 좋아한다.",
          alwaysInject: false,
          status: "PROPOSED",
          proposedByExecutionId: 1,
          sourceAgentName: "생활 비서",
          sourceAgentDeleted: false,
          omittedFromContext: false,
          createdAt: new Date().toISOString(),
          updatedAt: new Date().toISOString(),
        },
      ],
    });
  });
  await page.setViewportSize({ width: 1280, height: 1000 });
  await page.goto("/memory");
  // 첫 목록은 서버가 그려 route 로 바꿀 수 없다. 기억 하나를 다시 저장해 화면이 목록을 다시 읽게 하고 그 줄을 접는다.
  await reloadMemoryListBySaving(page, "음식 취향");
  const toggle = page.getByRole("button", { name: "음식 취향", exact: true });
  if ((await toggle.getAttribute("aria-expanded")) === "true")
    await toggle.click();
  await expect(toggle).toHaveAttribute("aria-expanded", "false");
  // 제안 둘과 받아들인 기억 둘이 한 화면에 들어온다.
  await expect(
    page.getByRole("heading", { name: "나들이 취향", exact: true }),
  ).toBeVisible({ timeout: 20_000 });
  await expect(
    page.getByRole("heading", { name: "음식 취향", exact: true }),
  ).toBeVisible();
  await page.mouse.move(0, 0);
  await shot(page, "tour-05-memory");
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("문서와 영역", async ({ page }) => {
  const collections = (await (
    await page.request.get("/api/memory-collections")
  ).json()) as { key: string; displayName: string }[];
  const keyOf = (displayName: string) =>
    collections.find((collection) => collection.displayName === displayName)!
      .key;
  const documents = [
    {
      collection: keyOf("집"),
      documentKey: "weekly-routine",
      title: "주간 일과",
      content: "월요일 저녁 요가, 금요일 장보기, 토요일 나들이.",
    },
    {
      collection: keyOf("건강"),
      documentKey: "health-notes",
      title: "건강 메모",
      content: "봄철 꽃가루 알레르기가 있다.",
    },
  ];
  for (const document of documents) {
    const saved = await page.request.post("/api/memory-documents", {
      data: document,
    });
    expect(saved.ok()).toBeTruthy();
  }
  await page.goto("/memory");
  await page.getByRole("tab", { name: "문서" }).click();
  await expect(
    page.getByRole("heading", { name: "건강 메모", exact: true }),
  ).toBeVisible({ timeout: 20_000 });
  await page.mouse.move(0, 0);
  await shot(page, "tour-08-documents");
});

test("에이전트 상세", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 1000 });
  await page.goto(`/agents/${lifeAgent}`);
  await page
    .getByRole("textbox", { name: "생활 비서 성격" })
    .fill(
      [
        "너는 우리 집 생활 비서다.",
        "",
        "- 일정과 장보기, 나들이 계획을 돕는다.",
        "- 답은 짧게 쓰고, 표로 정리할 수 있으면 표로 쓴다.",
        "- 모르는 것은 지어내지 않고 찾아본 뒤 답한다.",
        "- 외부 서비스에 무언가를 쓰기 전에는 내용을 먼저 보여 준다.",
      ].join("\n"),
    );
  // 「먼저 살펴보기」 절에도 「저장」 단추가 있다. 성격 편집창 바로 아래의 첫 단추를 누른다.
  await page.getByRole("button", { name: "저장", exact: true }).first().click();
  await page
    .getByRole("alertdialog", { name: "생활 비서의 성격을 저장할까요?" })
    .getByRole("button", { name: "저장" })
    .click();
  await expect(page.getByRole("alertdialog")).toHaveCount(0);
  await page.mouse.move(0, 0);
  await page.waitForTimeout(500);
  await shot(page, "tour-06-agent");
});

test("사용량과 비용", async ({ page }) => {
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
  await shot(page, "tour-07-usage");
});

test("휴대폰의 대화와 아래 탭 바", async ({ page }) => {
  await page.setViewportSize(PHONE);
  await send(page, PHONE_QUESTION);
  await expect(page.getByTestId("assistant-message").last()).toContainText(
    "호수 공원이 더 편해요",
    { timeout: 30_000 },
  );
  await expect(
    page.getByRole("navigation", { name: "주요 화면" }),
  ).toBeVisible();
  await page.mouse.move(0, 0);
  await shot(page, "tour-09-phone");
});

/** 가짜 Hermes 의 플러그인은 검사용 이름과 설명을 단다. 사진에는 데모 문구로 바꿔 보인다. */
const DEMO_CONNECTORS: Record<string, { title: string; description: string }> =
  {
    "demo-notes": {
      title: "메모",
      description: "메모를 찾아 읽고, 승인한 메모만 새로 남겨요.",
    },
    "demo-agenda": {
      title: "가족 일정",
      description: "가족이 함께 쓰는 일정을 읽어요.",
    },
  };

test("외부 서비스 연결", async ({ page }) => {
  await page.route("**/api/connectors", async (route) => {
    if (route.request().method() !== "GET") return route.fallback();
    const response = await route.fetch();
    const connectors = (await response.json()) as { id: string }[];
    await route.fulfill({
      response,
      json: connectors.map((connector) => ({
        ...connector,
        ...DEMO_CONNECTORS[connector.id],
      })),
    });
  });
  await page.goto("/connections");
  await expect(
    page.getByRole("heading", { name: "외부 서비스 연결" }),
  ).toBeVisible({ timeout: 20_000 });
  await expect(page.getByText("불러오는 중")).toHaveCount(0);
  await page.mouse.move(0, 0);
  // 접힌 「자세히」 안의 글은 사진에 나오지 않는다. 보이는 글만 본다.
  await expect(page.getByText("검사").filter({ visible: true })).toHaveCount(
    0,
  );
  await shot(page, "tour-10-connections");
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("사용 사례", async ({ page }) => {
  await page.goto("/use-cases");
  await expect(
    page
      .getByTestId("use-case-available")
      .or(page.getByTestId("use-case-connectable"))
      .first(),
  ).toBeVisible({ timeout: 20_000 });
  await page.mouse.move(0, 0);
  await shot(page, "tour-11-use-cases");
});
