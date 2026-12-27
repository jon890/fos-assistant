import { mkdirSync } from "node:fs";
import { join } from "node:path";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { resumeByServer } from "./server-resume.ts";
import { HANDOFF_PRESS_AGAIN } from "../../src/lib/handoff.ts";

const ID = "0190f5b4-0000-7000-8000-0000000000c5";
const TOKEN = "github_pat_FAKE_CARD_0000000000";
const HANDOFF = {
  handoffId: ID,
  connectorId: "career",
  connectorTitle: "커리어",
  need: "CONNECTION",
  tab: null,
  createdAt: "2026-12-03T00:00:00Z",
};
const FIELD = {
  key: "github_token",
  label: "GitHub token",
  description:
    "프로필 저장소 하나의 내용 읽기와 쓰기 권한만 가진 token 입니다.",
  secret: true,
  required: false,
  pattern: null,
  options: false,
  guideUrl: "https://example.com/settings/tokens/new",
  guideText:
    "계정 이름과 같은 저장소 하나만 고르고 Contents 를 Read and write 로 둡니다.",
};
const CARD = {
  connectorId: "career",
  connectorTitle: "커리어",
  status: "READY",
  saved: false,
  available: true,
  oauth: { provider: "github", ready: false, fields: ["github_token"] },
  fields: [FIELD],
  examples: ["커리어 기록 찾기", "이력서 초안 쓰기", "프로필 고치기"],
  actionSummary: "DIRECT",
  secretCopied: false,
};

// 거절된 저장, 처음 읽기의 실패, 칸이 없는 플러그인은 test/node/connection-card.test.ts 가 본다.

/** 스크린샷을 남길 폴더다. 주지 않으면 테스트 출력 폴더에 남긴다. */
function shot(
  testInfo: { outputPath: (name: string) => string },
  name: string,
) {
  const dir = process.env.CONNECTION_CARD_SHOTS;
  if (!dir) return testInfo.outputPath(name);
  mkdirSync(dir, { recursive: true });
  return join(dir, name);
}

/** 연결 넘기기가 열린 대화를 만든다. 카드 API 와 닫기 API 는 가짜 응답이다. */
async function openConversation(page: Page, card: Record<string, unknown>) {
  const created = await page.request.post("/api/chat", {
    data: { text: "GitHub 프로필 읽어 줘", agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId, executionId } = await created.json();
  const state = {
    open: true,
    saved: false,
    closes: [] as unknown[],
    sent: [] as string[],
  };
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route) =>
      route.fulfill({
        json: state.open
          ? [{ ...HANDOFF, originExecutionId: executionId }]
          : [],
      }),
  );
  await page
    .context()
    .route(`**/handoffs/${ID}/connection`, (route) =>
      route.fulfill({ json: { ...card, saved: state.saved } }),
    );
  await page.route(`**/handoffs/${ID}/close`, async (route) => {
    state.closes.push(route.request().postDataJSON());
    state.open = false;
    await resumeByServer(
      page,
      conversationId,
      "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
    );
    return route.fulfill({ json: { result: "RESUMED" } });
  });
  // 대화로 나가는 요청 본문에 넣은 값이 섞이지 않는지 본다
  page.on("request", (request) => {
    if (request.url().includes("/api/chat") && request.method() === "POST")
      state.sent.push(request.postData() ?? "");
  });
  return { conversationId, state };
}

test("연결 카드는 칸을 두 폭에 맞게 보이고 저장하면 연결을 마쳤다고 한 번 알린다 @both", async ({
  page,
}, testInfo) => {
  await test.step("칸 카드는 만드는 방법을 보이고, 저장하면 등록 API 로만 값을 보낸 뒤 연결을 마쳤다는 글을 한 번 보낸다", async () => {
    const { conversationId, state } = await openConversation(page, CARD);
    const registered: unknown[] = [];
    await page.route("**/api/connections/career", (route) => {
      registered.push(route.request().postDataJSON());
      state.saved = true;
      return route.fulfill({
        json: { connectorId: "career", status: "READY" },
      });
    });

    await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
    for (const [name, viewport] of [
      ["mobile", { width: 360, height: 780 }],
      ["desktop", { width: 1280, height: 900 }],
    ] as const) {
      await page.setViewportSize(viewport);
      const card = page
        .getByTestId("assistant-message")
        .last()
        .getByTestId("connection-card");
      await expect(card).toContainText("커리어 연결이 필요해요");
      await expect(card).toHaveAttribute("data-expanded", "true");
      // 연결 칸 카드도 로그인 카드, 요청 카드와 같은 카드 틀을 쓴다(서비스 연결 스펙 REQ11).
      await expect(card).toHaveAttribute("data-card-frame", "");
      // 맡길 수 있는 일과 하는 방식이 단추 위에, 지키는 방법이 그 아래에 있다(connection-explain spec REQ1~REQ3)
      await expect(card.getByTestId("connection-card-explain")).toHaveText(
        "커리어 기록 찾기, 이력서 초안 쓰기, 프로필 고치기 같은 일을 맡길 수 있어요.부탁하면 묻지 않고 바로 하고, 한 일은 작업 기록에 남겨요.",
      );
      const secret = card.getByTestId("secret-notice");
      await expect(secret).toContainText("비밀번호와 키는 암호화해 저장하고");
      await expect(
        secret.getByRole("link", { name: "데이터 보관 안내" }),
      ).toHaveAttribute("href", "/privacy");
      const explainBox = await card
        .getByTestId("connection-card-explain")
        .boundingBox();
      const saveBox = await card
        .getByRole("button", { name: "저장" })
        .boundingBox();
      expect(explainBox!.y + explainBox!.height).toBeLessThanOrEqual(
        saveBox!.y,
      );
      expect(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= window.innerWidth,
        ),
      ).toBe(true);
      await expect(card.getByLabel("GitHub token")).toHaveAttribute(
        "type",
        "password",
      );
      const guide = card.getByRole("link", { name: "만드는 방법" });
      await expect(guide).toHaveAttribute("href", FIELD.guideUrl);
      await expect(guide).toHaveAttribute("rel", "noopener noreferrer");
      await card.scrollIntoViewIfNeeded();
      await page.screenshot({
        path: shot(testInfo, `connection-card-${name}.png`),
      });
    }

    const card = page.getByTestId("connection-card");
    await card.getByLabel("GitHub token").fill(TOKEN);
    await card.getByRole("button", { name: "저장" }).click();

    await expect(page.getByTestId("assistant-message").last()).toContainText(
      "연결을 마쳤어요",
    );
    await expect(page.getByTestId("connection-card")).toHaveCount(0);
    expect(registered).toEqual([{ values: { github_token: TOKEN } }]);
    expect(state.closes).toEqual([{ outcome: "DONE" }]);
    expect(state.sent.filter((body) => body.includes(TOKEN))).toEqual([]);
  });
});

test("단추 연결은 돌아온 화면이 알리면 이어 가고 실패하거나 닫지 못하면 다시 할 단추를 보인다", async ({
  page,
}) => {
  await test.step("단추 연결이 준비되면 칸 없이 단추만 보이고, 새 창의 돌아오는 화면이 알리면 카드가 다시 읽어 한 번 이어 간다", async () => {
    const { conversationId, state } = await openConversation(page, {
      ...CARD,
      oauth: { ...CARD.oauth, ready: true },
    });
    const starts: unknown[] = [];
    await page.route("**/api/connections/career/oauth/start", (route) => {
      starts.push(route.request().postDataJSON());
      const callback = new URL(
        "/connections/oauth/callback?state=s1&code=c1",
        page.url(),
      );
      return route.fulfill({ json: { authorizeUrl: callback.toString() } });
    });
    await page.context().route("**/api/connections/oauth/complete", (route) => {
      state.saved = true;
      return route.fulfill({
        json: {
          outcome: "CONNECTED",
          connectorId: "career",
          authorizeUrl: null,
          reason: null,
        },
      });
    });

    await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
    const card = page.getByTestId("connection-card");
    await expect(
      card.getByRole("button", { name: "GitHub 으로 연결" }),
    ).toBeVisible();
    await expect(card.getByLabel("GitHub token")).toHaveCount(0);
    await expect(card.getByTestId("secret-notice")).toContainText(
      "로그인은 GitHub 화면에서 해서 비밀번호를 받지 않아요.",
    );

    const popup = page.waitForEvent("popup");
    await card.getByRole("button", { name: "GitHub 으로 연결" }).click();
    const opened = await popup;
    // 돌아오는 화면은 연결 화면으로 가지 않고 카드에 알린 뒤 창을 닫는다
    await opened.waitForEvent("close");

    await expect(page.getByTestId("assistant-message").last()).toContainText(
      "연결을 마쳤어요",
    );
    expect(starts).toEqual([{ values: {} }]);
    expect(state.closes).toEqual([{ outcome: "DONE" }]);
  });

  await test.step("단추 연결이 실패하면 그 까닭을 보이고 카드를 남긴다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, state } = await openConversation(page, {
      ...CARD,
      oauth: { ...CARD.oauth, ready: true },
    });
    await page.route("**/api/connections/career/oauth/start", (route) =>
      route.fulfill({
        json: {
          authorizeUrl: new URL(
            "/connections/oauth/callback?error=access_denied&state=s2",
            page.url(),
          ).toString(),
        },
      }),
    );
    await page.context().route("**/api/connections/oauth/complete", (route) =>
      route.fulfill({
        json: {
          outcome: "DENIED",
          connectorId: "career",
          authorizeUrl: null,
          reason: null,
        },
      }),
    );

    await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
    const card = page.getByTestId("connection-card");
    const popup = page.waitForEvent("popup");
    await card.getByRole("button", { name: "GitHub 으로 연결" }).click();
    await (await popup).waitForEvent("close");

    await expect(card).toContainText("연결하지 않았어요.");
    expect(state.closes).toEqual([]);
  });

  await test.step("저장 뒤 카드 닫기가 실패하면 되풀이하지 않고 오류와 다시 닫을 단추를 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const { conversationId, state } = await openConversation(page, CARD);
    await page.route("**/api/connections/career", (route) => {
      state.saved = true;
      return route.fulfill({
        json: { connectorId: "career", status: "READY" },
      });
    });
    let fail = true;
    await page.unroute(`**/handoffs/${ID}/close`);
    await page.route(`**/handoffs/${ID}/close`, async (route) => {
      state.closes.push(route.request().postDataJSON());
      if (fail)
        return route.fulfill({
          status: 409,
          json: { code: "CONVERSATION_BUSY" },
        });
      state.open = false;
      await resumeByServer(
        page,
        conversationId,
        "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요.",
      );
      return route.fulfill({ json: { result: "RESUMED" } });
    });

    await page.clock.install();
    await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
    const card = page.getByTestId("connection-card");
    await card.getByLabel("GitHub token").fill(TOKEN);
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card.getByTestId("connection-card-done")).toBeVisible();
    await page.clock.runFor(1500);

    const again = card.getByRole("button", { name: "다 했어요" });
    await expect(again).toBeVisible();
    await expect(card.locator("[data-slot=notice]")).toBeVisible();
    // 오류를 보이는 동안 저절로 다시 닫지 않는다
    await page.clock.runFor(5000);
    expect(state.closes).toHaveLength(1);

    fail = false;
    await again.click();
    await expect(page.getByTestId("assistant-message").last()).toContainText(
      "연결을 마쳤어요",
    );
    expect(state.closes).toHaveLength(2);
  });
});

for (const [when, afterFold] of [
  ["닫기 응답보다 먼저", false],
  ["카드가 접힌 뒤에", true],
] as const)
  test(`서버가 이어 가지 못해 다시 연 연결 카드는, 실패 알림이 ${when} 와도 새로 고침 없이 다시 보이고 다시 누를 수 있다`, async ({
    page,
  }) => {
    const { conversationId, state } = await openConversation(page, CARD);
    state.saved = true;
    const closes: unknown[] = [];
    let refuse = () => {};
    const refused = new Promise<void>((resolve) => {
      refuse = resolve;
    });
    let answer = () => {};
    const answered = new Promise<void>((resolve) => {
      answer = resolve;
    });
    // 서버는 카드를 닫았다가 이어 가지 못해 다시 열었다. 목록에는 열린 카드로 남는다
    await page.route(
      `**/api/chat/conversations/${conversationId}/handoffs`,
      (route) => route.fulfill({ json: [HANDOFF] }),
    );
    await page.route(`**/handoffs/${ID}/close`, async (route) => {
      closes.push(route.request().postDataJSON());
      if (closes.length === 1) await answered;
      return route.fulfill({ json: { result: "RESUMED" } });
    });
    let reads = 0;
    await page.route(
      `**/api/chat/conversations/${conversationId}/events`,
      async (route) => {
        reads += 1;
        if (reads > 1) return new Promise(() => {});
        await refused;
        await route.fulfill({
          status: 200,
          contentType: "text/event-stream",
          body: `data: ${JSON.stringify({ type: "system", messageId: 90_200_002, text: HANDOFF_PRESS_AGAIN })}\n\n`,
        });
      },
    );
    await page.goto(`/chat/${conversationId}?handoff=${conversationId}`);
    const card = page.getByTestId("connection-card");
    // 저장이 끝난 카드는 스스로 닫기를 한 번 보낸다
    await expect.poll(() => closes.length).toBe(1);
    if (afterFold) {
      answer();
      await expect(card).toHaveCount(0);
      refuse();
    } else {
      refuse();
      await expect(page.getByText(HANDOFF_PRESS_AGAIN).first()).toBeVisible();
      answer();
    }

    await expect(card).toContainText(HANDOFF_PRESS_AGAIN);
    await card.getByRole("button", { name: "다 했어요", exact: true }).click();
    await expect.poll(() => closes.length).toBe(2);
  });
