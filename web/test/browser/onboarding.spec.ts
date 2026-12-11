import type {
  BrowserContext,
  Page,
} from "../../node_modules/@playwright/test/index.js";
import {
  expect,
  setSession,
  test,
  waitForStreamedContentAfterLoad,
} from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";

// 사용자 프로필 온보딩: 첫 접속에 창이 뜨고, 중간에 닫으면 다음 접속에 한 번만 다시 뜨며, 그 뒤에는 대화 화면 위 띠로만 이어 한다
// (docs/features/memory/user-profile/spec.md 의 REQ2, DECISION16, DECISION18, DECISION24, design.md 의 「온보딩 진행」).
// 실제 Control Plane 을 쓴다. 기억이 없는 새 사용자는 첫 접속에서 프로필이 켜진다. 「접속」 은 새 탭이고 같은 탭의 새로 고침은 세지 않는다.

test.use({ realOnboarding: true });

const dialog = (page: Page) => page.getByTestId("onboarding-dialog");
const banner = (page: Page) =>
  page.getByRole("button", { name: "프로필 채우기 이어 하기" });

/** 새 탭을 열어 기본 대화로 들어간다. 새 탭은 `sessionStorage` 가 비어 접속으로 센다. 접속 응답까지 기다린다. */
async function visitInNewTab(context: BrowserContext): Promise<Page> {
  const page = await context.newPage();
  waitForStreamedContentAfterLoad(page);
  const visited = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname === "/api/me/onboarding/visit",
  );
  await page.goto("/");
  expect((await visited).ok()).toBe(true);
  return page;
}

async function closeDialog(page: Page) {
  const read = page.waitForResponse(
    (response) => new URL(response.url()).pathname === "/api/me/onboarding",
  );
  await dialog(page)
    .getByRole("button", { name: "프로필 채우기 닫기" })
    .click();
  await expect(dialog(page)).toHaveCount(0);
  await read;
}

async function finishStep(page: Page, name: string) {
  await clickAndWaitForResponse(
    page,
    dialog(page).getByRole("button", { name, exact: true }),
    "POST",
    /^\/api\/me\/onboarding\/steps\/\w+$/,
  );
}

test("첫 접속에 창이 뜨고, 닫으면 다음 접속에 남은 단계부터 한 번 더 뜨며, 그 뒤에는 띠로만 이어 한다", async ({
  context,
  isolatedMember,
}) => {
  await setSession(context, isolatedMember);

  const first = await visitInNewTab(context);
  await expect(
    dialog(first).getByRole("heading", { name: "어떻게 불러드릴까요?" }),
  ).toBeVisible();
  const footer = dialog(first).locator('[data-slot="dialog-footer"]');
  await expect(dialog(first)).toHaveCSS("border-bottom-left-radius", "14px");
  await expect(footer).toHaveCSS("border-bottom-left-radius", "14px");
  await expect(footer).toHaveCSS("border-bottom-right-radius", "14px");
  await dialog(first).getByLabel("부를 이름").fill("지수");
  await finishStep(first, "저장하고 다음");
  await expect(
    dialog(first).getByRole("heading", { name: "어떤 말투가 편하세요?" }),
  ).toBeVisible();
  await closeDialog(first);

  // 같은 탭의 새로 고침은 접속으로 세지 않는다. 접속 API 를 부르지 않고 창도 띄우지 않는다.
  let visits = 0;
  first.on("request", (request) => {
    if (new URL(request.url()).pathname === "/api/me/onboarding/visit")
      visits += 1;
  });
  const reread = first.waitForResponse(
    (response) => new URL(response.url()).pathname === "/api/me/onboarding",
  );
  await first.reload();
  await reread;
  await expect(dialog(first)).toHaveCount(0);
  expect(visits).toBe(0);
  await first.close();

  // 두 번째 접속은 호칭 다음 단계부터 한 번 더 띄운다.
  const second = await visitInNewTab(context);
  await expect(
    dialog(second).getByRole("heading", { name: "어떤 말투가 편하세요?" }),
  ).toBeVisible();
  await closeDialog(second);
  await second.close();

  // 세 번째 접속은 띄우지 않고 대화 화면 위 띠만 보인다. 누르면 남은 단계부터 이어 한다.
  const third = await visitInNewTab(context);
  await expect(banner(third)).toBeVisible();
  await expect(dialog(third)).toHaveCount(0);
  await banner(third).click();
  await expect(
    dialog(third).getByRole("heading", { name: "어떤 말투가 편하세요?" }),
  ).toBeVisible();
  for (const question of [
    "어떤 말투가 편하세요?",
    "어디에 사세요?",
    "생일과 기념일을 알려 주시겠어요?",
    "어떤 일을 하세요?",
  ]) {
    await expect(
      dialog(third).getByRole("heading", { name: question }),
    ).toBeVisible();
    await finishStep(third, "건너뛰기");
  }
  await expect(dialog(third)).toHaveCount(0);
  await expect(banner(third)).toHaveCount(0);
  await third.close();

  // 모두 끝내거나 건너뛴 사용자에게는 창도 띠도 없다.
  const fourth = await visitInNewTab(context);
  await expect(dialog(fourth)).toHaveCount(0);
  await expect(banner(fourth)).toHaveCount(0);
  await fourth.close();
});

test("대화나 설정으로 이미 정한 호칭은 호칭 단계에 채워져 있고 그대로 넘긴다", async ({
  context,
  isolatedMember,
  page,
}) => {
  await setSession(context, isolatedMember);
  // 서버 API 로 프로필을 켜고 호칭을 정한다. 대화의 user_profile_update 와 같은 저장이다.
  expect((await page.request.post("/api/me/onboarding/visit")).ok()).toBe(true);
  expect(
    (
      await page.request.patch("/api/me/profile", { data: { name: "지수" } })
    ).ok(),
  ).toBe(true);

  const tab = await visitInNewTab(context);
  await expect(
    dialog(tab).getByRole("heading", { name: "어떻게 불러드릴까요?" }),
  ).toBeVisible();
  await expect(dialog(tab).getByLabel("부를 이름")).toHaveValue("지수");
  await finishStep(tab, "다음");
  await expect(
    dialog(tab).getByRole("heading", { name: "어떤 말투가 편하세요?" }),
  ).toBeVisible();
  await tab.close();
});

test("처음 나누기가 끝나지 않은 사용자에게는 창도 띠도 보이지 않는다", async ({
  context,
  isolatedMember,
  page,
}) => {
  await setSession(context, isolatedMember);
  // 첫 접속 전에 기억이 있으면 처음 나누기를 기다려 프로필이 꺼진 채다. 테스트 서버는 하루 정리 실행기가 꺼져 있다.
  const memory = await page.request.post("/api/memories", {
    data: {
      scope: "USER",
      title: "매운 음식",
      content: "나는 매운 음식을 못 먹어",
      alwaysInject: false,
    },
  });
  expect(memory.ok()).toBe(true);

  const tab = await context.newPage();
  waitForStreamedContentAfterLoad(tab);
  const visited = tab.waitForResponse(
    (response) =>
      new URL(response.url()).pathname === "/api/me/onboarding/visit",
  );
  await tab.goto("/");
  expect(await (await visited).json()).toMatchObject({
    active: false,
    autoOpen: false,
    banner: false,
  });
  await expect(dialog(tab)).toHaveCount(0);
  await expect(banner(tab)).toHaveCount(0);
  await tab.close();
});
