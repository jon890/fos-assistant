import { expect, test } from "./fixtures.ts";
import { fixBrowserTime } from "./helpers.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

// 설정 「AI 구독」 이 토큰을 넣고 지운다(docs/features/admin/claude-subscription/spec.md 의 REQ2, REQ3).
// `/api/ai-subscriptions` 는 route 로 대역한다. 형식 검사, 암호화와 저장은 Control Plane 통합 테스트(AiSubscriptionTest)가 본다.

type Row = {
  provider: string;
  name: string | null;
  offered: boolean;
  howTo: string | null;
  notices: string[];
  credential: { prefix: string | null; savedAt: string; state: string } | null;
};

const OFFERED: Row = {
  provider: "personal-sub",
  name: "개인 구독",
  offered: true,
  howTo: "자기 PC 에서 토큰을 만들어 붙여 넣어 주세요.",
  notices: ["초과 사용을 꺼 두세요."],
  credential: null,
};

const CREDENTIAL = {
  prefix: "good",
  savedAt: "2026-12-02T01:00:00Z",
  state: "ACTIVE",
};

const GUIDE = "자기 PC 에서 토큰을 만들어 붙여 넣어 주세요.";
const NOTICE = "초과 사용을 꺼 두세요.";

async function fakeSubscriptions(
  page: Page,
  initial: Row[],
  onSave: (value: string) => { status: number; json: unknown },
  /** 답하는 중인 에이전트가 있어 지운 뒤에도 항목이 「지우는 중」 으로 남는다 */
  removalPending = false,
) {
  let rows = initial;
  const saved: string[] = [];
  const removed: string[] = [];
  await page.route("**/api/ai-subscriptions", async (route: Route) => {
    await route.fulfill({ json: rows });
  });
  await page.route("**/api/ai-subscriptions/*", async (route: Route) => {
    const provider =
      new URL(route.request().url()).pathname.split("/").at(-1) ?? "";
    if (route.request().method() === "DELETE") {
      removed.push(provider);
      rows = rows.flatMap((row) =>
        row.provider !== provider
          ? [row]
          : removalPending
            ? [{ ...row, credential: { ...CREDENTIAL, state: "REMOVING" } }]
            : row.offered
              ? [{ ...row, credential: null }]
              : [],
      );
      await route.fulfill({ status: 204, body: "" });
      return;
    }
    const { value } = route.request().postDataJSON() as { value: string };
    saved.push(value);
    const answer = onSave(value);
    if (answer.status === 200)
      rows = rows.map((row) =>
        row.provider === provider ? (answer.json as Row) : row,
      );
    await route.fulfill({ status: answer.status, json: answer.json });
  });
  return { saved, removed };
}

test("AI 구독은 카드를 펼쳐 토큰을 넣고 끊으며 넣을 수 없거나 실패한 까닭을 알린다 @both", async ({
  page,
}, testInfo) => {
  await fixBrowserTime(page, new Date("2026-12-28T03:00:00Z"));

  await test.step("연결 전에는 「연결」 을 눌러야 토큰 칸과 안내가 보이고, 틀린 값은 칸 아래에 알리며, 맞는 값을 넣으면 카드가 접히고 연결됨이 된다", async () => {
    const calls = await fakeSubscriptions(page, [OFFERED], (value) =>
      value === "good-token-value-0001"
        ? { status: 200, json: { ...OFFERED, credential: CREDENTIAL } }
        : {
            status: 400,
            json: { code: "SUBSCRIPTION_TOKEN_FORMAT", message: "x" },
          },
    );

    await page.goto("/settings/ai-subscription");
    const card = page.getByRole("region", { name: "개인 구독" });
    const status = card.getByTestId("ai-subscription-status");
    await expect(status).toHaveText("연결하지 않음");
    await expect(
      page.getByText(
        /오늘 공용 사용량을 다 쓰면 고르지 않아도 내일 0시까지 내 구독으로 이어 가요/,
      ),
      "토큰을 넣기 전에 안다",
    ).toBeVisible();
    await expect(card.getByLabel("토큰")).toHaveCount(0);

    await card.getByRole("button", { name: "연결", exact: true }).click();
    await expect(card.getByText(NOTICE)).toBeVisible();
    await expect(card.getByText(GUIDE)).toHaveCount(0);
    await card.getByRole("button", { name: "토큰 만드는 방법" }).click();
    await expect(card.getByText(GUIDE)).toBeVisible();

    const input = card.getByLabel("토큰", { exact: true });
    await input.fill("wrong");
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card.getByText(/토큰 형식이 맞지 않아요/)).toBeVisible();
    await expect(input).toHaveAttribute("aria-invalid", "true");

    await input.fill("good-token-value-0001");
    await card.getByRole("button", { name: "저장" }).click();
    await expect(status).toHaveText("연결됨, 12월 2일에 넣음");
    await expect(input).toHaveCount(0);
    const manage = card.getByRole("button", { name: "관리" });
    await expect(manage).toBeFocused();
    await expect(
      page.getByText(/입력창의 더하기 메뉴에 있는 「모델」 에서 고르면/),
    ).toBeVisible();
    expect(calls.saved).toEqual(["wrong", "good-token-value-0001"]);

    await manage.click();
    await expect(card.getByLabel("새 토큰으로 바꾸기")).toHaveValue("");
    await expect(card.getByText("good…")).toBeVisible();
    await expect(card.getByText(NOTICE)).toHaveCount(0);
    await card.getByRole("button", { name: "토큰 만드는 방법" }).click();
    await expect(card.getByText(GUIDE)).toBeVisible();
    await expect(card.getByText(NOTICE)).toBeVisible();
  });

  await test.step("다시 넣어야 하는 구독은 「다시 연결」 로 토큰 칸을 열고, 지우는 중인 구독은 지우는 중이라고 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeSubscriptions(
      page,
      [
        { ...OFFERED, credential: { ...CREDENTIAL, state: "REJECTED" } },
        {
          ...OFFERED,
          provider: "other-sub",
          name: "다른 구독",
          credential: { ...CREDENTIAL, state: "REMOVING" },
        },
      ],
      () => ({ status: 409, json: {} }),
    );

    await page.goto("/settings/ai-subscription");
    const rejected = page.getByRole("region", { name: "개인 구독" });
    await expect(rejected.getByTestId("ai-subscription-status")).toHaveText(
      "다시 넣어 주세요, 12월 2일에 넣음",
    );
    await rejected.getByRole("button", { name: "다시 연결" }).click();
    await expect(rejected.getByLabel("새 토큰으로 바꾸기")).toBeVisible();
    await expect(
      page
        .getByRole("region", { name: "다른 구독" })
        .getByTestId("ai-subscription-status"),
    ).toHaveText("지우는 중");
  });

  await test.step("서버가 토큰을 저장할 수 없으면 「지금은 토큰을 저장할 수 없어요」 를 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeSubscriptions(page, [OFFERED], () => ({
      status: 503,
      json: { code: "SUBSCRIPTION_TOKEN_UNSTORABLE", message: "x" },
    }));

    await page.goto("/settings/ai-subscription");
    const card = page.getByRole("region", { name: "개인 구독" });
    await card.getByRole("button", { name: "연결", exact: true }).click();
    await card
      .getByLabel("토큰", { exact: true })
      .fill("good-token-value-0001");
    await card.getByRole("button", { name: "저장" }).click();

    await expect(card.getByRole("alert")).toContainText(
      "지금은 토큰을 저장할 수 없어요",
    );
  });

  await test.step("관리자가 끈 구독에 남은 토큰은 연결 끊기만 되고 끊으면 줄이 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const calls = await fakeSubscriptions(
      page,
      [
        {
          ...OFFERED,
          offered: false,
          credential: CREDENTIAL,
        },
      ],
      () => ({
        status: 409,
        json: { code: "SUBSCRIPTION_NOT_OFFERED", message: "x" },
      }),
    );

    await page.goto("/settings/ai-subscription");
    const card = page.getByRole("region", { name: "개인 구독" });
    await expect(
      card.getByText(/관리자가 이 구독을 꺼 두었어요/),
    ).toBeVisible();
    await expect(card.getByRole("button")).toHaveCount(1);
    await card.getByRole("button", { name: "연결 끊기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "연결 끊기" })
      .click();

    await expect(
      page.getByText("지금 넣을 수 있는 AI 구독이 없어요."),
    ).toBeVisible();
    expect(calls.removed).toEqual(["personal-sub"]);
  });

  await test.step("답하는 중에 끊어 토큰이 바로 지워지지 않으면 연결하지 않음이 아니라 지우는 중으로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeSubscriptions(
      page,
      [{ ...OFFERED, credential: CREDENTIAL }],
      () => ({ status: 409, json: {} }),
      true,
    );

    await page.goto("/settings/ai-subscription");
    const card = page.getByRole("region", { name: "개인 구독" });
    await card.getByRole("button", { name: "관리" }).click();
    await card.getByRole("button", { name: "연결 끊기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "연결 끊기" })
      .click();

    await expect(card.getByTestId("ai-subscription-status")).toHaveText(
      "지우는 중",
    );
  });

  await test.step("넣을 수 있는 구독이 없으면 설정 목록에 「AI 구독」 줄이 없고, 있으면 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeSubscriptions(page, [], () => ({ status: 409, json: {} }));
    await page.goto("/settings");
    await expect(page.getByRole("link", { name: "내 프로필" })).toBeVisible();
    await expect(page.getByRole("link", { name: "AI 구독" })).toHaveCount(0);

    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeSubscriptions(page, [OFFERED], () => ({ status: 409, json: {} }));
    await page.goto("/settings");
    await expect(page.getByRole("link", { name: "AI 구독" })).toBeVisible();
  });

  await test.step("토큰을 저장하는 동안에는 연결 끊기를 누를 수 없다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const row = { ...OFFERED, credential: CREDENTIAL };
    const release = Promise.withResolvers<void>();
    await page.route("**/api/ai-subscriptions", async (route: Route) => {
      await route.fulfill({ json: [row] });
    });
    await page.route("**/api/ai-subscriptions/*", async (route: Route) => {
      await release.promise;
      await route.fulfill({ json: row });
    });

    await page.goto("/settings/ai-subscription");
    const card = page.getByRole("region", { name: "개인 구독" });
    await card.getByRole("button", { name: "관리" }).click();
    await card.getByLabel("새 토큰으로 바꾸기").fill("good-token-value-0002");
    await card.getByRole("button", { name: "저장" }).click();

    await expect(
      card.getByRole("button", { name: "연결 끊기" }),
    ).toBeDisabled();
    await expect(card.getByRole("button", { name: "닫기" })).toBeDisabled();
    release.resolve();
    await expect(card.getByRole("button", { name: "관리" })).toBeEnabled();
  });

  await test.step("연결을 끊지 못한 까닭은 확인 창 안에 보이고, 다시 눌러 성공하면 카드에도 남지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeSubscriptions(
      page,
      [{ ...OFFERED, credential: CREDENTIAL }],
      () => ({
        status: 409,
        json: {},
      }),
    );
    let fail = true;
    await page.route("**/api/ai-subscriptions/*", (route) =>
      fail
        ? route.fulfill({
            status: 500,
            json: { code: "INTERNAL_ERROR", message: "x" },
          })
        : route.fallback(),
    );

    await page.goto("/settings/ai-subscription");
    const card = page.getByRole("region", { name: "개인 구독" });
    await card.getByRole("button", { name: "관리" }).click();
    await card.getByRole("button", { name: "연결 끊기" }).click();
    const dialog = page.getByRole("alertdialog");
    const confirm = dialog.getByRole("button", { name: "연결 끊기" });
    await confirm.click();
    await expect(dialog.getByRole("alert")).toBeVisible();

    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(dialog).toHaveCount(0);
    await expect(card.getByRole("alert")).toHaveCount(0);
    await card.getByRole("button", { name: "연결 끊기" }).click();
    await expect(dialog).toBeVisible();
    await expect(dialog.getByRole("alert")).toHaveCount(0);

    fail = false;
    await confirm.click();
    await expect(dialog).toHaveCount(0);
    await expect(card.getByTestId("ai-subscription-status")).toHaveText(
      "연결하지 않음",
    );
    await expect(
      card.getByRole("button", { name: "연결", exact: true }),
    ).toBeFocused();
    await expect(page.getByRole("main").getByRole("alert")).toHaveCount(0);
  });
});
