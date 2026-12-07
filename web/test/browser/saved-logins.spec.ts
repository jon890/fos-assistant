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

/** 서버처럼 방식을 고를 거리 안에서 바꾸고, `null` 이면 지운다. 방식만 있던 줄은 지운 줄로 옮긴다. */
function changeMethod(state: FakeSavedLogins, found: Record<string, unknown>, method: string | null) {
  const current = found.method as { options: { name: string; label: string }[] } | null;
  if (method === null) {
    found.method = null;
    if (found.username === "") {
      state.items = state.items.filter((entry) => entry !== found);
      state.deleted.push({ site: found.site, siteName: found.siteName, enabled: found.enabled, history: [] });
    }
    return;
  }
  const chosen = current?.options.find((option) => option.label === method);
  if (chosen) found.method = { ...current, kind: "PROVIDER", name: chosen.name, label: chosen.label };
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
      const body = request.postDataJSON() as { enabled?: boolean; method?: string | null };
      if (body.enabled !== undefined) found.enabled = body.enabled;
      if (body.method !== undefined) changeMethod(state, found, body.method);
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
    } else if (request.method() === "DELETE") {
      found.cookieClearPending = false;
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
  await expect(dialog).toContainText(
    "비서 브라우저가 지울 수 없는 쿠키는 남을 수 있어요.",
  );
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

test("로그인 중이라 지우기를 거절하면 이유를 보여 주고 목록은 그대로 둔다", async ({ page }) => {
  await fakeRoutes(page, {
    available: true,
    items: [item("wanted.jobs", "원티드")],
    deleted: [],
  });
  await page.route("**/api/browser/saved-logins/wanted.jobs", (route) =>
    json(route, { code: "BROWSER_LOGIN_BUSY" }, 409),
  );
  await page.goto("/browser");

  const section = page.getByRole("region", { name: "저장한 로그인" });
  await section.getByRole("button", { name: "원티드 로그인 지우기" }).click();
  const dialog = page.getByRole("alertdialog");
  const response = page.waitForResponse(
    (candidate) => candidate.request().method() === "DELETE" && candidate.url().endsWith("/saved-logins/wanted.jobs"),
  );
  await dialog.getByRole("button", { name: "지우기" }).click();
  expect((await response).status()).toBe(409);
  await expect(section.getByRole("alert")).toHaveText("지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요.");
  await expect(section.getByTestId("saved-login")).toContainText("원티드");
  await expect(section.getByTestId("deleted-saved-login")).toHaveCount(0);
});

test("삭제 대기 중인 쿠키는 화면을 다시 열어도 지울 수 있고 완료하면 안내가 사라진다", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [],
    deleted: [
      {
        site: "wanted.jobs",
        siteName: "원티드",
        enabled: true,
        cookieClearPending: true,
        history: [
          {
            day: "2026-12-01",
            kind: "DELETED",
            result: null,
            count: 1,
            lastAt: "2026-12-01T01:00:00Z",
          },
        ],
      },
    ],
  });
  await page.goto("/browser");
  const section = page.getByRole("region", { name: "저장한 로그인" });
  const deleted = section.getByTestId("deleted-saved-login");
  await expect(deleted).toContainText(
    "이 사이트의 쿠키 삭제가 남았어요. 브라우저를 켜면 먼저 지워요.",
  );
  await deleted.getByRole("button", { name: "원티드 쿠키 다시 지우기" }).click();
  const dialog = page.getByRole("alertdialog");
  await expect(
    dialog.getByRole("heading", { name: "원티드 쿠키를 다시 지울까요?" }),
  ).toBeVisible();
  await expect(dialog).toContainText(
    "비서 브라우저가 지울 수 없는 쿠키는 남을 수 있어요.",
  );
  await clickAndWaitForResponse(
    page,
    dialog.getByRole("button", { name: "지우기" }),
    "DELETE",
    /^\/api\/browser\/saved-logins\/wanted\.jobs$/,
  );
  await expect(
    deleted.getByRole("button", { name: "원티드 쿠키 다시 지우기" }),
  ).toHaveCount(0);
  await expect(deleted).not.toContainText("이 사이트의 쿠키 삭제가 남았어요");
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

const KAKAO = {
  kind: "PROVIDER",
  label: "카카오로 로그인",
  name: "카카오",
  options: [
    { name: "카카오", label: "카카오로 로그인" },
    { name: "네이버", label: "네이버로 로그인" },
  ],
};

test("간편 로그인으로 들어온 사이트는 아이디 없이 방식을 보이고, 방식을 바꾸거나 지울 수 있다", async ({ page }) => {
  await fakeRoutes(page, {
    available: true,
    items: [item("oliveyoung.co.kr", "올리브영", { username: "", method: KAKAO })],
    deleted: [],
  });
  await page.goto("/browser");
  const section = page.getByRole("region", { name: "저장한 로그인" });
  const method = section.getByTestId("saved-login-method");
  await expect(method).toContainText("카카오로 로그인");
  // 아이디와 비밀번호가 없는 줄이라 아이디 칸과 줄 지우기가 없다
  await expect(section.getByTestId("saved-login")).not.toContainText("아이디");
  await expect(section.getByRole("button", { name: "올리브영 로그인 지우기" })).toHaveCount(0);

  await method.getByRole("button", { name: "방식 바꾸기" }).click();
  await expect(method.getByRole("group", { name: "바꿀 로그인 방식" })).toBeVisible();
  // 아이디가 없는 줄은 사이트 아이디로 바꿀 수 없다
  await expect(method.getByRole("button", { name: "올리브영 아이디로" })).toHaveCount(0);
  await clickAndWaitForResponse(
    page,
    method.getByRole("button", { name: "네이버로" }),
    "PATCH",
    /^\/api\/browser\/saved-logins\/oliveyoung\.co\.kr$/,
  );
  await expect(method).toContainText("네이버로 로그인");

  await clickAndWaitForResponse(
    page,
    method.getByRole("button", { name: "올리브영 로그인 방식 지우기" }),
    "PATCH",
    /^\/api\/browser\/saved-logins\/oliveyoung\.co\.kr$/,
  );
  await expect(section.getByTestId("saved-login")).toHaveCount(0);
  await expect(section.getByTestId("deleted-saved-login")).toContainText("올리브영");
});

test("스위치가 꺼진 사이트의 방식은 흐리게 쓰지 않는다고 보이고 바꾸기 없이 지우기만 둔다", async ({ page }) => {
  await fakeRoutes(page, {
    available: true,
    items: [item("oliveyoung.co.kr", "올리브영", { username: "", method: KAKAO, enabled: false })],
    deleted: [],
  });
  await page.goto("/browser");
  const method = page.getByRole("region", { name: "저장한 로그인" }).getByTestId("saved-login-method");

  await expect(method).toContainText("꺼져 있어 쓰지 않아요");
  await expect(method.getByText("카카오로 로그인")).toHaveClass(/opacity-50/);
  await expect(method.getByRole("button", { name: "방식 바꾸기" })).toHaveCount(0);
  await expect(method.getByRole("button", { name: "올리브영 로그인 방식 지우기" })).toBeEnabled();
});

