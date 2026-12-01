import type {
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";
import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";

/** 화면이 부르는 서버 라우트를 대신 답하는 가짜 「저장한 로그인」 상태다. 비밀번호 칸은 응답 모양에도 없다. */
type FakeSavedLogins = {
  available: boolean;
  items: Record<string, unknown>[];
  deleted: Record<string, unknown>[];
};

function json(route: Route, body: unknown, status = 200) {
  return route.fulfill({
    status,
    contentType: "application/json",
    body: JSON.stringify(body),
  });
}

function item(site: string, siteName: string, extra: object = {}) {
  return {
    site,
    siteName,
    username: `${site}-id`,
    savedAt: "2026-11-30T01:00:00Z",
    lastUsedAt: null,
    status: "READY",
    blocked: false,
    enabled: true,
    history: [
      {
        day: "2026-11-30",
        kind: "SAVED",
        result: null,
        count: 1,
        lastAt: "2026-11-30T01:00:00Z",
      },
    ],
    ...extra,
  };
}

async function fakeRoutes(page: Page, state: FakeSavedLogins) {
  // 브라우저가 없는 사용자다. 저장한 로그인은 브라우저와 따로 보인다
  await page.route("**/api/browser", (route) =>
    json(route, { enabled: true, exists: false, idleTimeoutSeconds: 600 }),
  );
  await page.route("**/api/browser/saved-logins", (route) =>
    json(route, state),
  );
  await page.route("**/api/browser/saved-logins/*", async (route) => {
    const request = route.request();
    const site = decodeURIComponent(
      new URL(request.url()).pathname.split("/").pop() ?? "",
    );
    const found =
      state.items.find((entry) => entry.site === site) ??
      state.deleted.find((entry) => entry.site === site);
    if (!found)
      return json(
        route,
        { code: "SAVED_LOGIN_NOT_FOUND", message: "not found" },
        404,
      );
    if (request.method() === "PATCH") {
      found.enabled = (request.postDataJSON() as { enabled: boolean }).enabled;
    }
    if (request.method() === "DELETE" && state.items.includes(found)) {
      state.items = state.items.filter((entry) => entry !== found);
      state.deleted.push({
        site: found.site,
        siteName: found.siteName,
        enabled: found.enabled,
        history: [
          {
            day: "2026-12-01",
            kind: "DELETED",
            result: null,
            count: 1,
            lastAt: "2026-12-01T01:00:00Z",
          },
        ],
      });
    }
    return json(route, state);
  });
}

test("저장한 로그인을 이름과 아이디, 상태, 최근 기록과 함께 보이고 비밀번호 칸은 없다", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [
      item("naver.com", "네이버"),
      item("shop.example", "shop.example", { blocked: true }),
      item("wanted.jobs", "원티드", { status: "RECHECK" }),
    ],
    deleted: [],
  });
  await page.goto("/browser");

  const section = page.getByRole("region", { name: "저장한 로그인" });
  const rows = section.getByTestId("saved-login");
  await expect(rows).toHaveCount(3);
  await expect(rows.nth(0)).toContainText("네이버");
  await expect(rows.nth(0)).toContainText("naver.com");
  await expect(rows.nth(0)).toContainText("naver.com-id");
  await expect(rows.nth(0)).toContainText("쓸 수 있음");
  await expect(rows.nth(0)).toContainText("저장했어요");
  await expect(rows.nth(1)).toContainText("막힌 사이트");
  await expect(rows.nth(2)).toContainText("다시 확인 필요");
  await expect(section.locator('input[type="password"]')).toHaveCount(0);
  await expect(section.getByText("지금은 저장한 로그인을 쓰지 않아요.")).toHaveCount(0);
});

test("스위치를 끈 사이트를 지우면 목록에서 빠지고 지운 로그인의 기록에 꺼진 채 남아 다시 켤 수 있다", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [item("naver.com", "네이버")],
    deleted: [],
  });
  await page.goto("/browser");
  const section = page.getByRole("region", { name: "저장한 로그인" });
  const toggle = section.getByRole("switch", {
    name: "네이버 저장과 자동 다시 로그인",
  });
  await expect(toggle).toBeChecked();

  await clickAndWaitForResponse(
    page,
    toggle,
    "PATCH",
    /^\/api\/browser\/saved-logins\/naver\.com$/,
  );
  await expect(toggle).not.toBeChecked();

  await section.getByRole("button", { name: "네이버 로그인 지우기" }).click();
  const dialog = page.getByRole("alertdialog");
  await expect(
    dialog.getByRole("heading", { name: "네이버 로그인을 지울까요?" }),
  ).toBeVisible();
  await clickAndWaitForResponse(
    page,
    dialog.getByRole("button", { name: "지우기" }),
    "DELETE",
    /^\/api\/browser\/saved-logins\/naver\.com$/,
  );
  await expect(dialog).toHaveCount(0);
  await expect(section.getByTestId("saved-login")).toHaveCount(0);
  await expect(section.getByText("아직 저장한 로그인이 없어요.")).toBeVisible();

  const deleted = section.getByTestId("deleted-saved-login");
  await expect(section.getByText("지운 로그인의 기록")).toBeVisible();
  await expect(deleted).toContainText("지웠어요");
  const deletedToggle = deleted.getByRole("switch", {
    name: "네이버 저장과 자동 다시 로그인",
  });
  await expect(deletedToggle).not.toBeChecked();
  await clickAndWaitForResponse(
    page,
    deletedToggle,
    "PATCH",
    /^\/api\/browser\/saved-logins\/naver\.com$/,
  );
  await expect(deletedToggle).toBeChecked();
});

test("기능이 꺼졌거나 key 를 쓸 수 없으면 안내를 보이고 목록은 그대로 보인다", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: false,
    items: [item("naver.com", "네이버")],
    deleted: [],
  });
  await page.goto("/browser");
  const section = page.getByRole("region", { name: "저장한 로그인" });
  await expect(
    section.getByText("지금은 저장한 로그인을 쓰지 않아요."),
  ).toBeVisible();
  await expect(section.getByTestId("saved-login")).toHaveCount(1);
  await expect(
    section.getByRole("button", { name: "네이버 로그인 지우기" }),
  ).toBeEnabled();
});
