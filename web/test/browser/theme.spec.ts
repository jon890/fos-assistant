import { parseRgb } from "./color.ts";
import { expect, test } from "./fixtures.ts";
import { openAppearance } from "./helpers.ts";

test("설정의 화면 밝기에서 어둡게를 고르고 새로 고쳐도 유지한다", async ({
  page,
}) => {
  await page.goto("/settings");
  await page.evaluate(() => localStorage.setItem("theme", "light"));

  let main = await openAppearance(page);
  await expect(main.getByRole("radio", { name: "밝게" })).toBeChecked();
  await main.getByText("어둡게", { exact: true }).click();
  await expect(page.locator("html")).toHaveClass(/\bdark\b/);

  await page.reload();
  await expect(page.locator("html")).toHaveClass(/\bdark\b/);
  main = await openAppearance(page);
  await expect(main.getByRole("radio", { name: "어둡게" })).toBeChecked();
});

test("화면 밝기는 키보드로 고른다", async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem("theme", "light"));
  const main = await openAppearance(page);
  const light = main.getByRole("radio", { name: "밝게" });
  await expect(light).toBeChecked();
  await light.focus();
  await page.keyboard.press("ArrowRight");
  await expect(main.getByRole("radio", { name: "어둡게" })).toBeChecked();
  await expect(page.locator("html")).toHaveClass(/\bdark\b/);
});

test.describe("360px 폭", () => {
  test.use({ hasTouch: true });

  test("화면 밝기를 손가락으로 고르면 새로 고쳐도 남는다 @both", async ({
    page,
  }) => {
    await page.setViewportSize({ width: 360, height: 780 });
    await page.addInitScript(() => {
      if (!sessionStorage.getItem("theme-seeded")) {
        localStorage.setItem("theme", "light");
        sessionStorage.setItem("theme-seeded", "1");
      }
    });
    const main = await openAppearance(page);
    await main.getByText("어둡게", { exact: true }).tap();
    await expect(page.locator("html")).toHaveClass(/\bdark\b/);
    await page.reload();
    await expect(page.locator("html")).toHaveClass(/\bdark\b/);
  });
});

// 외부 스크립트를 막는 시험은 SSR 그림을 확인하고 hydration을 기다리지 않는다.
const firstPaintTest = test.extend({ waitForShellReady: false });

firstPaintTest(
  "저장한 어두움 모드를 첫 그림부터 적용한다",
  async ({ page }) => {
    await page.addInitScript(() => localStorage.setItem("theme", "dark"));
    await page.route(/\/_next\/static\/.*\.js(?:\?.*)?$/, (route) =>
      route.abort(),
    );

    await page.goto("/", { waitUntil: "domcontentloaded" });
    await expect(page.locator("main")).toHaveAttribute("aria-busy", "true");
    const firstScreenshot = await page.screenshot();

    expect(firstScreenshot.byteLength).toBeGreaterThan(0);
    await expect(page.locator("html")).toHaveClass(/\bdark\b/);
    // 스크립트를 막았으므로 토큰 값도 같은 자리에서 함께 읽는다.
    const read = () =>
      page.locator("body").evaluate((body) => ({
        background: getComputedStyle(body).backgroundColor,
        token: getComputedStyle(document.documentElement)
          .getPropertyValue("--background")
          .trim(),
      }));
    await expect
      .poll(
        async () => {
          const { background, token } = await read();
          return token === ""
            ? "토큰이 비어 있다"
            : parseRgb(background).join(",") === parseRgb(token).join(",");
        },
        { message: "어두움 모드의 body 바탕이 --background 이어야 한다" },
      )
      .toBe(true);
    const { token } = await read();
    const light = await page.locator("html").evaluate((html) => {
      html.classList.remove("dark");
      const value = getComputedStyle(html)
        .getPropertyValue("--background")
        .trim();
      html.classList.add("dark");
      return value;
    });
    expect(
      parseRgb(token),
      "어두움의 --background 는 밝음의 값과 달라야 이 검사가 뜻이 있다",
    ).not.toEqual(parseRgb(light));
  },
);
