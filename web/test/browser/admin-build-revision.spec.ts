import { expect, test } from "./fixtures.ts";

const A = "a".repeat(40);
const B = "b".repeat(40);

test("관리자 요약에서 이번 응답 빌드를 새로 읽으며 실패하면 이전 커밋은 보이지 않는다 @both", async ({
  page,
}) => {
  let status = 200;
  let body: object = {
    webSourceCommit: A,
    backendSourceCommit: A,
    backendLookup: "SAMPLED",
  };
  const calls: string[] = [];
  let release = () => {};
  let wait: Promise<void> | null = null;
  await page.route("**/api/admin/build-revision", async (route) => {
    calls.push(route.request().method());
    if (wait) await wait;
    return route.fulfill({
      status,
      json: body,
      headers: { "Cache-Control": "no-store" },
    });
  });
  await page.goto("/admin");
  const card = page.getByRole("region", { name: "응답한 빌드" });
  const refresh = card.getByRole("button", { name: "다시 읽기" });
  await expect(card.getByRole("status")).toHaveText("같은 소스 커밋");
  await expect(card.getByText(A, { exact: true })).toHaveCount(2);
  await expect(
    card.getByText("전체 배포 상태는 아니에요.", { exact: false }),
  ).toBeVisible();

  body = {
    webSourceCommit: B,
    backendSourceCommit: A,
    backendLookup: "SAMPLED",
  };
  await refresh.click();
  await expect(card.getByRole("status")).toHaveText("서로 다른 소스 커밋");
  await expect(card.getByText(A, { exact: true })).toHaveCount(1);
  await expect(card.getByText(B, { exact: true })).toHaveCount(1);

  body = {
    webSourceCommit: B,
    backendSourceCommit: null,
    backendLookup: "FAILED",
  };
  await refresh.click();
  await expect(card.getByRole("status")).toHaveText("백엔드 조회 실패");
  await expect(card.getByText(B, { exact: true })).toHaveCount(1);
  await expect(card.getByText(A, { exact: true })).toHaveCount(0);

  status = 503;
  wait = new Promise<void>((resolve) => {
    release = resolve;
  });
  body = {
    code: "INTERNAL_ERROR",
    message: "private diagnostic",
    webSourceCommit: B,
  };
  await refresh.click();
  await expect(card.getByRole("status")).toHaveText(
    "빌드 정보를 확인하는 중이에요",
  );
  await expect(card.getByText(B, { exact: true })).toHaveCount(0);
  release();
  wait = null;
  await expect(card.getByRole("alert")).toHaveText(
    "빌드 정보를 확인하지 못했어요.",
  );
  await expect(card.getByText(B, { exact: true })).toHaveCount(0);
  await expect(card).not.toContainText("private diagnostic");

  status = 200;
  body = {
    webSourceCommit: null,
    backendSourceCommit: null,
    backendLookup: "SAMPLED",
  };
  await refresh.click();
  await expect(card.getByRole("status")).toHaveText("커밋을 비교할 수 없어요");
  await expect(card.getByText("빌드 기록 없음", { exact: true })).toHaveCount(
    2,
  );
  expect(calls.length).toBeGreaterThanOrEqual(5);
  expect(new Set(calls)).toEqual(new Set(["GET"]));
});
