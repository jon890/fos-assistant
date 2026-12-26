import { expect, test } from "./fixtures.ts";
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

async function fakeSubscriptions(
  page: Page,
  initial: Row[],
  onSave: (value: string) => { status: number; json: unknown },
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

test("AI 구독 토큰은 형식을 확인해 넣고 지우며 넣을 수 없거나 실패한 까닭을 알린다 @both", async ({
  page,
}, testInfo) => {
  await test.step("형식이 틀린 값은 칸 아래에 안내하고, 맞는 값은 입력됨과 앞부분, 넣은 날을 보이며 안내는 전후 모두 보인다", async () => {
    const calls = await fakeSubscriptions(page, [OFFERED], (value) =>
      value === "good-token-value-0001"
        ? {
            status: 200,
            json: {
              ...OFFERED,
              credential: {
                prefix: "good",
                savedAt: "2026-12-02T01:00:00Z",
                state: "ACTIVE",
              },
            },
          }
        : {
            status: 400,
            json: { code: "SUBSCRIPTION_TOKEN_FORMAT", message: "x" },
          },
    );

    await page.goto("/settings/ai-subscription");
    await expect(
      page.getByText("내 구독으로 받은 답은 오늘 공용 사용량에 들지 않아요."),
    ).toBeVisible();
    const card = page.getByRole("region", { name: "개인 구독" });
    await expect(card.getByText("초과 사용을 꺼 두세요.")).toBeVisible();
    await expect(
      card.getByText("자기 PC 에서 토큰을 만들어 붙여 넣어 주세요."),
    ).toBeVisible();

    await card.getByLabel("토큰").fill("wrong");
    await card.getByRole("button", { name: "저장" }).click();
    await expect(card.getByText(/토큰 형식이 맞지 않아요/)).toBeVisible();
    await expect(card.getByLabel("토큰")).toHaveAttribute(
      "aria-invalid",
      "true",
    );

    await card.getByLabel("토큰").fill("good-token-value-0001");
    await card.getByRole("button", { name: "저장" }).click();
    const summary = card.getByTestId("ai-subscription-credential");
    await expect(summary).toContainText("입력됨");
    await expect(summary).toContainText("good…");
    await expect(summary).toContainText("2026년 12월 2일");
    await expect(card.getByText("초과 사용을 꺼 두세요.")).toBeVisible();
    await expect(card.getByLabel("새 토큰으로 바꾸기")).toHaveValue("");
    expect(calls.saved).toEqual(["wrong", "good-token-value-0001"]);
  });

  await test.step("서버가 토큰을 저장할 수 없으면 「지금은 토큰을 저장할 수 없어요」 를 알린다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeSubscriptions(page, [OFFERED], () => ({
      status: 503,
      json: { code: "SUBSCRIPTION_TOKEN_UNSTORABLE", message: "x" },
    }));

    await page.goto("/settings/ai-subscription");
    const card = page.getByRole("region", { name: "개인 구독" });
    await card.getByLabel("토큰").fill("good-token-value-0001");
    await card.getByRole("button", { name: "저장" }).click();

    await expect(card.getByRole("alert")).toContainText(
      "지금은 토큰을 저장할 수 없어요",
    );
  });

  await test.step("관리자가 끈 구독에 남은 토큰은 지우기만 되고 지우면 줄이 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const calls = await fakeSubscriptions(
      page,
      [
        {
          ...OFFERED,
          offered: false,
          credential: {
            prefix: "good",
            savedAt: "2026-12-02T01:00:00Z",
            state: "ACTIVE",
          },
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
    await expect(card.getByLabel("토큰")).toHaveCount(0);
    await card.getByRole("button", { name: "토큰 지우기" }).click();
    await page
      .getByRole("alertdialog")
      .getByRole("button", { name: "지우기" })
      .click();

    await expect(
      page.getByText("지금 넣을 수 있는 AI 구독이 없어요."),
    ).toBeVisible();
    expect(calls.removed).toEqual(["personal-sub"]);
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

  await test.step("토큰을 저장하는 동안에는 지우기를 누를 수 없다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const credential = {
      prefix: "good",
      savedAt: "2026-12-02T01:00:00Z",
      state: "ACTIVE",
    };
    const row = { ...OFFERED, credential };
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
    await card.getByLabel("새 토큰으로 바꾸기").fill("good-token-value-0002");
    await card.getByRole("button", { name: "저장" }).click();

    await expect(
      card.getByRole("button", { name: "토큰 지우기" }),
    ).toBeDisabled();
    release.resolve();
    await expect(
      card.getByRole("button", { name: "토큰 지우기" }),
    ).toBeEnabled();
  });

  await test.step("토큰을 지우지 못한 까닭은 확인 창 안에 보이고, 다시 눌러 성공하면 카드에도 남지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const credential = {
      prefix: "good",
      savedAt: "2026-12-02T01:00:00Z",
      state: "ACTIVE",
    };
    await fakeSubscriptions(page, [{ ...OFFERED, credential }], () => ({
      status: 409,
      json: {},
    }));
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
    await card.getByRole("button", { name: "토큰 지우기" }).click();
    const dialog = page.getByRole("alertdialog");
    const confirm = dialog.getByRole("button", { name: "지우기" });
    await confirm.click();
    await expect(dialog.getByRole("alert")).toBeVisible();

    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(dialog).toHaveCount(0);
    await expect(card.getByRole("alert")).toHaveCount(0);
    await card.getByRole("button", { name: "토큰 지우기" }).click();
    await expect(dialog).toBeVisible();
    await expect(dialog.getByRole("alert")).toHaveCount(0);

    fail = false;
    await confirm.click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByTestId("ai-subscription-credential")).toHaveCount(0);
    await expect(page.getByRole("main").getByRole("alert")).toHaveCount(0);
  });
});
