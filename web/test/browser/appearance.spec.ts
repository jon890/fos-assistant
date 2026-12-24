import type {
  Locator,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { loadThemePacks } from "../../scripts/generate-theme-packs.mts";
import { DEFAULT_THEME_PACK } from "../../src/themes/default-theme-pack.ts";
import { parseRgb } from "./color.ts";
import { expect, test } from "./fixtures.ts";
import { openAppearance } from "./helpers.ts";

// 설정의 "화면 모양" 에서 팩과 투명도를 고르고, 고른 값이 첫 HTML 부터 남는지 본다
// (docs/features/platform/ui-redesign/spec.md 의 REQ3, REQ4). 밝기 고르기는 theme.spec.ts 가 본다.

const SAVE_PACK = "**/api/appearance/theme-pack";

function packRadio(main: Locator, name: string) {
  return main
    .getByRole("group", { name: "화면 모양" })
    .getByRole("radio", { name });
}

/** 앞에서 고른 팩의 늦은 응답과 섞이지 않게, 이 팩을 저장한 응답만 기다린다. */
function waitForPackSaved(page: Page, name: string) {
  return page.waitForResponse(
    (response) =>
      response.url().endsWith("/api/appearance/theme-pack") &&
      response.request().postDataJSON().themePack === name,
  );
}

/** 라디오는 숨어 있고 사람은 미리보기 상자를 누른다. */
function choosePack(main: Locator, label: string) {
  return main
    .getByRole("group", { name: "화면 모양" })
    .locator("label", { hasText: label })
    .click();
}

function expectPack(page: Page, name: string) {
  return expect(page.locator("html")).toHaveAttribute("data-theme-pack", name);
}

/** 스크립트가 돌기 전 서버가 보낸 `<html>` 태그다. */
async function firstHtml(page: Page, url = "/") {
  const html = await (await page.request.get(url)).text();
  return html.match(/<html[^>]*>/)?.[0] ?? "";
}

test("팩을 누르면 바로 바뀌고 되돌릴 수 있으며, 새로 고쳐도 첫 HTML 부터 고른 팩이다 @both", async ({
  page,
}) => {
  const main = await openAppearance(page);
  const undo = main.getByRole("button", { name: "되돌리기" });
  await expect(packRadio(main, "물유리")).toBeChecked();
  await expect(undo).toHaveCount(0);
  const brightness = main.getByText("화면 밝기", { exact: true });
  const top = (await brightness.boundingBox())!.y;

  // 살구는 물유리와 글자 크기가 같아, 자리가 달라지면 되돌리기가 민 것이다.
  await choosePack(main, "살구");
  await expectPack(page, "apricot");
  await expect(undo).toBeVisible();
  expect((await brightness.boundingBox())!.y).toBe(top);
  await expect(packRadio(main, "살구")).toBeChecked();
  await undo.click();
  await expectPack(page, DEFAULT_THEME_PACK);
  await expect(packRadio(main, "물유리")).toBeChecked();

  const saved = waitForPackSaved(page, "large-text");
  await choosePack(main, "큰 글자");
  expect((await saved).status()).toBe(204);
  expect(await firstHtml(page)).toContain('data-theme-pack="large-text"');
  await page.reload();
  await expectPack(page, "large-text");
  await expect(packRadio(main, "큰 글자")).toBeChecked();
});

test("저장하는 동안 다른 화면으로 떠나도 마지막에 고른 팩이 저장되고, 돌아오면 그 팩이 골라져 있다", async ({
  page,
}) => {
  const main = await openAppearance(page);
  const sent: string[] = [];
  let release = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(SAVE_PACK, async (route) => {
    sent.push(route.request().postDataJSON().themePack);
    if (sent.length === 1) await held;
    await route.continue();
  });

  await choosePack(main, "살구");
  await choosePack(main, "물유리");
  await choosePack(main, "큰 글자");
  // 투명도는 다른 쿠키라 팩의 저장이 늦어도 함께 남는다.
  const transparency = page.waitForResponse("**/api/appearance/transparency");
  await main.getByRole("switch", { name: "투명도 줄이기" }).click();
  await transparency;
  await page.getByRole("link", { name: "대화로" }).click();
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
  await expectPack(page, "large-text");

  const last = waitForPackSaved(page, "large-text");
  release();
  await last;
  expect(sent, "보내는 동안 고른 것은 마지막 하나만 보낸다").toEqual([
    "apricot",
    "large-text",
  ]);

  // 문서를 새로 열지 않고 화면만 옮겨 돌아온다.
  await page.goBack();
  await expect(packRadio(main, "큰 글자")).toBeChecked();
  const html = await firstHtml(page);
  expect(html).toContain('data-theme-pack="large-text"');
  expect(html).toContain('data-transparency="reduced"');
});

test("저장하지 못하면 앞의 팩으로 돌아가 알리고, 본 알림은 떠났다 돌아오면 없다", async ({
  page,
}) => {
  const main = await openAppearance(page);
  await page.route(SAVE_PACK, (route) => route.abort());
  await choosePack(main, "살구");
  await expect(main.getByRole("alert")).toHaveText(
    "저장하지 못해 앞의 모양으로 되돌렸어요.",
  );
  await expectPack(page, DEFAULT_THEME_PACK);
  await expect(packRadio(main, "물유리")).toBeChecked();
  await expect(main.getByRole("button", { name: "되돌리기" })).toHaveCount(0);

  // 문서를 새로 열지 않고 화면만 옮겨 돌아온다.
  await page.getByRole("link", { name: "대화로" }).click();
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
  await page.goBack();
  await expect(packRadio(main, "물유리")).toBeChecked();
  await expect(main.getByRole("alert")).toHaveCount(0);
});

test("투명도 줄이기를 켜면 새로 고쳐도 첫 HTML 부터 줄이고, 기기 설정으로 줄이고 있으면 알린다", async ({
  page,
}) => {
  const main = await openAppearance(page);
  const toggle = main.getByRole("switch", { name: "투명도 줄이기" });
  const byDevice = main.getByText("기기 설정으로 이미 줄이고 있어요.");
  const save = async () => {
    const saved = page.waitForResponse("**/api/appearance/transparency");
    await toggle.click();
    await saved;
  };
  await expect(toggle).not.toBeChecked();
  await expect(byDevice).toHaveCount(0);

  await save();
  await expect(page.locator("html")).toHaveAttribute(
    "data-transparency",
    "reduced",
  );
  expect(await firstHtml(page)).toContain('data-transparency="reduced"');
  await page.reload();
  await expect(toggle).toBeChecked();
  await save();
  expect(await firstHtml(page)).not.toContain("data-transparency");

  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Emulation.setEmulatedMedia", {
    features: [{ name: "prefers-reduced-transparency", value: "reduce" }],
  });
  await expect(byDevice).toBeVisible();
  await expect(toggle).not.toBeChecked();
});

test("어두운 화면의 미리보기는 팩마다 제 어두운 바탕이고, 비서 캐릭터의 색은 팩을 바꿔도 그대로다", async ({
  page,
}) => {
  await page.addInitScript(() => localStorage.setItem("theme", "dark"));
  const main = await openAppearance(page);
  await expect(page.locator("html")).toHaveClass(/\bdark\b/);
  const packs = await loadThemePacks();
  const jelly = () =>
    page
      .locator("html")
      .evaluate((html) =>
        ["--jelly-fill", "--agent-teal"].map((name) =>
          getComputedStyle(html).getPropertyValue(name).trim(),
        ),
      );
  const before = await jelly();
  for (const pack of packs) {
    const background = await main
      .locator(`[data-theme-pack="${pack.name}"]`)
      .evaluate((box) => getComputedStyle(box).backgroundColor);
    expect(parseRgb(background), `${pack.name} 미리보기의 바탕`).toEqual(
      parseRgb(pack.dark.background),
    );
    await choosePack(main, pack.label);
    await expectPack(page, pack.name);
    expect(await jelly(), `${pack.name} 의 캐릭터 색`).toEqual(before);
  }
});

test("로그인 화면은 이 기기에서 마지막으로 쓴 팩이고, 처음이거나 목록에 없는 팩이면 물유리다", async ({
  browser,
  baseURL,
}) => {
  const context = await browser.newContext({ baseURL });
  try {
    const page = await context.newPage();
    for (const [cookie, pack] of [
      [null, "water-glass"],
      ["apricot", "apricot"],
      ["gone-pack", "water-glass"],
    ] as const) {
      if (cookie)
        await context.addCookies([
          { name: "theme-pack", value: cookie, url: baseURL! },
        ]);
      expect(await firstHtml(page, "/signin")).toContain(
        `data-theme-pack="${pack}"`,
      );
    }
  } finally {
    await context.close();
  }
});

test("목록에 없는 팩과 꼴이 틀린 투명도는 저장하지 않는다", async ({
  page,
}) => {
  for (const [path, data] of [
    ["theme-pack", { themePack: "gone-pack" }],
    ["transparency", { reduced: "yes" }],
  ] as const) {
    const response = await page.request.put(`/api/appearance/${path}`, {
      data,
    });
    expect(response.status()).toBe(400);
    expect(response.headers()["set-cookie"]).toBeUndefined();
  }
});

test("휴대폰의 설정 목록은 면을 칠하지 않아 화면 바탕이 보이고, 넓은 화면의 옆 기둥은 칠한다 @both", async ({
  page,
}, testInfo) => {
  await page.goto("/settings");
  const background = await page
    .getByRole("navigation", { name: "설정 메뉴" })
    .evaluate((menu) => getComputedStyle(menu).backgroundColor);
  if (testInfo.project.name === "mobile")
    expect(background).toBe("rgba(0, 0, 0, 0)");
  else expect(background).not.toBe("rgba(0, 0, 0, 0)");
});
