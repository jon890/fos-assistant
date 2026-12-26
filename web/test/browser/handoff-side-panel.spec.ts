import { expect, test } from "./fixtures.ts";
import { openStart, advanceClockUntil } from "./helpers.ts";
import { FRAME, fakeScreen, type Input } from "./fake-screen.ts";
import {
  HANDOFF as LOGIN_HANDOFF,
  ID,
  STATE,
  TAB,
} from "./login-card-fixture.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";

const HANDOFF = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000cc",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "DEVICE_CHECK",
  tab: "ABCDEF0123456789",
  createdAt: "2026-11-10T00:00:00Z",
};

/** 대화의 넘기기 읽기를 대역한다. 도는 답의 실행 번호를 붙여 카드가 그 답 줄 안에 그려지게 한다. */
async function routeLiveHandoff(page: Page) {
  await page.route(
    "**/api/chat/conversations/*/handoffs",
    async (route: Route) => {
      const conversation = new URL(route.request().url()).pathname.replace(
        /\/handoffs$/,
        "",
      );
      const running = (await (
        await page.request.get(`${conversation}/running`)
      ).json()) as { executionId?: number };
      return route.fulfill({
        json: [{ ...HANDOFF, originExecutionId: running.executionId }],
      });
    },
  );
}

/** 새 대화를 만들고 답 하나를 저장한 뒤 넘기기 하나를 대역한다. 새로 고친 대화의 카드다. */
async function openSavedConversation(page: Page) {
  const created = await page.request.post("/api/chat", {
    data: { text: `옆 화면 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const { conversationId } = (await created.json()) as {
    conversationId: string;
  };
  await page.route(
    `**/api/chat/conversations/${conversationId}/handoffs`,
    (route: Route) => route.fulfill({ json: [HANDOFF] }),
  );
  await page.goto(`/chat/${conversationId}`);
  return conversationId;
}

/**
 * 덮은 화면을 접은 뒤 뒤로 가기용 이력 칸이 빠지기를 기다린다. 칸은 한 박자 뒤 `history.back()` 으로 빠지므로, 기다리지 않고 주소를 옮기면
 * 그 뒤로 가기가 새 이동을 취소해 `ERR_ABORTED` 로 끝난다(`use-back-to-close.ts`). 방금 접은 자리에서만 부른다. 화면이나 패널이 열려 있으면 칸이 남는 것이 맞다.
 */
async function backLayerReleased(page: Page) {
  await expect
    .poll(() =>
      page.evaluate(() => "__backToClose" in (window.history.state ?? {})),
    )
    .toBe(false);
}

async function openScreen(page: Page) {
  await page
    .getByTestId("handoff-card")
    .getByRole("button", { name: "화면 열기" })
    .click();
  const screen = page.getByTestId("handoff-screen");
  await expect(screen).toBeVisible();
  return screen;
}

/** 휴대폰은 창 전체, 데스크톱은 창 오른쪽에 붙어 폭의 절반을 넘는지 본다. */
async function expectPlaced(page: Page, screen: Locator, project: string) {
  const viewport = page.viewportSize()!;
  await expect(async () => {
    const box = (await screen.boundingBox())!;
    expect(box.y).toBe(0);
    expect(box.height).toBe(viewport.height);
    expect(box.x + box.width).toBe(viewport.width);
    if (project === "mobile") expect(box.x).toBe(0);
    else {
      expect(box.width).toBeGreaterThan(viewport.width / 2);
      expect(box.width).toBeLessThan(viewport.width);
    }
  }).toPass();
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("원격 화면은 데스크톱은 오른쪽, 휴대폰은 전체에 열리고 초점과 대화를 가두지 않는다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  await test.step("새로 고친 대화의 카드에서 연 화면도 같은 자리에 열린다", async () => {
    await fakeScreen(page);
    await openSavedConversation(page);
    const screen = await openScreen(page);
    await expectPlaced(page, screen, testInfo.project.name);
  });

  await test.step("화면을 열면 초점이 「다 했어요」 에 가지 않아 이어 친 띄어쓰기가 넘기기를 닫지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScreen(page);
    const closes: string[] = [];
    await page.route("**/handoffs/*/close", (route: Route) => {
      closes.push(route.request().url());
      return route.fulfill({ json: { result: "CONTINUE" } });
    });
    await openSavedConversation(page);
    const screen = await openScreen(page);
    await expect(
      screen.getByRole("button", { name: "다 했어요" }),
    ).not.toBeFocused();
    await page.keyboard.press("Space");
    await expect(page.getByTestId("handoff-card")).toBeVisible();
    expect(closes).toEqual([]);
  });

  await test.step("덮은 화면 위에 늦게 도착한 로그인 화면이 열렸다 닫혀도 대화가 막힌 채 남지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScreen(page);
    const created = await page.request.post("/api/chat", {
      data: { text: `겹친 화면 ${Date.now()}`, agentCode: "browser" },
    });
    const { conversationId, executionId } = (await created.json()) as {
      conversationId: string;
      executionId: number;
    };
    await page.route(
      `**/api/chat/conversations/${conversationId}/handoffs`,
      (route: Route) =>
        route.fulfill({
          json: [
            { ...LOGIN_HANDOFF, originExecutionId: executionId },
            { ...HANDOFF, originExecutionId: executionId },
          ],
        }),
    );
    await page.route(`**/handoffs/${ID}/login`, (route: Route) =>
      route.fulfill({ json: { ...STATE, step: "UNKNOWN", fields: [] } }),
    );
    const asked = Promise.withResolvers<void>();
    const answer = Promise.withResolvers<void>();
    await page.route(`**/handoffs/${ID}/login/screen`, async (route: Route) => {
      asked.resolve();
      await answer.promise;
      await route.fulfill({
        json: {
          site: "",
          siteName: "",
          step: "UNKNOWN",
          fields: [],
          notice: null,
          tab: TAB,
        },
      });
    });
    await page.goto(`/chat/${conversationId}`);
    const card = page.getByTestId("login-card");
    await card.getByRole("button", { name: "로그인하기" }).click();
    await card.getByRole("button", { name: "화면 열기" }).click();
    await asked.promise;
    await openScreen(page);
    answer.resolve();
    const late = page.getByTestId("login-card-screen");
    await expect(late).toBeVisible();
    await expect(page.getByTestId("handoff-screen")).toHaveCount(0);
    await late.getByRole("button", { name: "그만할래요" }).click();
    await expect(late).toHaveCount(0);
    await expect(page.locator("[inert] textarea")).toHaveCount(0);
    const input = page.getByRole("textbox", { name: "메시지" });
    await input.fill("다시 쓸 수 있다");
    await expect(input).toHaveValue("다시 쓸 수 있다");
  });

  await test.step("방금 도착한 답의 카드에서 연 화면은 답 줄에 갇히지 않고 데스크톱은 오른쪽 절반 넘게, 휴대폰은 전체를 덮는다", async () => {
    await backLayerReleased(page);
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 움직임 줄이기에서는 답 줄의 움직임이 transform 을 남기지 않아 갇히지 않는다.
    await page.emulateMedia({ reducedMotion: "no-preference" });
    await fakeScreen(page);
    await routeLiveHandoff(page);
    await hermes.holdNextRun();
    await openStart(page);
    await page.getByRole("textbox", { name: "메시지" }).fill("방금 도착한 답");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    // 넘기기 읽기는 대화에 들어갈 때 일어난다. 실행 번호가 생긴 뒤 다시 들어가면 카드가 도는 답 줄 안에 그려진다.
    await page.reload();
    await expect(
      page.getByTestId("pending-assistant").getByTestId("handoff-card"),
    ).toBeVisible();

    const screen = await openScreen(page);
    await expectPlaced(page, screen, testInfo.project.name);
    await hermes.releaseHeldRun();
  });
});

function isDown(input: Input) {
  return input.type === "mouse" && input.action === "down";
}

/** 새로 고친 화면은 도는 답을 3초마다 다시 묻는다. 그 주기를 넘겨 답 줄이 끝난 답으로 바뀔 때까지 기다린다. */
async function answerSettled(page: Page) {
  const pending = page.getByTestId("pending-assistant");
  await advanceClockUntil(
    page,
    3_000,
    async () => (await pending.count()) === 0,
    "답이 끝났는데 도는 답 줄이 남아 있다",
  );
  await expect(pending).toHaveCount(0);
}

test("답이 끝나 원격 화면 카드가 자리를 옮겨도 펼친 상태와 초점이 그대로다", async ({
  page,
  hermes,
}) => {
  await page.clock.install();
  await test.step("「전체 화면」 으로 펼친 뒤 답이 끝나 카드가 자리를 옮겨도 펼친 채다", async () => {
    const fake = await fakeScreen(page);
    await routeLiveHandoff(page);
    await hermes.holdNextRun();
    await openStart(page);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("자리를 옮기는 카드");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    await page.reload();
    const screen = await openScreen(page);
    const toggle = screen.getByRole("button", { name: "전체 화면" });
    await toggle.click();
    await hermes.releaseHeldRun();
    // 답이 끝나면 카드는 도는 답 줄을 떠난다
    await answerSettled(page);
    await expect(toggle).toHaveAttribute("aria-pressed", "true");
    expect((await screen.boundingBox())!.x).toBe(0);
    // 자리를 옮기며 다시 연 연결은 사람이 연 것으로 세지 않게 표시한다
    await expect
      .poll(async () => (await fake.opens()).length)
      .toBeGreaterThan(1);
    const [first, ...moved] = (await fake.opens()).map((url) =>
      new URL(url).searchParams.get("reconnect"),
    );
    expect(first).toBeNull();
    expect(new Set(moved)).toEqual(new Set(["true"]));
  });

  await test.step("화면 옆에서 글을 쓰는 중에 카드가 자리를 옮겨도 초점은 입력창에 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScreen(page);
    await routeLiveHandoff(page);
    await hermes.holdNextRun();
    await openStart(page);
    const input = page.getByRole("textbox", { name: "메시지" });
    await input.fill("글을 쓰는 중");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    await page.reload();
    await openScreen(page);
    await input.fill("다음 말");
    await hermes.releaseHeldRun();
    await answerSettled(page);
    await expect(page.getByTestId("handoff-screen")).toBeVisible();
    await expect(input).toBeFocused();
    await expect(input).toHaveValue("다음 말");
  });

  await test.step("화면 옆에서 다른 단추에 가 있는 동안 카드가 자리를 옮겨도 초점을 가져오지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScreen(page);
    await routeLiveHandoff(page);
    await hermes.holdNextRun();
    await openStart(page);
    await page
      .getByRole("textbox", { name: "메시지" })
      .fill("단추에 가 있는 중");
    await page.getByRole("button", { name: "보내기" }).click();
    await hermes.waitForHeldRun();
    await page.reload();
    await openScreen(page);
    const link = page.getByRole("link").first();
    await link.focus();
    await hermes.releaseHeldRun();
    await answerSettled(page);
    await expect(page.getByTestId("handoff-screen")).toBeVisible();
    await expect(link).toBeFocused();
  });
});

test("데스크톱의 원격 화면은 입력창과 함께 쓰고 전체 화면에서도 같은 연결과 좌표를 쓴다", async ({
  page,
}) => {
  await test.step("데스크톱은 화면 옆에서 입력창을 쓰고, 「전체 화면」 을 오가도 원격 화면을 새로 열지 않으며 Esc 는 화면만 접는다", async () => {
    const fake = await fakeScreen(page);
    const views: string[] = [];
    await page.route("**/handoffs/*/view", (route: Route) => {
      views.push((route.request().postDataJSON() as { state: string }).state);
      return route.fulfill({ status: 204 });
    });
    await page.route("**/api/chat/conversations/*/handoffs", (route: Route) =>
      route.fulfill({ json: [{ ...HANDOFF, need: "PAYMENT_AUTH" }] }),
    );
    const created = await page.request.post("/api/chat", {
      data: { text: `결제 화면 ${Date.now()}`, agentCode: "browser" },
    });
    const { conversationId } = (await created.json()) as {
      conversationId: string;
    };
    await page.goto(`/chat/${conversationId}`);
    const screen = await openScreen(page);
    await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
    const image = screen.getByRole("img", { name: "내 브라우저 화면" });
    await expect(image).toBeVisible();
    await expectPlaced(page, screen, "desktop");

    // 화면 왼쪽의 입력창을 계속 쓴다
    const composer = page.getByRole("textbox", { name: "메시지" });
    await composer.fill("옆에서 쓰는 글");
    const panel = (await screen.boundingBox())!;
    // 전역 전환 규칙 때문에 비켜서는 여백은 잠깐 뒤에 자리를 잡는다
    await expect(async () => {
      const input = (await composer.boundingBox())!;
      expect(input.x + input.width).toBeLessThanOrEqual(panel.x);
    }).toPass();

    const toggle = screen.getByRole("button", { name: "전체 화면" });
    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-pressed", "true");
    await expect(async () => {
      expect((await screen.boundingBox())!.x).toBe(0);
    }).toPass();
    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-pressed", "false");
    await expectPlaced(page, screen, "desktop");
    await expect(composer).toHaveValue("옆에서 쓰는 글");
    expect(await fake.opens()).toHaveLength(1);
    expect(views).toEqual(["OPENED"]);

    await composer.focus();
    await page.keyboard.press("Escape");
    await expect(screen).toHaveCount(0);
    await expect.poll(() => views).toEqual(["OPENED", "FOLDED"]);
  });

  await test.step("결제 키패드를 누른 자리는 오른쪽 화면과 전체 화면에서 같은 원격 좌표로 간다", async () => {
    await backLayerReleased(page);
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const fake = await fakeScreen(page);
    await openSavedConversation(page);
    const screen = await openScreen(page);
    await fake.push([["frame", { data: FRAME, width: 400, height: 600 }]]);
    const image = screen.getByRole("img", { name: "내 브라우저 화면" });
    await expect(image).toBeVisible();

    /** 그림 안 여백을 뺀 4:6 상자의 (25%, 75%) 자리를 누르고 보낸 좌표를 본다. */
    async function press() {
      const box = (await image.boundingBox())!;
      const scale = Math.min(box.width / 4, box.height / 6);
      const width = 4 * scale;
      const height = 6 * scale;
      const sent = fake.inputs.length;
      await page.mouse.click(
        box.x + (box.width - width) / 2 + width * 0.25,
        box.y + (box.height - height) / 2 + height * 0.75,
      );
      await expect
        .poll(() => fake.inputs.slice(sent).filter(isDown).length)
        .toBe(1);
      const down = fake.inputs.slice(sent).find(isDown) as Input & {
        x: number;
        y: number;
      };
      expect(down.x).toBeCloseTo(0.25, 1);
      expect(down.y).toBeCloseTo(0.75, 1);
    }

    await press();
    await screen.getByRole("button", { name: "전체 화면" }).click();
    await press();
  });

  await test.step("오른쪽 화면과 작업 과정 패널은 한 번에 하나만 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScreen(page);
    await openSavedConversation(page);
    const block = page
      .locator('[data-testid="activity-block"][data-mode="saved"]')
      .last();
    await block.getByTestId("activity-toggle").click();
    await block.getByTestId("activity-open-panel").click();
    const activity = page.getByTestId("activity-panel");
    await expect(activity).toBeVisible();

    const screen = await openScreen(page);
    await expect(activity).toHaveCount(0);

    await block.getByTestId("activity-open-panel").click();
    await expect(activity).toBeVisible();
    await expect(screen).toHaveCount(0);
    // 자리를 내주며 접힌 화면은 초점을 옛 카드로 끌어가지 않는다
    await page.evaluate(
      () => new Promise((done) => requestAnimationFrame(() => done(null))),
    );
    await expect(
      page.getByRole("button", { name: "화면 열기" }),
    ).not.toBeFocused();
  });

  await test.step("데스크톱에서 「화면 열기」 를 누른 직후 띄어쓰기와 Enter 를 눌러도 화면이 접히지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeScreen(page);
    await openSavedConversation(page);
    const screen = await openScreen(page);
    // 두 키를 이어 누르면 접혔다 다시 열려도 통과하므로 키마다 본다.
    for (const key of ["Space", "Enter"]) {
      await page.keyboard.press(key);
      await page.evaluate(
        () => new Promise((done) => requestAnimationFrame(() => done(null))),
      );
      await expect(screen).toBeVisible();
    }
    await expect(screen).toBeFocused();
    await expect(screen).toHaveRole("region");
    await expect(screen).toHaveAccessibleName("내 브라우저");
  });
});
