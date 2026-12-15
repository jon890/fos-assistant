import { expect, setSession, test } from "./fixtures.ts";
import { isolatedUser } from "./helpers.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  BrowserContext,
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };

/** 한 번 인증한 사람을 끄고 그 사람의 세션을 넣는다. */
async function revokedPerson(
  context: BrowserContext,
  page: Page,
  testInfo: TestInfo,
): Promise<void> {
  const person = isolatedUser(testInfo, "revoked");
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: person.email,
      displayName: person.name,
      hermesProfile: person.email.split("@")[0],
    },
  });
  expect(
    added.ok(),
    `사람을 미리 더하지 못했다: ${added.status()} ${await added.text()}`,
  ).toBeTruthy();
  const { id } = (await added.json()) as { id: number };

  // 화면을 열지 않고 사용자를 등록해 알림 요청이 세션을 먼저 지우지 않게 한다.
  await setSession(context, person);
  const active = await page.request.get("/api/me");
  expect(active.ok()).toBeTruthy();

  await setSession(context, ADMIN);
  const disabled = await page.request.patch(`/api/admin/people/${id}`, {
    data: { enabled: false },
  });
  expect(
    disabled.ok(),
    `사람을 끄지 못했다: ${disabled.status()} ${await disabled.text()}`,
  ).toBeTruthy();

  await setSession(context, person);
}

/** 세션 쿠키의 이름들이다. 쿠키가 나뉘어 저장돼도 이름에 `session-token` 이 든다. */
async function sessionCookieNames(context: BrowserContext): Promise<string[]> {
  const cookies = await context.cookies();
  return cookies
    .filter((cookie) => cookie.name.includes("session-token"))
    .map((cookie) => cookie.name);
}

test("꺼진 사용자가 화면을 열면 로그인 화면으로 간다 @both", async ({
  context,
  page,
}, testInfo) => {
  await revokedPerson(context, page, testInfo);

  await page.goto("/agents");

  await expect(page).toHaveURL(/\/signin$/);
  expect(await sessionCookieNames(context)).toEqual([]);
});

test("꺼진 사용자의 API 요청은 401 이고 세션이 지워진다 @both", async ({
  context,
  page,
}, testInfo) => {
  await revokedPerson(context, page, testInfo);

  const response = await page.request.get("/api/me");

  // 화면을 열기 전에 먼저 본다. 뒤에 보면 API 라우트가 쿠키를 지우지 못해도 화면 쪽 경로가 대신 지워 통과한다.
  expect(await sessionCookieNames(context)).toEqual([]);
  expect(response.status()).toBe(401);
  expect(await response.json()).toMatchObject({ code: "ACCESS_REVOKED" });

  await page.goto("/new");
  await expect(page).toHaveURL(/\/signin$/);
});

test("켜져 있는 사용자는 /signout/revoked 를 열어도 로그아웃되지 않는다 @both", async ({
  context,
  page,
}) => {
  await page.goto("/signout/revoked");

  // `/` 는 대화방을 연다. 기본 비서가 없는 사용자는 새 대화 화면으로 간다.
  await expect(page).toHaveURL(/\/(new|chat\/[0-9a-f-]+)$/);
  await expect(page).not.toHaveURL(/\/signin$/);
  expect(await sessionCookieNames(context)).not.toEqual([]);
});
