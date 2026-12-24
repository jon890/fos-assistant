import {
  CONNECTION_DEFAULTS,
  CONNECTOR_DEFAULTS,
} from "./connector-fixture.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";

/**
 * 연결 화면 서비스 카드의 예시다(docs/features/agent/task-catalog/spec.md REQ28, REQ29, DECISION43, DECISION46, DECISION55,
 * DECISION57). 예시는 템플릿 묶음 API 를 함께 읽어 서비스마다 묶는다. 묶음 판정은 Control Plane 테스트가 보므로 응답을 정해 두고 화면만 본다.
 */

function plugin(
  id: string,
  title: string,
  myStatus: string,
  extra: Record<string, unknown> = {},
) {
  return {
    ...CONNECTOR_DEFAULTS,
    id,
    title,
    description: `${title} 설명`,
    myStatus,
    available: true,
    bindings: [{ id: 1 }],
    tools: [],
    fields: [],
    tier: "stable",
    ...extra,
  };
}

const CONNECTORS = [
  plugin("gmail", "Gmail", "READY"),
  plugin("shop", "네이버 쇼핑", "DISCONNECTED", { bindings: [] }),
  plugin("calendar", "일정", "PENDING"),
  plugin("blocked", "막힌 서비스", "DISCONNECTED", {
    available: false,
    bindings: [],
  }),
];

const template = (
  connector: [string, string],
  id: string,
  title: string,
  steps: string[] = [],
) => ({
  connectorId: connector[0],
  connectorTitle: connector[1],
  id,
  title,
  prompt: `${title} 해 줘`,
  description: `${title} 설명`,
  category: "mail",
  icon: "inbox",
  steps,
});

const GMAIL: [string, string] = ["gmail", "Gmail"];
const SHOP: [string, string] = ["shop", "네이버 쇼핑"];
const CALENDAR: [string, string] = ["calendar", "일정"];
const BLOCKED: [string, string] = ["blocked", "막힌 서비스"];

const USE_CASES = {
  available: [
    template(GMAIL, "reply-needed", "답장할 메일 골라내기", [
      "받은 메일을 읽는다",
      "답장이 필요한 것을 고른다",
    ]),
    template(GMAIL, "summary", "오늘 메일 요약"),
    template(GMAIL, "unsubscribe", "광고 메일 정리"),
    template(GMAIL, "draft", "보낼 메일 초안 쓰기"),
    {
      ...template(GMAIL, "plan-day", "오늘 할 일 정리"),
      connectorId: null,
      connectorTitle: null,
    },
  ],
  connectable: [
    template(SHOP, "compare", "상품 비교해서 고르기"),
    template(CALENDAR, "week", "이번 주 일정 보기"),
    template(BLOCKED, "blocked-case", "막힌 서비스 일"),
  ],
};

async function fakeRoutes(page: Page, useCases: "ok" | "fail" = "ok") {
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: CONNECTORS }),
  );
  await page.route("**/api/use-cases", (route) =>
    useCases === "ok"
      ? route.fulfill({ json: USE_CASES })
      : route.fulfill({ status: 500, json: { message: "실패" } }),
  );
  await page.route("**/api/browser/saved-logins", (route) =>
    route.fulfill({ json: { available: true, items: [], deleted: [] } }),
  );
}

function card(page: Page, title: string) {
  return page.getByTestId("connector-card").filter({ hasText: title });
}

// 스펙 인수 조건대로 휴대폰 폭은 360px 로 줄여 본다.
test.beforeEach(async ({ page }, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
});

test("서비스 카드의 예시는 연결 상태에 맞는 단추로 열리고 끊으면 다시 읽는다 @both", async ({
  page,
}, testInfo) => {
  await test.step("서비스 카드마다 연결 상태에 맞는 머리 글과 예시 앞 셋이 펼쳐 보이고, 모두 보기를 누르면 그 카드 안에 넷째가 펴진다", async () => {
    const width = page.viewportSize()!.width;
    await fakeRoutes(page);
    await page.goto("/connections");

    const gmail = card(page, "Gmail");
    await expect(gmail.getByTestId("connector-examples-heading")).toHaveText(
      "이 연결로 할 수 있는 일",
    );
    // 선언 순서대로 앞 셋만 보인다. 플러그인이 필요 없는 템플릿은 어느 카드에도 없다.
    await expect(gmail.getByTestId("connector-example")).toHaveText([
      "답장할 메일 골라내기",
      "오늘 메일 요약",
      "광고 메일 정리",
    ]);
    await expect(page.getByText("오늘 할 일 정리")).toHaveCount(0);

    await expect(
      card(page, "네이버 쇼핑").getByTestId("connector-examples-heading"),
    ).toHaveText("연결하면 할 수 있는 일");
    await expect(
      card(page, "일정").getByTestId("connector-examples-heading"),
    ).toHaveText("이 연결로 할 수 있는 일");
    // 지금 연결할 수 없는 서비스의 카드에는 예시가 없다.
    await expect(
      card(page, "막힌 서비스").getByTestId("connector-examples"),
    ).toHaveCount(0);
    // 예시가 셋 이하인 카드에는 모두 보기가 없다.
    await expect(
      card(page, "네이버 쇼핑").getByTestId("connector-examples-all"),
    ).toHaveCount(0);

    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(width);
    await page.screenshot({
      path: testInfo.outputPath(`connector-examples-${width}.png`),
      fullPage: true,
      animations: "disabled",
    });

    await gmail.getByTestId("connector-examples-all").click();
    await expect(gmail.getByTestId("connector-example")).toHaveCount(4);
    await expect(gmail.getByTestId("connector-example").nth(3)).toHaveText(
      "보낼 메일 초안 쓰기",
    );
    // 다시 접지 않는다. 연결 하나의 화면으로 옮기지도 않는다.
    await expect(gmail.getByTestId("connector-examples-all")).toHaveCount(0);
    await expect(page).toHaveURL(/\/connections$/);
  });

  await test.step("지금 맡길 수 있는 예시의 상세 창은 시작하기를 보이고, 누르면 대화 탭에서 목표 글과 단계를 보낸 말풍선이 보인다", async () => {
    await startNextCondition(page);
    await fakeRoutes(page);
    await page.goto("/connections");

    await card(page, "Gmail")
      .getByTestId("connector-example")
      .filter({ hasText: "답장할 메일 골라내기" })
      .click();
    const detail = page.getByTestId("use-case-detail");
    await expect(detail).toBeVisible();
    await expect(detail.getByTestId("use-case-detail-goal")).toHaveText(
      "답장할 메일 골라내기 해 줘",
    );
    await expect(detail.getByRole("button", { name: "연결하기" })).toHaveCount(
      0,
    );
    await detail.getByRole("button", { name: "시작하기" }).click();

    await expect(page).not.toHaveURL(/\/connections/);
    const bubble = page.getByTestId("user-message");
    await expect(bubble).toHaveCount(1);
    await expect(bubble).toContainText("답장할 메일 골라내기 해 줘");
    await expect(bubble).toContainText("1) 받은 메일을 읽는다");
  });

  await test.step("연결하지 않은 서비스 예시의 상세 창은 연결하기를 보이고, 누르면 대화 탭에서 그 서비스 연결을 부탁한다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await fakeRoutes(page);
    await page.goto("/connections");

    await card(page, "네이버 쇼핑").getByTestId("connector-example").click();
    const detail = page.getByTestId("use-case-detail");
    await expect(detail.getByRole("button", { name: "시작하기" })).toHaveCount(
      0,
    );
    await detail.getByRole("button", { name: "연결하기" }).click();

    await expect(page).not.toHaveURL(/\/connections/);
    await expect(page.getByTestId("user-message")).toHaveText(
      /네이버 쇼핑 연결해 줘/,
    );
  });

  await test.step("연결했지만 아직 맡길 수 없는 서비스 예시의 상세 창은 단추 없이 연결을 마치라는 안내만 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await fakeRoutes(page);
    await page.goto("/connections");

    await card(page, "일정").getByTestId("connector-example").click();
    const detail = page.getByTestId("use-case-detail");
    await expect(detail.getByTestId("use-case-detail-wait")).toHaveText(
      "연결을 마치면 맡길 수 있어요",
    );
    await expect(detail.getByRole("button", { name: "시작하기" })).toHaveCount(
      0,
    );
    await expect(detail.getByRole("button", { name: "연결하기" })).toHaveCount(
      0,
    );
  });

  await test.step("템플릿 묶음을 읽지 못해도 연결 카드는 예시 없이 그대로 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await fakeRoutes(page, "fail");
    await page.goto("/connections");

    await expect(page.getByTestId("connector-card")).toHaveCount(4);
    await expect(page.getByTestId("connector-examples")).toHaveCount(0);
    await expect(
      card(page, "네이버 쇼핑").getByTestId("connector-action"),
    ).toBeVisible();
  });

  await test.step("연결한 서비스를 끊으면 템플릿 묶음을 다시 읽고, 그 카드 예시의 상세 창은 시작하기 대신 연결하기를 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    await fakeRoutes(page);
    let connectors = CONNECTORS;
    await page.route("**/api/connectors", (route) =>
      route.fulfill({ json: connectors }),
    );
    let disconnected = false;
    let reads = 0;
    await page.route("**/api/use-cases", (route) => {
      reads += 1;
      if (!disconnected) return route.fulfill({ json: USE_CASES });
      // 끊은 뒤에는 Gmail 템플릿이 아래 묶음으로 옮겨 온다.
      const gmail = USE_CASES.available.filter(
        (item) => item.connectorId === "gmail",
      );
      return route.fulfill({
        json: {
          available: USE_CASES.available.filter(
            (item) => item.connectorId !== "gmail",
          ),
          connectable: [...gmail, ...USE_CASES.connectable],
        },
      });
    });
    await page.route("**/api/connections/gmail", (route) => {
      if (route.request().method() !== "DELETE") return route.fallback();
      disconnected = true;
      connectors = CONNECTORS.map((item) =>
        item.id === "gmail" ? { ...item, myStatus: "DISCONNECTED" } : item,
      );
      return route.fulfill({
        json: {
          ...CONNECTION_DEFAULTS,
          connectorId: "gmail",
          status: "DISCONNECTED",
          secretPrefixes: {},
          values: {},
          checkedAt: null,
          bindings: [],
          undeclaredTools: 0,
        },
      });
    });
    await page.goto("/connections");
    const gmail = card(page, "Gmail");
    await expect(gmail.getByTestId("connector-example")).toHaveCount(3);
    expect(reads).toBe(1);

    await gmail.getByRole("button", { name: "Gmail 끊기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "끊기" })
      .click();
    await expect(gmail.getByTestId("connector-examples-heading")).toHaveText(
      "연결하면 할 수 있는 일",
    );
    await expect.poll(() => reads).toBe(2);

    await gmail.getByTestId("connector-example").first().click();
    const detail = page.getByTestId("use-case-detail");
    await expect(
      detail.getByRole("button", { name: "연결하기" }),
    ).toBeVisible();
    await expect(detail.getByRole("button", { name: "시작하기" })).toHaveCount(
      0,
    );
  });
});
