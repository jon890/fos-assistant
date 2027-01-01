import { expect, test } from "./fixtures.ts";

test("배포 뒤 확인의 계기는 배포와 직접 시작을 구분할 수 없으면 그렇게 보인다", async ({
  page,
}) => {
  const check = {
    publicId: "0195f1aa-0000-7000-8000-000000000001",
    trigger: "PIPELINE",
    status: "PASSED",
    startedAt: "2026-11-21T01:00:00Z",
    finishedAt: "2026-11-21T01:05:00Z",
    elapsedMs: 300_000,
    itemCount: 0,
    modelCallCount: 0,
    results: [],
    environmentError: false,
  };
  await page.route("**/api/admin/quality/evaluation-user", (route) =>
    route.fulfill({
      json: { ready: true, hermesProfile: "evaluation", missing: [] },
    }),
  );
  await page.route("**/api/admin/quality/check-model", (route) =>
    route.fulfill({ json: { category: null, tier: null, unreadable: false } }),
  );
  const requests: string[] = [];
  await page.route("**/api/admin/quality/checks**", (route) => {
    requests.push(route.request().method());
    return route.fulfill({
      json: {
        items: [
          check,
          {
            ...check,
            publicId: "0195f1aa-0000-7000-8000-000000000002",
            trigger: "ADMIN",
          },
        ],
        nextCursor: null,
      },
    });
  });
  await page.goto("/admin/quality/deploy-checks");
  const rows = page.getByTestId("quality-check");
  await expect(rows).toHaveCount(2);
  await expect(
    rows.nth(0).getByText("배포 또는 직접 시작", { exact: true }),
  ).toBeVisible();
  await expect(rows.nth(0).getByText("배포", { exact: true })).toHaveCount(0);
  await expect(
    rows.nth(1).locator("summary").getByText("다시 확인", { exact: true }),
  ).toBeVisible();
  await expect(rows.nth(0).getByText("통과", { exact: true })).toBeVisible();
  await rows.nth(1).locator("summary").click();
  await expect(
    rows.nth(1).getByRole("button", { name: "다시 확인" }),
  ).toBeVisible();
  expect(requests.length).toBeGreaterThan(0);
  expect(new Set(requests)).toEqual(new Set(["GET"]));
});
