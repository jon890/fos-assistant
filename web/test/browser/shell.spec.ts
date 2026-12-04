import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { openTodo, seedArchived, todoEntry, waitForStartComposer } from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

// 화면 틀의 다섯 곳과 보관함을 본다(docs/features/chat/single-chat-ui/spec.md 의 REQ1-REQ4, design 「화면 틀(PR1)」, todo-screen spec REQ1).

const PLACE_LABELS = ["대화", "할 일", "사용 사례", "연결", "설정"];

function places(page: Page) {
  return page.getByRole("navigation", { name: "주요 화면" });
}

async function send(page: Page, text: string): Promise<void> {
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
}

test("두 폭 모두 다섯 곳이 이 순서로 하나만 보이고 대화 목록과 새 대화, 대화 검색이 없다", async ({ page }, testInfo) => {
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const nav = places(page);
  await expect(nav).toHaveCount(1);
  await expect(nav.getByRole("link")).toHaveText(PLACE_LABELS);
  await expect(nav.getByRole("link", { name: "대화" })).toHaveAttribute("aria-current", "page");
  const box = (await nav.boundingBox())!;
  const viewport = page.viewportSize()!;
  if (testInfo.project.name === "mobile") {
    // 휴대폰은 아래 탭 바다.
    expect(box.y + box.height).toBeGreaterThan(viewport.height - 2);
    expect(box.width).toBeGreaterThan(viewport.width - 2);
  } else {
    // 넓은 화면은 왼쪽 옆 막대다.
    expect(box.x).toBeLessThan(2);
    expect(box.height).toBeGreaterThan(viewport.height / 2);
  }
  await expect(page.getByRole("navigation", { name: "대화 목록" })).toHaveCount(0);
  await expect(page.getByRole("link", { name: "새 대화" })).toHaveCount(0);
  await expect(page.getByRole("searchbox", { name: "대화 검색" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "사이드바 열기" })).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(viewport.width);
});

test("다섯 곳을 오가면 그 곳이 골라지고 「대화」 로 돌아오면 기본 대화가 열린다", async ({ page }) => {
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const room = page.url();
  await places(page).getByRole("link", { name: "연결" }).click();
  await expect(page).toHaveURL(/\/connections$/);
  await expect(places(page).getByRole("link", { name: "연결" })).toHaveAttribute("aria-current", "page");
  await places(page).getByRole("link", { name: "설정" }).click();
  await expect(page).toHaveURL(/\/settings$/);
  await expect(places(page).getByRole("link", { name: "설정" })).toHaveAttribute("aria-current", "page");
  await places(page).getByRole("link", { name: /^할 일/ }).click();
  await expect(page).toHaveURL(/\/todo$/);
  await expect(places(page).getByRole("link", { name: /^할 일/ })).toHaveAttribute("aria-current", "page");
  await places(page).getByRole("link", { name: "사용 사례" }).click();
  await expect(page).toHaveURL(/\/use-cases$/);
  await expect(page.getByRole("heading", { name: "사용 사례", level: 1 })).toBeVisible();
  await places(page).getByRole("link", { name: "대화" }).click();
  await expect(page).toHaveURL(room);
});

test("기본 대화에서 보내면 같은 주소에 남고 새로 고쳐도 이어진다", async ({ page }, testInfo) => {
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const room = page.url();
  await waitForStartComposer(page);
  const text = `기본 대화 검사 ${testInfo.project.name} ${Date.now()}`;
  await send(page, text);
  await expect(page.getByTestId("assistant-message").last()).toBeVisible({ timeout: 30_000 });
  await expect(page).toHaveURL(room);
  await page.reload();
  await expect(page.getByTestId("user-message").last()).toContainText(text);
  // 다시 「대화」 로 오면 맨 아래가 보인다.
  await places(page).getByRole("link", { name: "설정" }).click();
  // 설정으로 옮겨 간 뒤에 누른다. 옮기기 전이면 「대화」 가 아직 골라져 있어 맨 아래로 내리기만 하고, 그 뒤 설정이 열린다.
  await expect(page).toHaveURL(/\/settings$/);
  await places(page).getByRole("link", { name: "대화" }).click();
  await expect(page).toHaveURL(room);
  await expect(page.getByTestId("assistant-message").last()).toBeInViewport();
});

test("없앤 주소는 기본 대화로 넘어가고 새 대화 단축키는 아무것도 열지 않는다", async ({ page }) => {
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const room = page.url();
  for (const old of ["/new", "/now", "/now?tab=notifications", "/notifications"]) {
    await page.goto(old);
    await expect(page, old).toHaveURL(room);
  }
  await page.locator("body").click({ position: { x: 5, y: 300 } });
  for (const key of ["Control+Shift+O", "Meta+Shift+O", "Control+K"]) {
    await page.keyboard.press(key);
    await expect(page).toHaveURL(room);
  }
});

test("없는 대화 주소는 「대화로」 링크를 보인다", async ({ page }) => {
  await page.goto("/chat/00000000-0000-4000-8000-000000000000");
  await expect(page.getByTestId("conversation-not-found")).toBeVisible();
  await expect(page.getByTestId("conversation-not-found").getByRole("link", { name: "대화로" })).toHaveAttribute(
    "href",
    "/",
  );
});

test.describe("휴대폰 탭 바의 자리와 숨기는 곳", () => {
  test.beforeEach(({}, testInfo) => {
    test.skip(testInfo.project.name !== "mobile", "탭 바는 휴대폰에만 있다");
  });

  test("입력창을 눌러 키보드가 올라오면 탭 바가 키보드 바로 위에, 입력창이 그 위에 붙고 내리면 돌아온다", async ({ page }) => {
    await page.goto("/");
    await waitForStartComposer(page);
    await expect(places(page)).toBeVisible();
    const textbox = page.getByRole("textbox", { name: "메시지" });
    // 검사 브라우저에는 화면 키보드가 없다. 아이폰처럼 창은 그대로 두고 보이는 화면(visualViewport)의 높이만 줄인다.
    const KEYBOARD = 300;
    await page.evaluate((keyboard) => {
      Object.defineProperty(window.visualViewport!, "height", {
        configurable: true,
        get: () => window.innerHeight - keyboard,
      });
    }, KEYBOARD);
    await textbox.focus();
    // 입력창이 다시 만들어지지 않는지 보려고 표시를 단다.
    await textbox.evaluate((element) => element.setAttribute("data-same-input", ""));
    await page.evaluate(() => window.visualViewport!.dispatchEvent(new Event("resize")));
    await expect(page.locator("html")).toHaveAttribute("data-keyboard", "open");
    const visibleBottom = page.viewportSize()!.height - KEYBOARD;
    await expect(places(page)).toBeVisible();
    // 동작 줄이기 설정의 검사 브라우저는 모든 속성을 100ms 동안 옮기므로 자리가 맞을 때까지 기다린다.
    const tabBottom = async () => {
      const box = (await places(page).boundingBox())!;
      return box.y + box.height;
    };
    await expect.poll(async () => Math.abs((await tabBottom()) - visibleBottom)).toBeLessThan(2);
    const tabs = (await places(page).boundingBox())!;
    const input = (await textbox.boundingBox())!;
    expect(input.y + input.height).toBeLessThanOrEqual(tabs.y);
    await expect(textbox).toBeFocused();
    await expect(textbox).toHaveAttribute("data-same-input", "");
    await page.evaluate(() => {
      Object.defineProperty(window.visualViewport!, "height", { configurable: true, get: () => window.innerHeight });
      window.visualViewport!.dispatchEvent(new Event("resize"));
    });
    await expect(page.locator("html")).not.toHaveAttribute("data-keyboard", "open");
    await expect.poll(tabBottom).toBeGreaterThan(page.viewportSize()!.height - 2);
  });

  test("옆 패널 시트가 덮는 동안과 내 브라우저 화면에서는 탭 바가 없다", async ({ page }) => {
    await page.goto("/");
    await expect(places(page)).toBeVisible();
    await openTodo(page);
    await expect(page.locator("[data-tab-bar]")).toBeHidden();
    await page.keyboard.press("Escape");
    await expect(places(page)).toBeVisible();
    await page.goto("/browser");
    await expect(page.locator("main").first()).toHaveAttribute("aria-busy", "false");
    await expect(page.locator("[data-tab-bar]")).toBeHidden();
  });
});

test("기본 대화의 위쪽에는 상태 줄 자리와 「할 일」 단추 한 줄만 있고 휴대폰은 머리 줄이 없다", async ({ page }, testInfo) => {
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  await waitForStartComposer(page);
  await send(page, `머리 줄 검사 ${Date.now()}`);
  await expect(page.getByTestId("assistant-message").last()).toBeVisible({ timeout: 30_000 });
  await expect(todoEntry(page)).toHaveCount(1);
  if (testInfo.project.name === "mobile") {
    const header = page.getByRole("banner").first();
    // 검사용 기본 비서는 이름을 지어 두어 위 막대에 앱 이름 대신 그 이름과 얼굴이 보인다(agent-avatar spec DECISION6, DECISION24).
    await expect(header.getByTestId("top-bar-title")).not.toHaveText("검사용 비서");
    await expect(header.getByTestId("assistant-face")).toBeVisible();
    await expect(header.getByTestId("todo-entry")).toBeVisible();
    // 머리 줄의 에이전트 이름표가 없다.
    await expect(page.getByRole("main").getByText("에이전트", { exact: true })).toBeHidden();
  } else {
    // 넓은 화면의 머리 줄은 기본 비서의 이름 대신 상태 줄 자리를 둔다(chat-service-connection spec REQ13).
    await expect(page.getByTestId("conversation-status")).toBeAttached();
    await expect(page.getByRole("main").getByText("에이전트", { exact: true })).toBeHidden();
  }
});

test.describe("지난 대화 보관함", () => {
  test("최근에 고친 순서로 보이고 점검 자리는 빠지며 제목으로 찾고 메뉴에는 「지우기」 만 있다", async ({ page }, testInfo) => {
    const stamp = `${testInfo.project.name} ${Date.now()}`;
    const older = `보관함 앞 대화 ${stamp}`;
    const newer = `보관함 뒤 대화 ${stamp}`;
    await seedArchived(older);
    await seedArchived(newer);
    // 살펴보기 한 번이 도는 점검 자리는 가장 나중에 만들어도 목록에 보이지 않는다(history-removal design 의 PR1).
    await seedArchived(`보관함 점검 자리 ${stamp}`, { check: true });
    await page.goto("/settings/history");
    await expect(places(page).getByRole("link", { name: "설정" })).toHaveAttribute("aria-current", "page");
    const list = page.getByRole("navigation", { name: "지난 대화" });
    const rows = list.getByRole("link").filter({ hasText: stamp });
    await expect(rows).toHaveText([newer, older]);

    await page.getByRole("searchbox", { name: "지난 대화 찾기" }).fill(older);
    await expect(list.getByRole("link").filter({ hasText: stamp })).toHaveText([older]);

    await list.getByRole("button", { name: `${older} 메뉴` }).click();
    await expect(page.getByRole("menuitem")).toHaveText(["지우기"]);
    await page.getByRole("menuitem", { name: "지우기" }).click();
    await page.getByRole("alertdialog").getByRole("button", { name: "지우기" }).click();
    await expect(list.getByRole("link", { name: older })).toHaveCount(0);
    await page.reload();
    await page.getByRole("searchbox", { name: "지난 대화 찾기" }).fill(older);
    await expect(page.getByText("맞는 대화가 없어요")).toBeVisible();
  });

  test("보관함 대화는 읽기만 하고 「대화로」 와 휴대폰 뒤로 가기가 있으며 「지금 살펴보기」 가 없다", async ({ page }, testInfo) => {
    const title = `읽기만 하는 보관함 대화 ${testInfo.project.name} ${Date.now()}`;
    const id = await seedArchived(title);
    await page.goto("/settings/history");
    await page.getByRole("navigation", { name: "지난 대화" }).getByRole("link", { name: title }).click();
    await expect(page).toHaveURL(new RegExp(`/chat/${id}$`));
    await expect(page.getByTestId("read-only-notice")).toBeVisible();
    await expect(page.getByRole("textbox", { name: "메시지" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "지금 살펴보기" })).toHaveCount(0);
    await expect(places(page).getByRole("link", { name: "설정" })).toHaveAttribute("aria-current", "page");
    if (testInfo.project.name === "mobile") {
      // 보관함 대화의 위 막대에는 비서 얼굴이 없다(warm-companion spec DECISION23).
      await expect(page.getByRole("banner").getByTestId("assistant-face")).toHaveCount(0);
      await page.getByRole("link", { name: "지난 대화로" }).click();
      await expect(page).toHaveURL(/\/settings\/history$/);
      await page.goBack();
    }
    await page.getByTestId("read-only-notice").getByRole("link", { name: "대화로" }).click();
    await expect(page).toHaveURL(CONVERSATION_URL);
    await expect(page).not.toHaveURL(new RegExp(`/chat/${id}$`));
  });
});
