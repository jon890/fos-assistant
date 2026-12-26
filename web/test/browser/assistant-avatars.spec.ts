import type { Page } from "../../node_modules/@playwright/test/index.js";
import { loadAvatarPacks } from "../../scripts/generate-avatar-packs.mts";
import { DEFAULT_AVATAR_PACK } from "../../src/avatars/default-avatar-pack.ts";
import { expect, HOME_URL, test } from "./fixtures.ts";
import { openAppearance, saveAccountAvatarPack } from "./helpers.ts";
import { signInAsNewPerson } from "./new-person.ts";

// 고른 비서 모습이 계정에 남아 모든 자리에 보이는지 본다(docs/features/chat/assistant-avatars/README.md).
// 팩마다의 그림은 avatar-packs.spec.ts 가 서버 없이 본다.

const SAVE = "/api/appearance/avatar-pack";

// 고른 모습은 계정에 남으므로 검사마다 기본 비서가 있는 새 사용자로 들어온다.
test.beforeEach(async ({ page }, testInfo) => {
  await signInAsNewPerson(page, testInfo, "pack", "모습 고르는 사람");
});

/** 화면에 그린 모든 캐릭터가 이 팩인지 본다. */
async function expectAvatars(page: Page, name: string) {
  const figures = page.locator("svg.avatar-figure");
  await expect(figures.first()).toBeVisible();
  const packs = await figures.evaluateAll((all) =>
    all.map((figure) => figure.getAttribute("data-avatar-pack")),
  );
  expect(new Set(packs)).toEqual(new Set([name]));
}

async function account(page: Page) {
  const me = await page.request.get("/api/me");
  expect(me.ok()).toBeTruthy();
  return (await me.json()) as { email: string; avatarPack: string | null };
}

test("고른 적이 없거나 계정의 팩이 목록에서 사라졌으면 기본 팩으로 그리고, 계정의 값은 지우지 않는다", async ({
  page,
}) => {
  const { email, avatarPack } = await account(page);
  expect(avatarPack).toBeNull();
  await page.goto("/");
  await expectAvatars(page, DEFAULT_AVATAR_PACK);

  await saveAccountAvatarPack(email, "gone-pack");
  await page.reload();
  await expectAvatars(page, DEFAULT_AVATAR_PACK);
  expect((await account(page)).avatarPack).toBe("gone-pack");
});

test("화면 모양에서 누른 팩은 바로 계정에 저장돼 새로 연 화면마다 그 팩으로 그리고, 목록에 없는 팩은 저장하지 않는다", async ({
  page,
}) => {
  // 팩마다의 저장과 그림은 test/node 의 avatar-save, avatar-shown 이 모두 본다. 여기서는 기본이 아닌 팩 하나로 본다.
  const { name, label } = (await loadAvatarPacks()).find(
    (pack) => pack.name !== DEFAULT_AVATAR_PACK,
  )!;
  const main = await openAppearance(page);
  const group = main.getByRole("group", { name: "비서 모습" });
  const radio = group.getByRole("radio", { name: label, exact: true });
  await expect(radio).not.toBeChecked();
  const saved = page.waitForResponse(
    (response) =>
      response.url().endsWith(SAVE) &&
      response.request().postDataJSON().avatarPack === name,
  );
  await group.locator("label", { hasText: label }).click();
  await expect(radio).toBeChecked();
  expect((await saved).status()).toBe(204);
  await page.reload();
  await expect(radio).toBeChecked();

  // 화면 안에서 옮겨도, 새로 열어도 그 팩이다.
  await page.getByRole("link", { name: "대화로" }).click();
  await expect(page).toHaveURL(HOME_URL);
  await expectAvatars(page, name);
  await page.goto("/agents");
  await expectAvatars(page, name);

  const refused = await page.request.put(SAVE, {
    data: { avatarPack: "gone-pack" },
  });
  expect(refused.status()).toBe(400);
  expect((await account(page)).avatarPack).toBe(name);
});
