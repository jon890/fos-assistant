import { SCRIPT_PAUSE_EVENT } from "../../../test/e2e/fake-hermes.ts";
import { expect, test } from "./fixtures.ts";
import { openStart, settingsButton } from "./helpers.ts";
import { exchange, script, send } from "./new-person.ts";
import type {
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 유리 클래스가 팩의 값대로 비치고, 투명도를 줄이면 불투명해지는지 본다(docs/features/platform/ui-redesign/spec.md 의 REQ3).
 *
 * <p>기본 팩이 바뀌어도 같은 것을 보게 `<html>` 의 속성을 직접 바꿔 팩을 입힌다. 흐림을 쓸 수 없는 브라우저의 면은
 * Chromium 으로 만들 수 없어 design-tokens.test.ts 가 CSS 의 기본 면을 읽는다.
 */

/** 휴대폰에서 동시에 뒤를 흐려도 되는 면의 수다(설계 "흐림의 상한과 측정"). */
const MOBILE_BLUR_LIMIT = 4;
const MOBILE_BLUR_LIMIT_WITH_DIALOG = 5;

/** 비치는 팩은 물유리, 비치지 않는 팩은 살구로 본다. */
async function usePack(page: Page, name: "water-glass" | "apricot") {
  await page.evaluate((name) => {
    document.documentElement.dataset.themePack = name;
  }, name);
}

/** 밝은 화면, 어두운 화면, 밝은 화면 안의 어두운 자리에 놓은 유리의 면과 테두리, 카드의 불투명도다. */
async function readGlass(page: Page) {
  return page.locator("html").evaluate((html) => {
    const place = document.createElement("div");
    const glass = document.createElement("div");
    glass.className = "glass";
    const border = document.createElement("div");
    border.style.color = "var(--input)";
    const card = document.createElement("div");
    card.className = "bg-card";
    place.append(glass, border, card);
    document.body.append(place);
    const opacity = (color: string) => {
      const alpha =
        /\/ ([\d.]+)\)$/.exec(color) ?? /^rgba\(.*, ([\d.]+)\)$/.exec(color);
      return alpha ? Number(alpha[1]) : 1;
    };
    const read = (dark: boolean, placeClass = "") => {
      html.classList.toggle("dark", dark);
      place.className = placeClass;
      const styles = getComputedStyle(glass);
      return {
        opacity: opacity(styles.backgroundColor),
        card: opacity(getComputedStyle(card).backgroundColor),
        filter: styles.backdropFilter,
        clearBorder: styles.boxShadow.startsWith(
          getComputedStyle(border).color,
        ),
      };
    };
    const result = {
      light: read(false),
      dark: read(true),
      darkInside: read(false, "dark"),
    };
    html.classList.remove("dark");
    place.remove();
    return result;
  });
}

const LIGHT = {
  opacity: 0.78,
  card: 0.88,
  filter: "blur(22px)",
  clearBorder: false,
};
const DARK = { ...LIGHT, opacity: 0.8, card: 0.92 };
const CLEAR = { light: LIGHT, dark: DARK, darkInside: DARK };
const SOLID = { opacity: 1, card: 1, filter: "none", clearBorder: true };
const REDUCED = { light: SOLID, dark: SOLID, darkInside: SOLID };

test("비치는 팩의 유리와 카드가 기기의 투명도 줄이기나 화면의 스위치를 켜면 불투명한 면과 또렷한 테두리로 바뀐다", async ({
  page,
}) => {
  await openStart(page);
  await usePack(page, "water-glass");
  expect(await readGlass(page)).toEqual(CLEAR);

  const cdp = await page.context().newCDPSession(page);
  const deviceSetting = (value: string) =>
    cdp.send("Emulation.setEmulatedMedia", {
      features: [{ name: "prefers-reduced-transparency", value }],
    });
  await deviceSetting("reduce");
  expect(await readGlass(page)).toEqual(REDUCED);
  await deviceSetting("no-preference");
  expect(await readGlass(page)).toEqual(CLEAR);

  await page.evaluate(() => {
    document.documentElement.dataset.transparency = "reduced";
  });
  expect(await readGlass(page)).toEqual(REDUCED);
});

/** 화면에 보이면서 뒤를 흐리는 요소다. 스크롤하는 대화 안과 다른 유리 안에 있는지도 함께 읽는다. */
async function blurredSurfaces(page: Page) {
  return page.evaluate(() => {
    const blurs = (element: Element, pseudo: string | null = null) =>
      /blur\((?!0px)/.test(getComputedStyle(element, pseudo).backdropFilter);
    return [...document.body.querySelectorAll("*")].flatMap((element) => {
      const { width, height } = element.getBoundingClientRect();
      if (width === 0 || height === 0 || !element.checkVisibility()) return [];
      const surfaces = [null, "::before", "::after"].filter((pseudo) =>
        blurs(element, pseudo),
      );
      const inside =
        element.closest('[data-testid="message-scroll"]') !== null ||
        element.parentElement?.closest(".glass") != null;
      return surfaces.map((pseudo) => ({
        name: `${element.tagName.toLowerCase()}.${element.classList.contains("glass") ? "glass" : element.classList[0]}${pseudo ?? ""}`,
        inside,
      }));
    });
  });
}

test("투명도를 줄이면 떠 있는 메뉴와 이름 단추, 입력창이 불투명해져 뒤의 대화가 비치지 않는다 @both", async ({
  page,
}) => {
  await openStart(page);
  await usePack(page, "water-glass");
  const surfaces = [
    page.getByRole("navigation", { name: "주요 화면" }),
    settingsButton(page),
    page.getByTestId("composer-shell"),
  ];
  for (const surface of surfaces)
    await expect(surface).toHaveCSS("backdrop-filter", "blur(22px)");

  await page.evaluate(() => {
    document.documentElement.dataset.transparency = "reduced";
  });
  for (const surface of surfaces) {
    await expect(surface).toHaveCSS("backdrop-filter", "none");
    // 불투명한 색은 rgb() 로, 비치는 색은 투명도를 붙여 읽힌다.
    await expect(surface).toHaveCSS("background-color", /^(?!.*(rgba|\/)).+$/);
  }
});

/** 비서의 이름과 지금 하는 일이 함께 떠 있는, 유리가 가장 많은 대화 화면을 만든다. */
async function openWorkingChat(page: Page, testInfo: TestInfo) {
  await openStart(page);
  await exchange(page, `유리 검사 ${testInfo.project.name}`);
  const input = `유리 진행 ${testInfo.project.name}`;
  await script(input, "다 찾았어요.", [
    { event: "tool.started", tool: "web_search", preview: "서울 날씨" },
    { event: SCRIPT_PAUSE_EVENT },
    {
      event: "tool.completed",
      tool: "web_search",
      duration: 0.2,
      error: false,
    },
  ]);
  await send(page, input);
  await expect(
    page.getByTestId("live-line").filter({ visible: true }),
  ).toHaveText("검색하고 있어요 서울 날씨");
}

test("360px 대화 화면에서 뒤를 흐리는 면이 네 개를 넘지 않고, 창이 열려도 다섯 개를 넘지 않는다 @both", async ({
  page,
  hermes,
}, testInfo) => {
  test.skip(testInfo.project.name !== "mobile", "휴대폰 폭의 상한이다");
  await page.setViewportSize({ width: 360, height: 780 });
  await openWorkingChat(page, testInfo);
  try {
    // 살구 팩의 유리는 비치지 않고, 비서 얼굴 뒤와 화면 맨 위는 바탕색만 깔아 흐리는 면이 없다.
    await usePack(page, "apricot");
    for (const name of [".presence-veil", ".presence-halo"])
      await expect(page.locator(name).filter({ visible: true })).toHaveCount(1);
    await expect.poll(() => blurredSurfaces(page)).toEqual([]);

    await usePack(page, "water-glass");
    // 메뉴와 입력창, 비서 이름표, 이름 단추까지 세어지는지 먼저 본다. 세지 못하면 상한을 늘 통과한다. 움직임 줄이기의 짧은 전환이 끝날 때까지 기다린다.
    await expect
      .poll(async () =>
        (await blurredSurfaces(page)).filter(({ name }) =>
          name.endsWith(".glass"),
        ),
      )
      .toHaveLength(4);
    const chat = await blurredSurfaces(page);
    expect(chat.length).toBeLessThanOrEqual(MOBILE_BLUR_LIMIT);
    expect(chat.filter(({ inside }) => inside)).toEqual([]);

    const block = page.locator(
      '[data-testid="activity-block"][data-mode="live"]',
    );
    await block.getByTestId("activity-toggle").click();
    await block.getByTestId("activity-open-panel").click();
    await expect(page.getByRole("dialog", { name: "작업 과정" })).toBeVisible();
    const withDialog = await blurredSurfaces(page);
    expect(withDialog.length).toBeLessThanOrEqual(
      MOBILE_BLUR_LIMIT_WITH_DIALOG,
    );
    expect(withDialog.filter(({ inside }) => inside)).toEqual([]);
  } finally {
    await expect
      .poll(async () => {
        await hermes.releaseLongActivity();
        return page
          .locator('[data-testid="activity-block"][data-mode="live"]')
          .count();
      })
      .toBe(0);
  }
});
