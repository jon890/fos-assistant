import { expect, setSession, test } from "./fixtures.ts";
import { clickAndWaitForResponse, isolatedUser } from "./helpers.ts";
import { signInAsNewPerson } from "./new-person.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/** 관리자 「사용자」 화면의 오늘 금액과 하루 한도를 본다. 요구는 하루 한도 스펙의 REQ9 다. */

type PersonRow = {
  id: number;
  displayName: string;
  dailyQuota: {
    usedMicros: number;
    limitMicros: number;
    defaultLimit: boolean;
    unpricedCount: number;
  } | null;
};

const QUOTA_PATH = /\/api\/admin\/people\/\d+\/daily-quota$/;

/** 들어온 적 있는 새 사람을 만들고 관리자로 그 줄을 연다. 이름이 겹치지 않아 이름으로 줄을 찾는다. */
async function openJoinedPerson(page: Page, testInfo: TestInfo) {
  const name = `한도 ${Date.now().toString(36)}`;
  await signInAsNewPerson(page, testInfo, "quota", name);
  await setSession(page.context(), {
    email: TEST_EMAIL,
    name: "브라우저 테스트",
  });
  await page.goto("/admin/people");
  const row = page
    .getByRole("table", { name: "등록된 사용자" })
    .getByRole("row")
    .filter({ hasText: name });
  return { name, row };
}

async function readPerson(page: Page, name: string): Promise<PersonRow> {
  const response = await page.request.get("/api/admin/people");
  expect(response.ok()).toBeTruthy();
  const person = ((await response.json()) as PersonRow[]).find(
    (entry) => entry.displayName === name,
  );
  expect(person, "만든 사람이 목록에 없다").toBeDefined();
  return person!;
}

test("관리자가 하루 한도를 바꾸고 0달러로 두고 기본값으로 되돌린다", async ({
  page,
}, testInfo) => {
  const { name, row } = await openJoinedPerson(page, testInfo);
  const change = row.getByRole("button", { name: `${name} 하루 한도 변경` });
  const dialog = page.getByRole("dialog", { name: "하루 한도 변경" });
  const input = dialog.getByLabel("하루 한도(달러)");
  const reset = dialog.getByRole("button", { name: "기본값으로 되돌리기" });

  await test.step("처음에는 기본 한도이고 되돌리기와 미확인 줄이 없다", async () => {
    await expect(row.getByText("$0.00 / $50.00")).toBeVisible();
    await expect(row.getByText("금액 미확인")).toHaveCount(0);
    await change.click();
    await expect(input).toHaveValue("50");
    await expect(reset).toHaveCount(0);
  });

  await test.step("금액을 바꾸면 창이 닫히고 저장된다", async () => {
    await input.fill("12.5");
    await clickAndWaitForResponse(
      page,
      dialog.getByRole("button", { name: "저장" }),
      "PUT",
      QUOTA_PATH,
    );
    await expect(dialog).toHaveCount(0);
    await expect(row.getByText("$0.00 / $12.50")).toBeVisible();
    expect((await readPerson(page, name)).dailyQuota).toMatchObject({
      limitMicros: 12_500_000,
      defaultLimit: false,
    });
  });

  await test.step("0달러도 저장한다", async () => {
    await change.click();
    await expect(input).toHaveValue("12.5");
    await input.fill("0");
    await input.press("Enter");
    await expect(row.getByText("$0.00 / $0.00")).toBeVisible();
    expect((await readPerson(page, name)).dailyQuota).toMatchObject({
      limitMicros: 0,
      defaultLimit: false,
    });
  });

  await test.step("기본값으로 되돌린다", async () => {
    await change.click();
    await clickAndWaitForResponse(page, reset, "PUT", QUOTA_PATH);
    await expect(row.getByText("$0.00 / $50.00")).toBeVisible();
    expect((await readPerson(page, name)).dailyQuota).toMatchObject({
      limitMicros: 50_000_000,
      defaultLimit: true,
    });
  });
});

test("잘못 넣은 한도는 보내지 않고, 저장하지 못하면 넣은 값을 남긴다", async ({
  page,
}, testInfo) => {
  const { name, row } = await openJoinedPerson(page, testInfo);
  let requests = 0;
  let answer: "server-error" | "offline" = "server-error";
  await page.route(
    (url) => QUOTA_PATH.test(url.pathname),
    (route) => {
      requests += 1;
      return answer === "offline"
        ? route.abort()
        : route.fulfill({ status: 500, body: "" });
    },
  );
  await row.getByRole("button", { name: `${name} 하루 한도 변경` }).click();
  const dialog = page.getByRole("dialog", { name: "하루 한도 변경" });
  const input = dialog.getByLabel("하루 한도(달러)");
  const save = dialog.getByRole("button", { name: "저장" });

  for (const wrong of ["", "-1", "열", "1.234"]) {
    await test.step(`「${wrong}」 은 보내지 않는다`, async () => {
      await input.fill(wrong);
      await expect(dialog.getByRole("alert")).toHaveCount(0);
      await save.click();
      await expect(dialog.getByRole("alert")).toHaveText(
        "0 이상의 금액을 소수 둘째 자리까지 넣어 주세요.",
      );
      await expect(input).toHaveAttribute("aria-invalid", "true");
      expect(requests).toBe(0);
    });
  }

  for (const [failure, amount] of [
    ["server-error", "30"],
    ["offline", "31"],
  ] as const) {
    await test.step(`${failure} 이면 창과 넣은 값이 남는다`, async () => {
      answer = failure;
      await input.fill(amount);
      await expect(dialog.getByRole("alert")).toHaveCount(0);
      await save.click();
      await expect(dialog.getByRole("alert")).toHaveText(
        "한도를 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
      );
      await expect(input).toHaveValue(amount);
      await expect(save).toBeEnabled();
    });
  }

  await page.keyboard.press("Escape");
  await expect(dialog).toHaveCount(0);
  await expect(row.getByText("$0.00 / $50.00")).toBeVisible();
});

test("아직 가입하지 않은 사람의 줄에는 금액도 한도 변경도 없다", async ({
  page,
}, testInfo) => {
  const user = isolatedUser(testInfo, "quota-new");
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: user.email,
      displayName: "가입 전 사용자",
      hermesProfile: user.email.slice(0, user.email.indexOf("@")),
    },
  });
  expect(added.ok(), await added.text()).toBeTruthy();
  await page.goto("/admin/people");
  const row = page.getByRole("row").filter({ hasText: user.email });
  await expect(row).toHaveCount(1);
  await expect(row.getByText("$")).toHaveCount(0);
  await expect(row.getByRole("button", { name: /하루 한도 변경/ })).toHaveCount(
    0,
  );
});

test("오늘 금액과 확인하지 못한 수, 한도 변경 창이 화면 폭 안에 보인다 @both", async ({
  page,
}, testInfo) => {
  // 모바일 프로젝트보다 좁은 휴대폰 폭에서 본다
  if (testInfo.project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 740 });
  const { name, row } = await openJoinedPerson(page, testInfo);
  const person = await readPerson(page, name);
  // 금액이 있는 사람은 저장 응답을 바꿔 끼워 만든다. 첫 목록은 서버가 그려 가로챌 수 없다.
  await page.route(
    (url) => QUOTA_PATH.test(url.pathname),
    (route) =>
      route.fulfill({
        json: {
          ...person,
          dailyQuota: {
            usedMicros: 61_234_567,
            limitMicros: 60_000_000,
            defaultLimit: false,
            unpricedCount: 3,
          },
        },
      }),
  );
  const change = row.getByRole("button", { name: `${name} 하루 한도 변경` });
  // 표는 가로로도 스크롤한다. 줄까지 세로로만 내려도 금액과 단추가 보여야 한다
  await row.getByRole("rowheader").scrollIntoViewIfNeeded();
  await expect(change).toBeInViewport({ ratio: 1 });
  await change.click();
  const dialog = page.getByRole("dialog", { name: "하루 한도 변경" });
  await expect(dialog).toBeInViewport({ ratio: 1 });
  await dialog.getByLabel("하루 한도(달러)").fill("60");
  await dialog.getByRole("button", { name: "저장" }).click();
  await expect(row.getByText("$61.23 / $60.00")).toBeInViewport({ ratio: 1 });
  await expect(row.getByText("금액 미확인 3건")).toBeInViewport({ ratio: 1 });

  await change.click();
  await expect(
    dialog.getByRole("button", { name: "기본값으로 되돌리기" }),
  ).toBeInViewport({ ratio: 1 });
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBeTruthy();
});

test("관리자가 아닌 사용자는 하루 한도를 바꾸지 못한다 @both", async ({
  context,
  page,
}, testInfo) => {
  await setSession(context, isolatedUser(testInfo, "quota-member"));
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  const changed = await page.request.put("/api/admin/people/1/daily-quota", {
    data: { limitMicros: 1 },
  });
  expect(changed.status()).toBe(403);
});
