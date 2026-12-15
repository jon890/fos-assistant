import { randomUUID } from "node:crypto";
import { expect, setSession, test } from "./fixtures.ts";
import { seedNonRoomConversation } from "./helpers.ts";

test("설정에 지난 대화 링크가 없고 옛 설정 주소는 설정으로 이동한다", async ({
  page,
}) => {
  await page.goto("/settings/history");
  await expect(page).toHaveURL(/\/settings\/?$/);
  await expect(
    page.getByRole("link", { name: "지난 대화", exact: true }),
  ).toHaveCount(0);
  await expect(
    page.getByRole("link", { name: "지난 대화로", exact: true }),
  ).toHaveCount(0);
});

test("기본 대화가 아닌 주소와 없는 주소는 기본 대화로 이동한다", async ({
  page,
}) => {
  const archivedId = await seedNonRoomConversation("지난 대화 주소 검사");
  const checkId = await seedNonRoomConversation("점검 자리 주소 검사", {
    check: true,
  });
  await page.goto("/");
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible({
    timeout: 15_000,
  });
  const roomUrl = page.url();

  for (const id of [archivedId, checkId, randomUUID()]) {
    await page.goto(`/chat/${id}`);
    await expect(page).toHaveURL(roomUrl);
    await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible({
      timeout: 15_000,
    });
  }
});

test("다른 사용자의 대화 주소는 기본 화면으로 이동한다 @both", async ({
  page,
  context,
  isolatedMember,
}) => {
  const foreignId = await seedNonRoomConversation(
    "다른 사용자에게 보이지 않는 대화",
  );
  await setSession(context, isolatedMember);
  const response = await page.request.get(
    `/api/chat/conversations/${foreignId}`,
  );
  expect(response.status()).toBe(404);

  await page.goto(`/chat/${foreignId}`);
  await expect(page).toHaveURL(/\/$/, { timeout: 15_000 });
});
