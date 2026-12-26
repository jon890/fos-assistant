import { CONVERSATION_URL, expect, test } from "./fixtures.ts";
import { clippedText } from "./clipped-text.ts";
import { settingsButton, waitForStartComposer } from "./helpers.ts";
import { startNextCondition } from "./next-condition.ts";
import { horizontalOverflow, openScreen } from "./screens.ts";
import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";

// 화면 틀의 네 곳을 본다(docs/features/chat/single-chat-ui/spec.md 의 REQ1-REQ4, design 「화면 틀(PR1)」, todo-screen spec REQ1,
// task-catalog spec REQ26, REQ27).

const PLACE_LABELS = ["대화", "할 일", "보관함", "연결"];

function places(page: Page) {
  return page.getByRole("navigation", { name: "주요 화면" });
}

async function send(page: Page, text: string): Promise<void> {
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기" }).click();
}

test("네 곳을 오가거나 조회를 다시 시도해도 고른 곳과 열린 대화가 그대로다 @both", async ({
  page,
}, testInfo) => {
  await test.step("두 폭 모두 네 곳이 이 순서로 하나만 보이고 대화 목록과 새 대화, 대화 검색이 없다", async () => {
    await page.goto("/");
    await expect(page).toHaveURL(CONVERSATION_URL);
    const nav = places(page);
    await expect(nav).toHaveCount(1);
    await expect(nav.getByRole("link")).toHaveText(PLACE_LABELS);
    await expect(nav.getByRole("link", { name: "대화" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    const box = (await nav.boundingBox())!;
    const viewport = page.viewportSize()!;
    if (testInfo.project.name === "mobile") {
      // 휴대폰은 화면 아래에 떠 있는 메뉴다. 화면 끝에서 조금 떨어져 있다.
      expect(box.y).toBeGreaterThan(viewport.height * 0.8);
      expect(box.y + box.height).toBeLessThan(viewport.height);
    } else {
      // 넓은 화면은 화면 위쪽에 떠 있는 메뉴다.
      expect(box.y).toBeGreaterThan(0);
      expect(box.y + box.height).toBeLessThan(viewport.height * 0.1);
    }
    // 두 폭 모두 좌우 가운데다(ui-redesign 스펙의 REQ7).
    expect(Math.abs(box.x + box.width / 2 - viewport.width / 2)).toBeLessThan(
      2,
    );
    await expect(
      page.getByRole("navigation", { name: "대화 목록" }),
    ).toHaveCount(0);
    await expect(page.getByRole("link", { name: "새 대화" })).toHaveCount(0);
    await expect(
      page.getByRole("searchbox", { name: "대화 검색" }),
    ).toHaveCount(0);
    await expect(
      page.getByRole("button", { name: "사이드바 열기" }),
    ).toHaveCount(0);
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth),
    ).toBeLessThanOrEqual(viewport.width);
  });

  await test.step("네 곳을 오가면 그 곳이 골라지고 「대화」 로 돌아오면 기본 대화가 열린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.goto("/");
    await expect(page).toHaveURL(CONVERSATION_URL);
    const room = page.url();
    await places(page).getByRole("link", { name: "연결" }).click();
    await expect(page).toHaveURL(/\/connections$/);
    await expect(
      places(page).getByRole("link", { name: "연결" }),
    ).toHaveAttribute("aria-current", "page");
    // 설정은 메뉴에 없고 이름 단추로 연다. 설정에서는 메뉴의 어느 곳도 고르지 않는다.
    await settingsButton(page).click();
    await expect(page).toHaveURL(/\/settings$/);
    await expect(settingsButton(page)).toHaveAttribute("aria-current", "page");
    await expect(places(page).locator("[aria-current]")).toHaveCount(0);
    // 보관함은 파일이 먼저 열리고 옆의 탭으로 기억을 연다.
    await places(page).getByRole("link", { name: "보관함" }).click();
    await expect(page).toHaveURL(/\/files(\?view=photos)?$/);
    const tabs = page.getByRole("navigation", { name: "보관함" });
    await expect(tabs.getByRole("link")).toHaveText(["파일", "기억"]);
    await expect(tabs.getByRole("link", { name: "파일" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    await tabs.getByRole("link", { name: "기억" }).click();
    await expect(page).toHaveURL(/\/memory$/);
    await expect(tabs.getByRole("link", { name: "기억" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    await places(page)
      .getByRole("link", { name: /^할 일/ })
      .click();
    await expect(page).toHaveURL(/\/todo$/);
    await expect(
      places(page).getByRole("link", { name: /^할 일/ }),
    ).toHaveAttribute("aria-current", "page");
    await places(page).getByRole("link", { name: "대화" }).click();
    await expect(page).toHaveURL(room);
  });

  await test.step("대화 정보 조회를 다시 시도해도 열린 대화와 쓰던 글을 유지한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.goto("/");
    await expect(page).toHaveURL(CONVERSATION_URL);
    const room = page.url();
    const rowPath = `/api/chat/conversations/${new URL(room).pathname.split("/").at(-1)}`;
    let rowAvailable = false;
    await page.route(
      (url) => url.pathname === rowPath,
      async (route) => {
        if (rowAvailable) await route.continue();
        else await route.fulfill({ status: 503 });
      },
    );

    await page.reload();
    const retry = page.getByRole("button", { name: "대화 정보 다시 읽기" });
    const composer = page.getByRole("textbox", { name: "메시지" });
    await expect(retry).toBeVisible();
    await expect(page).toHaveURL(room);
    await expect(composer).toHaveCount(0);
    rowAvailable = true;
    await retry.click();
    await waitForStartComposer(page);
    await expect(retry).toHaveCount(0);

    rowAvailable = false;
    await send(
      page,
      `대화 정보 재시도 검사 ${testInfo.project.name} ${Date.now()}`,
    );
    await expect(retry).toBeVisible();
    await composer.fill("다음에 보내려고 쓰던 글");
    await expect(page).toHaveURL(room);
    // 답변을 마칠 때 자동으로 다시 읽는다. 그 요청도 실패한 뒤에 수동 재시도만 성공하게 한다.
    await expect(
      page.getByRole("button", { name: "중지", exact: true }),
    ).toHaveCount(0);
    await expect(retry).toBeVisible();
    rowAvailable = true;
    await retry.click();
    await expect(retry).toHaveCount(0);
    await expect(composer).toHaveValue("다음에 보내려고 쓰던 글");
  });

  await test.step("없앤 옛 맡길 일 주소는 다른 곳으로 넘기지 않고 모르는 주소와 같은 찾을 수 없는 화면이다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const unknown = await page.goto("/no-such-place");
    expect(unknown?.status()).toBe(404);
    const notFound = await page.locator("body").innerText();
    const old = await page.goto("/use-cases");
    expect(old?.status()).toBe(404);
    await expect(page).toHaveURL(/\/use-cases$/);
    expect(await page.locator("body").innerText()).toBe(notFound);
  });
});

/** 전에 저장한 주소마다 여는 화면의 제목과 골라지는 곳이다(docs/features/platform/ui-redesign/spec.md 의 REQ8). */
const SAVED_ADDRESSES = [
  { url: "/tasks", place: "할 일", heading: "예약 작업" },
  { url: "/tasks/new", place: "할 일", heading: "새 예약 작업" },
  { url: "/settings/work-log", place: "할 일", heading: "작업 기록" },
  { url: "/files", place: "보관함", heading: "파일 공간" },
  { url: "/files/workspace", place: "보관함", heading: "에이전트 작업 폴더" },
  { url: "/memory", place: "보관함", heading: "기억" },
  { url: "/agents", place: "연결", heading: "에이전트" },
];

test("전에 저장한 주소는 같은 내용을 열고 새 자리의 메뉴가 골라져 있으며 이름 단추로 설정을 열 수 있다", async ({
  page,
}) => {
  for (const { url, place, heading } of SAVED_ADDRESSES)
    await test.step(url, async () => {
      await page.goto(url);
      await expect(
        page
          .getByRole("main")
          .getByRole("heading", { name: heading, exact: true })
          .first(),
      ).toBeInViewport();
      await expect(
        places(page).locator('[aria-current="page"]'),
      ).toHaveAccessibleName(new RegExp(`^${place}`));
      await expect(settingsButton(page)).toHaveAttribute("href", "/settings");
    });

  await test.step("연결 화면의 「함께 일하는 비서」 묶음에서 에이전트를 연다", async () => {
    await page.goto("/connections");
    const group = page.getByRole("region", { name: "함께 일하는 비서" });
    await expect(
      group.getByRole("button", { name: "새 에이전트" }),
    ).toBeVisible();
    await group
      .getByRole("list", { name: "쓸 수 있는 에이전트" })
      .getByRole("link")
      .first()
      .click();
    await expect(page).toHaveURL(/\/agents\/[^/]+$/);
  });
});

/** 두 요소가 겹친 넓이가 있는지다. 화면에 없는 요소는 겹치지 않은 것으로 본다. */
async function overlaps(a: Locator, b: Locator): Promise<boolean> {
  const [first, second] = [await a.boundingBox(), await b.boundingBox()];
  if (!first || !second) return false;
  return (
    first.x < second.x + second.width &&
    second.x < first.x + first.width &&
    first.y < second.y + second.height &&
    second.y < first.y + first.height
  );
}

test("테마 팩 셋에서 메뉴와 이름 단추, 새 자리의 화면이 넘치거나 서로 가리지 않는다 @both", async ({
  page,
}) => {
  test.slow();
  const button = settingsButton(page);
  for (const url of ["/", "/todo", "/files", "/connections", "/settings"]) {
    await openScreen(page, url);
    for (const pack of ["water-glass", "large-text", "apricot"])
      await test.step(`${url} ${pack}`, async () => {
        await page.locator("html").evaluate((html, name) => {
          html.dataset.themePack = name;
        }, pack);
        await expect(button).toBeVisible();
        // 움직임 줄이기의 짧은 전환이 끝나 자리가 정해질 때까지 다시 잰다.
        await expect
          .poll(async () => {
            const viewport = page.viewportSize()!;
            const problems: string[] = [];
            const overflow = await horizontalOverflow(page);
            if (overflow > 0) problems.push(`가로로 ${overflow}px 넘친다`);
            for (const floating of [places(page), button]) {
              const box = (await floating.boundingBox())!;
              if (box.x < 0 || box.x + box.width > viewport.width)
                problems.push("떠 있는 것이 화면 밖으로 나간다");
            }
            const box = (await button.boundingBox())!;
            if (Math.min(box.width, box.height) < 44)
              problems.push("이름 단추가 44px 보다 작다");
            for (const [name, other] of [
              ["메뉴", places(page)],
              ["제목", page.locator("main h1").first()],
              ["위 막대 제목", page.getByTestId("top-bar-title")],
              ["대화로", page.getByRole("link", { name: "대화로" })],
              ["보관함 탭", page.getByRole("navigation", { name: "보관함" })],
              ["주 단추", page.locator('[data-slot="page-action"]').first()],
            ] as const)
              if ((await other.count()) > 0 && (await overlaps(button, other)))
                problems.push(`이름 단추가 ${name}을 가린다`);
            problems.push(...(await clippedText(page, "[data-tab-bar]")));
            return problems;
          })
          .toEqual([]);
      });
  }
});

test.describe("휴대폰 메뉴의 자리", () => {
  test.beforeEach(({}, testInfo) => {
    test.skip(
      testInfo.project.name !== "mobile",
      "화면 키보드는 휴대폰에만 있다",
    );
  });

  test("입력창을 눌러 키보드가 올라오면 탭 바가 키보드 바로 위에, 입력창이 그 위에 붙고 내리면 돌아온다 @both", async ({
    page,
  }) => {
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
    await textbox.evaluate((element) =>
      element.setAttribute("data-same-input", ""),
    );
    await page.evaluate(() =>
      window.visualViewport!.dispatchEvent(new Event("resize")),
    );
    await expect(page.locator("html")).toHaveAttribute("data-keyboard", "open");
    // 메뉴는 화면 아래 끝에서 떨어져 떠 있다. 키보드가 올라와도 그 틈은 그대로다.
    const MENU_GAP = 8;
    const visibleBottom = page.viewportSize()!.height - KEYBOARD - MENU_GAP;
    await expect(places(page)).toBeVisible();
    // 동작 줄이기 설정의 검사 브라우저는 모든 속성을 100ms 동안 옮기므로 자리가 맞을 때까지 기다린다.
    const tabBottom = async () => {
      const box = (await places(page).boundingBox())!;
      return box.y + box.height;
    };
    await expect
      .poll(async () => Math.abs((await tabBottom()) - visibleBottom))
      .toBeLessThan(2);
    const tabs = (await places(page).boundingBox())!;
    const input = (await textbox.boundingBox())!;
    expect(input.y + input.height).toBeLessThanOrEqual(tabs.y);
    await expect(textbox).toBeFocused();
    await expect(textbox).toHaveAttribute("data-same-input", "");
    await page.evaluate(() => {
      Object.defineProperty(window.visualViewport!, "height", {
        configurable: true,
        get: () => window.innerHeight,
      });
      window.visualViewport!.dispatchEvent(new Event("resize"));
    });
    await expect(page.locator("html")).not.toHaveAttribute(
      "data-keyboard",
      "open",
    );
    await expect
      .poll(async () =>
        Math.abs((await tabBottom()) + MENU_GAP - page.viewportSize()!.height),
      )
      .toBeLessThan(2);
  });
});

test("기본 대화는 같은 주소에 남고 없앤 주소와 머리의 옛 단추가 없다 @both", async ({
  page,
}, testInfo) => {
  await test.step("기본 대화에서 보내면 같은 주소에 남고 새로 고쳐도 이어진다", async () => {
    await page.goto("/");
    await expect(page).toHaveURL(CONVERSATION_URL);
    const room = page.url();
    await waitForStartComposer(page);
    const text = `기본 대화 검사 ${testInfo.project.name} ${Date.now()}`;
    await send(page, text);
    await expect(page.getByTestId("assistant-message").last()).toBeVisible({
      timeout: 30_000,
    });
    await expect(page).toHaveURL(room);
    await page.reload();
    await expect(page.getByTestId("user-message").last()).toContainText(text);
    // 다시 「대화」 로 오면 맨 아래가 보인다.
    await settingsButton(page).click();
    // 설정으로 옮겨 간 뒤에 누른다. 옮기기 전이면 「대화」 가 아직 골라져 있어 맨 아래로 내리기만 하고, 그 뒤 설정이 열린다.
    await expect(page).toHaveURL(/\/settings$/);
    await places(page).getByRole("link", { name: "대화" }).click();
    await expect(page).toHaveURL(room);
    await expect(page.getByTestId("assistant-message").last()).toBeInViewport();
  });

  await test.step("없앤 주소는 기본 대화로 넘어가고 새 대화 단축키는 아무것도 열지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.goto("/");
    await expect(page).toHaveURL(CONVERSATION_URL);
    const room = page.url();
    for (const old of ["/now", "/now?tab=notifications"]) {
      await page.goto(old);
      await expect(page, old).toHaveURL(room);
    }
    await page.locator("body").click({ position: { x: 5, y: 300 } });
    for (const key of ["Control+Shift+O", "Meta+Shift+O", "Control+K"]) {
      await page.keyboard.press(key);
      await expect(page).toHaveURL(room);
    }
  });

  await test.step("기본 대화의 위쪽에는 가운데 비서 묶음만 있고 「할 일」 단추가 없으며 휴대폰은 머리 줄이 없다", async () => {
    // 앞 조건의 답이 남아 있으면 이번 답을 기다리지 않고 통과한다.
    await startNextCondition(page);
    await page.goto("/");
    await expect(page).toHaveURL(CONVERSATION_URL);
    await waitForStartComposer(page);
    await send(page, `머리 줄 검사 ${Date.now()}`);
    await expect(page.getByTestId("assistant-message").last()).toBeVisible({
      timeout: 30_000,
    });
    // 「할 일」 단추는 메인 내비게이션의 「할 일」 곳으로 옮겼다(todo-screen spec REQ6).
    await expect(page.getByTestId("todo-entry")).toHaveCount(0);
    if (testInfo.project.name === "mobile") {
      const header = page.getByRole("banner").first();
      // 검사용 기본 비서는 이름을 지어 두어 위 막대 가운데에 앱 이름 대신 그 이름과 얼굴이 보인다(agent-avatar spec DECISION24, assistant-presence spec REQ1).
      await expect(header.getByTestId("top-bar-title")).not.toHaveText(
        "검사용 비서",
      );
      await expect(header.getByTestId("assistant-face")).toBeVisible();
      // 머리 줄의 에이전트 이름표가 없다.
      await expect(
        page.getByRole("main").getByText("에이전트", { exact: true }),
      ).toBeHidden();
    } else {
      // 넓은 화면의 머리 줄은 기본 비서의 이름표 대신 가운데 비서 묶음을 둔다(assistant-presence spec REQ3).
      await expect(
        page
          .getByTestId("header-presence")
          .getByTestId("header-assistant-face"),
      ).toBeVisible();
      await expect(
        page.getByRole("main").getByText("에이전트", { exact: true }),
      ).toBeHidden();
    }
  });
});
