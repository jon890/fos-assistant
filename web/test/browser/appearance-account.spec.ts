import type {
  Browser,
  BrowserContext,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import { DEFAULT_THEME_PACK } from "../../src/themes/default-theme-pack.ts";
import {
  ALIGN_PACK,
  choosePack,
  expectPack,
  firstHtml,
  PACK_SAVE_FAILED,
  packRadio,
  SAVE_PACK,
  waitForPackSaved,
} from "./appearance-page.ts";
import {
  expect,
  hideOnboarding,
  setSession,
  test as base,
  waitForStreamedContentAfterLoad,
} from "./fixtures.ts";
import {
  isolatedUser,
  openAppearance,
  saveAccountThemePack,
} from "./helpers.ts";
import { WEB_BASE_URL } from "./settings.ts";

// 고른 팩이 계정에 남아 다른 기기에서도 보이는지 본다
// (docs/features/platform/ui-redesign/spec.md 의 REQ5, design.md 의 "첫 화면" 과 "실패와 일관성").

const PHONE = { width: 360, height: 780 };
const PC = { width: 1280, height: 900 };

type User = { email: string; name: string };
type Device = { page: Page; context: BrowserContext };

/** 쿠키를 따로 갖는 새 기기다. 폭을 직접 정하므로 어느 프로젝트에서나 같다. */
async function openDevice(
  browser: Browser,
  viewport: { width: number; height: number },
): Promise<Device> {
  const context = await browser.newContext({
    baseURL: WEB_BASE_URL,
    viewport,
    reducedMotion: "reduce",
  });
  await hideOnboarding(context);
  const page = await context.newPage();
  waitForStreamedContentAfterLoad(page);
  return { page, context };
}

const test = base.extend<{ phone: Device; pc: Device }>({
  phone: async ({ browser }, use) => {
    const device = await openDevice(browser, PHONE);
    await use(device);
    await device.context.close();
  },
  pc: async ({ browser }, use) => {
    const device = await openDevice(browser, PC);
    await use(device);
    await device.context.close();
  },
});

function signIn({ context }: Device, user: User) {
  return setSession(context, user);
}

/** 계정에 저장하기 전에 이 기기에서만 고른 팩을 남긴다. */
function leaveDevicePack({ context }: Device, name: string) {
  return context.addCookies([
    { name: "theme-pack", value: name, url: WEB_BASE_URL },
  ]);
}

async function packCookie({ context }: Device) {
  return (await context.cookies()).find(({ name }) => name === "theme-pack")
    ?.value;
}

async function accountPack({ page }: Device) {
  const me = await page.request.get("/api/me");
  expect(me.ok()).toBeTruthy();
  return ((await me.json()) as { themePack: string | null }).themePack;
}

/** 화면을 열고 쿠키를 맞추는 요청이 끝날 때까지 기다린다. */
async function openAndAlign({ page }: Device) {
  const aligned = page.waitForResponse(ALIGN_PACK);
  const main = await openAppearance(page);
  expect((await aligned).status()).toBe(200);
  return main;
}

function countAligns(page: Page) {
  let count = 0;
  page.on("request", (request) => {
    if (request.url().endsWith("/theme-pack/align")) count += 1;
  });
  return () => count;
}

/** 요청을 붙잡아 두었다가 푼다. */
async function hold(page: Page, url: string) {
  let release = () => {};
  const released = new Promise<void>((resolve) => {
    release = resolve;
  });
  let arrive = () => {};
  const arrived = new Promise<void>((resolve) => {
    arrive = resolve;
  });
  await page.route(url, async (route) => {
    arrive();
    await released;
    await route.continue();
  });
  return { arrived, release };
}

test("휴대폰에서 고른 팩이 새로 연 PC 의 첫 HTML 부터 보이고, 다른 가족의 화면은 그대로다", async ({
  phone,
  pc,
  isolatedMember,
}, testInfo) => {
  await signIn(phone, isolatedMember);
  await signIn(pc, isolatedMember);
  const phoneMain = await openAppearance(phone.page);
  const saved = waitForPackSaved(phone.page, "apricot");
  await choosePack(phoneMain, "살구");
  expect((await saved).status()).toBe(204);

  expect(await firstHtml(pc.page)).toContain('data-theme-pack="apricot"');
  const pcMain = await openAndAlign(pc);
  await expect(packRadio(pcMain, "살구")).toBeChecked();
  await expectPack(pc.page, "apricot");
  expect(await packCookie(pc)).toBe("apricot.account");

  // 쿠키를 맞춘 뒤에는 다시 부르지 않는다.
  const aligns = countAligns(pc.page);
  await pc.page.reload();
  await expect(packRadio(pcMain, "살구")).toBeChecked();
  expect(aligns()).toBe(0);

  await signIn(pc, isolatedUser(testInfo, "family"));
  expect(await firstHtml(pc.page)).toContain(
    `data-theme-pack="${DEFAULT_THEME_PACK}"`,
  );
});

test("고른 적이 없으면 물유리이고, 쿠키도 요청도 만들지 않는다", async ({
  pc,
  isolatedMember,
}) => {
  await signIn(pc, isolatedMember);
  const aligns = countAligns(pc.page);
  expect(await firstHtml(pc.page)).toContain(
    `data-theme-pack="${DEFAULT_THEME_PACK}"`,
  );
  await expect(
    packRadio(await openAppearance(pc.page), "물유리"),
  ).toBeChecked();
  expect(aligns()).toBe(0);
  expect(await packCookie(pc)).toBeUndefined();
  expect(await accountPack(pc)).toBeNull();
});

test("두 기기에서만 고른 팩을 함께 옮기면 먼저 저장한 팩이 남고, 늦은 기기도 그 팩으로 바뀐다", async ({
  phone,
  pc,
  isolatedMember,
}) => {
  await signIn(phone, isolatedMember);
  await signIn(pc, isolatedMember);
  await leaveDevicePack(phone, "apricot");
  await leaveDevicePack(pc, "large-text");

  // PC 가 빈 계정을 읽고 화면을 띄운 뒤, 맞추기 전에 휴대폰이 먼저 옮긴다.
  const held = await hold(pc.page, ALIGN_PACK);
  const pcMain = await openAppearance(pc.page);
  await held.arrived;
  await expectPack(pc.page, "large-text");
  await expect(packRadio(await openAndAlign(phone), "살구")).toBeChecked();
  expect(await accountPack(phone)).toBe("apricot");

  held.release();
  await expectPack(pc.page, "apricot");
  await expect(packRadio(pcMain, "살구")).toBeChecked();
  await expect(pcMain.getByRole("alert")).toHaveCount(0);
  expect(await accountPack(pc)).toBe("apricot");
  expect(await packCookie(pc)).toBe("apricot.account");
});

test("가족이 함께 쓰는 기기에서 앞 사람의 팩은 고른 적이 없는 사람에게 보이지도 옮겨지지도 않는다", async ({
  pc,
  isolatedMember,
}, testInfo) => {
  await signIn(pc, isolatedMember);
  const main = await openAppearance(pc.page);
  const saved = waitForPackSaved(pc.page, "apricot");
  await choosePack(main, "살구");
  await saved;

  await signIn(pc, isolatedUser(testInfo, "family"));
  expect(await firstHtml(pc.page)).toContain(
    `data-theme-pack="${DEFAULT_THEME_PACK}"`,
  );
  await openAndAlign(pc);
  expect(await accountPack(pc)).toBeNull();
  await pc.context.clearCookies({ name: "authjs.session-token" });
  expect(await firstHtml(pc.page, "/signin")).toContain(
    `data-theme-pack="${DEFAULT_THEME_PACK}"`,
  );

  await signIn(pc, isolatedMember);
  expect(await firstHtml(pc.page)).toContain('data-theme-pack="apricot"');
});

test("계정의 팩이 목록에서 사라졌으면 물유리로 보이고, 계정의 값은 지우지 않는다", async ({
  pc,
  isolatedMember,
}) => {
  await signIn(pc, isolatedMember);
  expect(await accountPack(pc)).toBeNull();
  await saveAccountThemePack(isolatedMember.email, "gone-pack");
  await leaveDevicePack(pc, "apricot");
  expect(await firstHtml(pc.page)).toContain(
    `data-theme-pack="${DEFAULT_THEME_PACK}"`,
  );
  await expect(packRadio(await openAndAlign(pc), "물유리")).toBeChecked();
  expect(await packCookie(pc)).toBe(`${DEFAULT_THEME_PACK}.account`);
  expect(await accountPack(pc)).toBe("gone-pack");
});

for (const { width, height } of [PHONE, PC]) {
  test(`저장이 거절되거나 응답이 없으면 계정의 값에 맞추고, 알림이 ${width}px 폭에 들어간다`, async ({
    page,
    context,
    isolatedMember,
  }) => {
    await page.setViewportSize({ width, height });
    await setSession(context, isolatedMember);
    const main = await openAppearance(page);
    const alert = main.getByRole("alert");

    await test.step("거절되면 앞의 팩으로 돌아가 알린다", async () => {
      await page.route(SAVE_PACK, (route) =>
        route.fulfill({ status: 409, json: { code: "SERVICE_UPDATING" } }),
      );
      await choosePack(main, "살구");
      await expect(alert).toHaveText(PACK_SAVE_FAILED);
      await expectPack(page, DEFAULT_THEME_PACK);
      const box = (await alert.boundingBox())!;
      expect(box.x).toBeGreaterThanOrEqual(0);
      expect(box.x + box.width).toBeLessThanOrEqual(width);
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth),
      ).toBeLessThanOrEqual(width);
      await page.unroute(SAVE_PACK);
    });

    await test.step("응답만 끊겼고 저장됐으면 고른 팩을 그대로 둔다", async () => {
      await page.route(SAVE_PACK, async (route) => {
        await route.fetch();
        await route.abort();
      });
      const read = page.waitForResponse("**/api/me");
      await choosePack(main, "살구");
      await read;
      await expect(packRadio(main, "살구")).toBeChecked();
      await expect(alert).toHaveCount(0);
      await expect(
        main.getByRole("button", { name: "되돌리기" }),
      ).toBeVisible();
      await page.unroute(SAVE_PACK);
    });

    await test.step("서버가 답하지 못했고 다른 기기가 바꿔 두었으면 그 팩으로 맞춘다", async () => {
      await saveAccountThemePack(isolatedMember.email, "large-text");
      await page.route(SAVE_PACK, (route) =>
        route.fulfill({ status: 502, json: { code: "INTERNAL_ERROR" } }),
      );
      await choosePack(main, "물유리");
      await expect(alert).toHaveText(PACK_SAVE_FAILED);
      await expectPack(page, "large-text");
      await expect(packRadio(main, "큰 글자")).toBeChecked();
    });

    await test.step("계정도 읽지 못하면 확인된 팩으로 돌아간다", async () => {
      await page.route("**/api/me", (route) => route.abort());
      await choosePack(main, "살구");
      await expect(alert).toHaveText(PACK_SAVE_FAILED);
      await expectPack(page, "large-text");
    });
  });
}

test("두 기기에서 거의 함께 고르면 나중에 저장한 팩이 남고, 열려 있던 화면은 다시 열 때 바뀐다", async ({
  phone,
  pc,
  isolatedMember,
}) => {
  await signIn(phone, isolatedMember);
  await signIn(pc, isolatedMember);
  const phoneMain = await openAppearance(phone.page);
  const pcMain = await openAppearance(pc.page);
  // 휴대폰에서 먼저 골랐지만 요청이 늦게 닿는다.
  const held = await hold(phone.page, SAVE_PACK);
  await choosePack(phoneMain, "살구");
  await held.arrived;
  const pcSaved = waitForPackSaved(pc.page, "large-text");
  await choosePack(pcMain, "큰 글자");
  expect((await pcSaved).status()).toBe(204);
  const phoneSaved = waitForPackSaved(phone.page, "apricot");
  held.release();
  expect((await phoneSaved).status()).toBe(204);

  expect(await accountPack(pc)).toBe("apricot");
  await expectPack(pc.page, "large-text");
  await pc.page.reload();
  await expectPack(pc.page, "apricot");
});

test("쿠키를 맞추는 동안 고르면 맞추기가 끝난 뒤 고른 팩이 저장된다", async ({
  pc,
  isolatedMember,
}) => {
  await signIn(pc, isolatedMember);
  await leaveDevicePack(pc, "apricot");
  const held = await hold(pc.page, ALIGN_PACK);
  const main = await openAppearance(pc.page);
  await held.arrived;
  await choosePack(main, "큰 글자");
  await expectPack(pc.page, "large-text");
  const saved = waitForPackSaved(pc.page, "large-text");
  held.release();
  expect((await saved).status()).toBe(204);
  await expect(packRadio(main, "큰 글자")).toBeChecked();
  expect(await accountPack(pc)).toBe("large-text");
  expect(await packCookie(pc)).toBe("large-text.account");
});

test("쿠키를 맞추지 못하면 화면을 그대로 두고 알리지 않으며, 다음에 열 때 다시 한다", async ({
  pc,
  isolatedMember,
}) => {
  await signIn(pc, isolatedMember);
  await leaveDevicePack(pc, "apricot");
  await pc.page.route(ALIGN_PACK, (route) =>
    route.fulfill({ status: 502, json: { code: "INTERNAL_ERROR" } }),
  );
  const failed = pc.page.waitForResponse(ALIGN_PACK);
  const main = await openAppearance(pc.page);
  await failed;
  await expect(packRadio(main, "살구")).toBeChecked();
  await expect(main.getByRole("alert")).toHaveCount(0);
  expect(await accountPack(pc)).toBeNull();

  await pc.page.unroute(ALIGN_PACK);
  await openAndAlign(pc);
  expect(await accountPack(pc)).toBe("apricot");
});

test("로그인하지 않았거나 다른 사이트에서 온 요청은 계정도 쿠키도 바꾸지 않는다 @both", async ({
  page,
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);
  const crossed = await page.request.post("/api/appearance/theme-pack/align", {
    headers: { Origin: "https://example.com" },
  });
  expect(crossed.status()).toBe(403);
  await context.clearCookies();
  const refused = [
    await page.request.put("/api/appearance/theme-pack", {
      data: { themePack: "apricot" },
    }),
    await page.request.post("/api/appearance/theme-pack/align"),
  ];
  for (const response of refused) expect(response.status()).toBe(401);
  for (const response of [crossed, ...refused])
    expect(response.headers()["set-cookie"] ?? "").not.toContain("theme-pack");
});
