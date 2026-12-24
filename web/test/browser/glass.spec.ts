import { SCRIPT_PAUSE_EVENT } from "../../../test/e2e/fake-hermes.ts";
import {
  loadThemePacks,
  renderThemePacks,
} from "../../scripts/generate-theme-packs.mts";
import type { ThemePackMode } from "../../src/themes/theme-pack.ts";
import { expect, test } from "./fixtures.ts";
import { exchange, script, send } from "./new-person.ts";
import type {
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 유리 클래스가 팩의 값대로 비치고, 투명도를 줄이면 불투명해지는지 본다(docs/features/platform/ui-redesign/spec.md 의 REQ3).
 *
 * <p>지금 있는 팩은 비치지 않으므로, 비치는 임시 팩을 생성기로 만들어 화면에 넣는다. 흐림을 쓸 수 없는 브라우저의 면은
 * Chromium 으로 만들 수 없어 design-tokens.test.ts 가 CSS 의 기본 면을 읽는다.
 */

/** 휴대폰에서 동시에 뒤를 흐려도 되는 면의 수다(설계 "흐림의 상한과 측정"). */
const MOBILE_BLUR_LIMIT = 4;
const MOBILE_BLUR_LIMIT_WITH_DIALOG = 5;

/** 화면을 비치는 임시 팩으로 바꾼다. 유리의 값만 다르고 나머지는 지금 팩과 같다. */
async function useClearPack(page: Page) {
  const [base] = await loadThemePacks();
  const clear = (mode: ThemePackMode): ThemePackMode => ({
    ...mode,
    "glass-opacity": "78%",
    "glass-filter": "blur(22px)",
  });
  const pack = {
    ...base,
    name: "test-glass",
    light: clear(base.light),
    dark: clear(base.dark),
  };
  await page.addStyleTag({
    content: renderThemePacks([pack])["theme-packs.css"],
  });
  await page.evaluate((name) => {
    document.documentElement.dataset.themePack = name;
  }, pack.name);
}

/** 밝은 화면, 어두운 화면, 밝은 화면 안의 어두운 자리에 놓은 유리의 면과 테두리다. */
async function readGlass(page: Page) {
  return page.locator("html").evaluate((html) => {
    const place = document.createElement("div");
    const glass = document.createElement("div");
    glass.className = "glass";
    const border = document.createElement("div");
    border.style.color = "var(--input)";
    place.append(glass, border);
    document.body.append(place);
    const read = (dark: boolean, placeClass = "") => {
      html.classList.toggle("dark", dark);
      place.className = placeClass;
      const styles = getComputedStyle(glass);
      const alpha =
        /\/ ([\d.]+)\)$/.exec(styles.backgroundColor) ??
        /^rgba\(.*, ([\d.]+)\)$/.exec(styles.backgroundColor);
      return {
        opacity: alpha ? Number(alpha[1]) : 1,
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

function everywhere<T>(value: T) {
  return { light: value, dark: value, darkInside: value };
}

const CLEAR = { opacity: 0.78, filter: "blur(22px)", clearBorder: false };
const REDUCED = { opacity: 1, filter: "none", clearBorder: true };

test("비치는 팩의 유리가 기기의 투명도 줄이기나 화면의 스위치를 켜면 불투명한 면과 또렷한 테두리로 바뀐다", async ({
  page,
}) => {
  await page.goto("/");
  await useClearPack(page);
  expect(await readGlass(page)).toEqual(everywhere(CLEAR));

  const cdp = await page.context().newCDPSession(page);
  const deviceSetting = (value: string) =>
    cdp.send("Emulation.setEmulatedMedia", {
      features: [{ name: "prefers-reduced-transparency", value }],
    });
  await deviceSetting("reduce");
  expect(await readGlass(page)).toEqual(everywhere(REDUCED));
  await deviceSetting("no-preference");
  expect(await readGlass(page)).toEqual(everywhere(CLEAR));

  await page.evaluate(() => {
    document.documentElement.dataset.transparency = "reduced";
  });
  expect(await readGlass(page)).toEqual(everywhere(REDUCED));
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
        name: `${element.tagName.toLowerCase()}.${element.classList[0]}${pseudo ?? ""}`,
        inside,
      }));
    });
  });
}

/** 비서의 이름과 지금 하는 일이 함께 떠 있는, 유리가 가장 많은 대화 화면을 만든다. */
async function openWorkingChat(page: Page, testInfo: TestInfo) {
  await page.goto("/");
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
    // 살구 팩의 알약은 비치지 않아 비서 뒤의 두 흐림만 남는다.
    expect(
      (await blurredSurfaces(page)).map(({ name }) => name).sort(),
    ).toEqual(["div.presence-veil", "span.presence-halo"]);

    await useClearPack(page);
    // 두 알약까지 세어지는지 먼저 본다. 세지 못하면 상한을 늘 통과한다. 움직임 줄이기의 짧은 전환이 끝날 때까지 기다린다.
    await expect
      .poll(async () =>
        (await blurredSurfaces(page)).filter(({ name }) =>
          name.endsWith(".glass"),
        ),
      )
      .toHaveLength(2);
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
