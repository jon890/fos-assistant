import type { Page } from "../../node_modules/@playwright/test/index.js";
import type { ConnectorTool } from "../../packages/shared/src/lib/connection.ts";
import {
  CONNECTION_DEFAULTS,
  CONNECTOR_DEFAULTS,
} from "./connector-fixture.ts";
import { expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";

/**
 * 연결 하나의 화면이 할 수 있는 일을 지금 상태와 하는 방식대로 보이는지 본다
 * (docs/features/connectors/connection-explain/spec.md REQ3~REQ6). 합성 플러그인만 쓴다.
 */

const ID = "demo-broker";
const TITLE = "검사용 증권";

const tool = (
  name: string,
  title: string,
  risk: ConnectorTool["risk"],
  guarded = false,
): ConnectorTool => ({
  name,
  title,
  risk,
  approval: "NONE",
  grant: false,
  summary: `${title} 요약`,
  guarded,
});

const VIEWS = ["계좌", "현재가", "종목", "체결", "호가", "환율", "휴장일"].map(
  (title, index) => tool(`view_${index}`, `${title} 보기`, "READ"),
);

const CONNECTOR = {
  ...CONNECTOR_DEFAULTS,
  id: ID,
  title: TITLE,
  description: "검사에서만 쓰는 플러그인이에요.",
  myStatus: "READY",
  available: true,
  bindings: [],
  fields: [
    {
      key: "token",
      label: "토큰",
      description: null,
      secret: true,
      required: true,
      pattern: null,
      hasOptions: false,
      autoSelectSingle: false,
    },
  ],
  tools: [...VIEWS, tool("create_order", "주문 넣기", "FINANCIAL", true)],
};

const BOUND = {
  agentCode: "browser",
  agentName: "비서",
  status: "READY",
  restartRequired: false,
  applyFailed: false,
  removed: false,
  skippedSkills: [],
  installStalled: false,
  preparing: false,
};

const READY = {
  ...CONNECTION_DEFAULTS,
  connectorId: ID,
  status: "READY",
  secretPrefixes: {},
  values: {},
  checkedAt: "2026-12-24T00:00:00Z",
  bindings: [BOUND],
  undeclaredTools: 0,
};
const DISCONNECTED = {
  ...READY,
  status: "DISCONNECTED",
  checkedAt: null,
  bindings: [],
};

const TEMPLATE = {
  connectorId: ID,
  connectorTitle: TITLE,
  id: "holdings",
  title: "보유 종목 보기",
  prompt: "보유 종목 보여 줘",
  description: "가진 종목을 모아 보여요",
  category: "finance",
  icon: "inbox",
  steps: [],
};

/** 화면을 연다. 응답을 바꾸려면 돌려준 상태의 값을 바꾼다. */
async function open(
  page: Page,
  first: Record<string, unknown>,
  connector: Record<string, unknown> = CONNECTOR,
) {
  const state = { connection: first };
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [connector] }),
  );
  await page.route("**/api/use-cases", (route) => {
    const usable = state.connection.status === "READY";
    return route.fulfill({
      json: {
        available: usable ? [TEMPLATE] : [],
        connectable: usable ? [] : [TEMPLATE],
      },
    });
  });
  await page.route(`**/api/connections/${ID}`, (route) => {
    if (route.request().method() === "DELETE") state.connection = DISCONNECTED;
    return route.fulfill({ json: state.connection });
  });
  await page.goto(`/connections/${ID}`);
  return page.getByTestId("connection-abilities");
}

test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

test("연결 화면은 할 수 있는 일을 하는 방식으로 묶고 끊으면 머리 글이 바로 바뀐다 @both", async ({
  page,
}, testInfo) => {
  const section = await open(page, READY);
  const heading = section.getByRole("heading", { level: 2 });
  await expect(section.getByTestId("connector-example")).toBeVisible();
  await page.screenshot({
    path: testInfo.outputPath("connection-explain.png"),
    fullPage: true,
    animations: "disabled",
  });

  await test.step("돈이 나가는 플러그인은 승인 묶음에만 주문이 있고 묶음마다 앞 다섯만 보인다", async () => {
    await expect(heading).toHaveText("할 수 있는 일");
    await expect(section.getByTestId("connector-tool-group-title")).toHaveText([
      "볼 수 있는 것",
      "승인한 뒤에만 하는 일",
    ]);
    const [views, orders] = [0, 1].map((index) =>
      section.getByTestId("connector-tool-group").nth(index),
    );
    await expect(orders.getByTestId("connector-tool")).toContainText([
      "주문 넣기",
    ]);
    await expect(views.getByTestId("connector-tool")).toHaveCount(5);
    await views.getByTestId("connector-tools-all").click();
    await expect(views.getByTestId("connector-tool")).toHaveCount(7);
    const summary = section.getByText("주문 넣기 요약", { exact: true });
    await expect(summary).toBeHidden();
    await section.getByText("주문 넣기", { exact: true }).click();
    await expect(summary).toBeVisible();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });

  await test.step("끊은 직후 화면을 새로 열지 않아도 연결하면 할 수 있는 일로 바뀌고 예시의 단추는 연결하기다", async () => {
    await page.getByRole("button", { name: "연결 해제" }).click();
    await expect(heading).toHaveText("연결하면 할 수 있는 일");
    await section.getByTestId("connector-example").click();
    const detail = page.getByTestId("use-case-detail");
    await expect(
      detail.getByRole("button", { name: "연결하기" }),
    ).toBeVisible();
    await expect(detail.getByRole("button", { name: "시작하기" })).toHaveCount(
      0,
    );
  });
});

test("쓸 수 있는 연결의 예시는 시작하기로 대화에 보낸다", async ({ page }) => {
  const section = await open(page, READY);
  await section.getByTestId("connector-example").click();
  await page
    .getByTestId("use-case-detail")
    .getByRole("button", { name: "시작하기" })
    .click();
  await expect(page).not.toHaveURL(/\/connections/);
  await expect(page.getByTestId("user-message")).toContainText(
    "보유 종목 보여 줘",
  );
});

test("쓸 수 없는 연결은 상태에 맞는 머리 글과 까닭을 보이고 시작하기가 없다", async ({
  page,
}) => {
  for (const [name, connection, title, reason] of [
    [
      "반영하는 중",
      {
        ...READY,
        bindings: [{ ...BOUND, status: "PENDING", preparing: true }],
      },
      "곧 할 수 있는 일",
      "몇 분 안에 쓸 수 있어요.",
    ],
    [
      "확인하지 못한 채 멈춤",
      { ...READY, bindings: [{ ...BOUND, status: "PENDING" }] },
      "지금은 할 수 없는 일",
      "쓸 수 있는지 확인하지 못했어요. 「연결 다시 확인」 을 눌러 주세요.",
    ],
    [
      "반영 실패",
      {
        ...READY,
        bindings: [{ ...BOUND, status: "PENDING", applyFailed: true }],
      },
      "지금은 할 수 없는 일",
      "반영하지 못했어요. 관리자에게 알렸어요.",
    ],
    [
      "다시 연결 필요",
      {
        ...READY,
        auth: { method: "oauth", provider: "google", reconnectRequired: true },
      },
      "다시 연결하면 할 수 있는 일",
      null,
    ],
  ] as const)
    await test.step(name, async () => {
      await startNextCondition(page);
      const section = await open(page, connection);
      await expect(section.getByRole("heading", { level: 2 })).toHaveText(
        title,
      );
      const line = section.getByTestId("connection-abilities-reason");
      if (reason === null) await expect(line).toHaveCount(0);
      else await expect(line).toHaveText(reason);
      await section.getByTestId("connector-example").click();
      const detail = page.getByTestId("use-case-detail");
      await expect(detail.getByTestId("use-case-detail-wait")).toBeVisible();
      await expect(
        detail.getByRole("button", { name: "시작하기" }),
      ).toHaveCount(0);
    });

  await test.step("운영 목록에서 빠진 플러그인에는 할 수 있는 일이 없다", async () => {
    await startNextCondition(page);
    const section = await open(page, READY, { ...CONNECTOR, available: false });
    await expect(page.getByText(/지금은 쓸 수 없어요/)).toBeVisible();
    await expect(section).toHaveCount(0);
  });
});

test("값을 넣는 자리마다 지키는 방법을 보이고, 비밀값이 없는 플러그인에는 없다", async ({
  page,
}) => {
  const notice = page.getByTestId("secret-notice");

  await test.step("값 입력", async () => {
    await open(page, DISCONNECTED);
    await expect(notice).toContainText(
      "비밀번호와 키는 암호화해 저장하고 화면에 다시 보여 주지 않아요.",
    );
    await expect(
      notice.getByRole("link", { name: "데이터 보관 안내" }),
    ).toHaveAttribute("href", "/privacy");
  });

  await test.step("값의 사본이 비서의 설정에 남으면 암호화한다고 말하지 않는다", async () => {
    await startNextCondition(page);
    await open(page, { ...DISCONNECTED, secretCopied: true });
    await expect(notice).toContainText("넣은 값은 비서의 설정에도 저장돼요.");
    await expect(notice).not.toContainText("암호화");
  });

  await test.step("넣을 비밀값이 없는 플러그인", async () => {
    await startNextCondition(page);
    const section = await open(page, DISCONNECTED, {
      ...CONNECTOR,
      fields: [],
    });
    await expect(section).toBeVisible();
    await expect(notice).toHaveCount(0);
  });
});
