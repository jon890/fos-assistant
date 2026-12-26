import { expect, test } from "./fixtures.ts";
import { waitForStartComposer } from "./helpers.ts";
import { script, send } from "./new-person.ts";
import type {
  Locator,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

// 메뉴와 입력창이 화면 위에 떠 있고 내용이 그 뒤까지 이어진다(docs/features/platform/ui-redesign/spec.md 의 REQ1, REQ7).
// 떠 있는 것 뒤로 내용이 지나가므로, 끝까지 내렸을 때 마지막 내용이 가리지 않는지를 본다.

const menu = (page: Page) =>
  page.getByRole("navigation", { name: "주요 화면" });
const shell = (page: Page) => page.getByTestId("composer-shell");
const input = (page: Page) => page.getByRole("textbox", { name: "메시지" });
const scrollBox = (page: Page) => page.getByTestId("message-scroll");
const copyButton = (page: Page) =>
  page
    .getByTestId("assistant-message")
    .last()
    .getByRole("button", { name: "답 복사", exact: true });

async function edges(locator: Locator) {
  const box = (await locator.boundingBox())!;
  return { top: box.y, bottom: box.y + box.height };
}

/** 화면보다 긴 답이 있는 대화를 연다. 답의 마지막 줄은 「마지막 줄이에요」 다. */
async function openLongChat(page: Page, testInfo: TestInfo) {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await page.goto("/");
  await waitForStartComposer(page);
  const question = `긴 답 ${testInfo.project.name} ${Date.now()}`;
  const lines = Array.from({ length: 60 }, (_, index) => `${index + 1}번째 줄`);
  await script(question, [...lines, "마지막 줄이에요"].join("\n\n"));
  await send(page, question);
  await expect(copyButton(page)).toBeVisible({ timeout: 30_000 });
}

async function scrollToEnd(page: Page) {
  await scrollBox(page).evaluate((box) => {
    box.scrollTop = box.scrollHeight;
  });
}

/** 답의 마지막 줄과 그 아래 단추가 입력창보다 위에 있다. */
async function expectEndAboveComposer(page: Page) {
  await expect
    .poll(async () => {
      const end = await edges(copyButton(page));
      return (await edges(shell(page))).top - end.bottom;
    })
    .toBeGreaterThanOrEqual(0);
  await expect(page.getByText("마지막 줄이에요")).toBeInViewport({ ratio: 1 });
}

test("대화가 화면 전체를 쓰고 마지막 줄까지 내리면 떠 있는 입력창에 가리지 않는다 @both", async ({
  page,
}, testInfo) => {
  await openLongChat(page, testInfo);

  await test.step("대화 칸이 화면 위 끝부터 아래 끝까지고 메뉴와 입력창이 그 위에 떠 있다", async () => {
    const box = await edges(scrollBox(page));
    expect(box.top).toBeLessThanOrEqual(1);
    expect(box.bottom).toBeGreaterThanOrEqual(page.viewportSize()!.height - 1);
    for (const floating of [menu(page), shell(page)]) {
      const { top, bottom } = await edges(floating);
      expect(top).toBeGreaterThan(box.top);
      expect(bottom).toBeLessThan(box.bottom);
    }
  });

  await test.step("마지막 줄까지 내리면 답의 끝이 입력창 위에 보인다", async () => {
    await scrollToEnd(page);
    await expectEndAboveComposer(page);
  });

  await test.step("여러 줄을 써 입력창이 커져도 답의 끝이 가리지 않는다", async () => {
    const before = await edges(shell(page));
    await input(page).fill("한 줄\n두 줄\n세 줄\n네 줄\n다섯 줄");
    await expect
      .poll(async () => (await edges(shell(page))).top)
      .toBeLessThan(before.top - 20);
    await expectEndAboveComposer(page);
  });

  await test.step("맨 위로 올리면 첫 메시지가 메뉴와 비서 이름표에 가리지 않는다", async () => {
    await scrollBox(page).evaluate((box) => {
      box.scrollTop = 0;
    });
    const first = page.getByTestId("user-message").first();
    await expect(first).toBeInViewport({ ratio: 1 });
    const above =
      testInfo.project.name === "mobile"
        ? page.getByTestId("top-bar-presence")
        : menu(page);
    expect((await edges(first)).top).toBeGreaterThanOrEqual(
      (await edges(above)).bottom,
    );
  });
});

test("휴대폰 키보드가 올라와도 입력란과 답의 마지막 줄이 보이는 화면 안에 있다 @both", async ({
  page,
}, testInfo) => {
  test.skip(
    testInfo.project.name !== "mobile",
    "화면 키보드는 휴대폰에만 있다",
  );
  await openLongChat(page, testInfo);
  await scrollToEnd(page);
  await input(page).focus();
  // 검사 브라우저에는 화면 키보드가 없다. 아이폰처럼 창은 그대로 두고 보이는 화면의 높이만 줄인다.
  const KEYBOARD = 300;
  await page.evaluate((keyboard) => {
    Object.defineProperty(window.visualViewport!, "height", {
      configurable: true,
      get: () => window.innerHeight - keyboard,
    });
    window.visualViewport!.dispatchEvent(new Event("resize"));
  }, KEYBOARD);
  await expect(page.locator("html")).toHaveAttribute("data-keyboard", "open");

  const visibleBottom = page.viewportSize()!.height - KEYBOARD;
  await expect
    .poll(async () => (await edges(menu(page))).bottom)
    .toBeLessThanOrEqual(visibleBottom);
  await expect
    .poll(
      async () =>
        (await edges(menu(page))).top - (await edges(shell(page))).bottom,
    )
    .toBeGreaterThanOrEqual(0);
  expect((await edges(input(page))).top).toBeGreaterThan(0);
  await expect(input(page)).toBeFocused();
  await expectEndAboveComposer(page);
});

test("다른 화면도 끝까지 내리면 마지막 내용이 떠 있는 메뉴에 가리지 않는다 @both", async ({
  page,
}, testInfo) => {
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  for (const path of [
    "/connections",
    "/settings/profile",
    "/todo",
    "/files",
    "/memory",
  ]) {
    await test.step(path, async () => {
      await page.goto(path);
      const main = page.getByRole("main").first();
      await expect(main).toBeVisible();
      await expect(menu(page)).toBeVisible();
      // 늦게 온 목록이 길이를 바꾸면 다시 끝까지 내려 잰다.
      await expect
        .poll(async () => {
          const last = await main.evaluate((element) => {
            for (const box of [element, ...element.querySelectorAll("*")])
              if (box.scrollHeight > box.clientHeight)
                box.scrollTop = box.scrollHeight;
            // 글자나 누를 것이 든 요소 가운데 가장 아래에 보이는 것의 아래 끝이다.
            return Math.max(
              0,
              ...[...element.querySelectorAll("a, button, p, h1, h2, h3")]
                .filter((item) => item.checkVisibility())
                .map((item) => item.getBoundingClientRect().bottom),
            );
          });
          const { top, bottom } = await edges(menu(page));
          // 휴대폰 메뉴는 아래에, 넓은 화면 메뉴는 위에 있다.
          const limit =
            testInfo.project.name === "mobile"
              ? top
              : page.viewportSize()!.height;
          expect(bottom).toBeGreaterThan(0);
          return last > 0 && last <= limit;
        })
        .toBe(true);
    });
  }
});
