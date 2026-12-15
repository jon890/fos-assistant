import type { Page, Route } from "../../node_modules/@playwright/test/index.js";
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
function changeMethod(
  state: FakeSavedLogins,
  found: Record<string, unknown>,
  method: string | null,
) {
  const current = found.method as {
    options: { name: string; label: string }[];
  } | null;
  if (method === null) {
    found.method = null;
    if (found.username === "") {
      state.items = state.items.filter((entry) => entry !== found);
      state.deleted.push({
        site: found.site,
        siteName: found.siteName,
        enabled: found.enabled,
        history: [],
      });
    }
    return;
  }
  const chosen = current?.options.find((option) => option.label === method);
  if (chosen)
    found.method = {
      ...current,
      kind: "PROVIDER",
      name: chosen.name,
      label: chosen.label,
    };
}

async function fakeRoutes(page: Page, state: FakeSavedLogins) {
  // 플러그인이 없는 사용자다. 「외부 서비스 연결」 화면에 저장한 로그인만 보인다
  await page.route("**/api/connectors", (route) => json(route, []));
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
      const body = request.postDataJSON() as {
        enabled?: boolean;
        method?: string | null;
      };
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

/** 저장한 로그인 줄을 눌러 아이디, 스위치, 최근 기록을 펼친다. */
async function openRow(page: Page, siteName: string) {
  const row = page.getByTestId("saved-login").filter({ hasText: siteName });
  await row.locator("[aria-expanded=false]").click();
  return row;
}

test("외부 서비스 연결 화면에 저장한 로그인을 이름과 상태, 끊기로 보이고 줄을 누르면 아이디와 최근 기록이 펼쳐지며 비밀번호 칸은 없다 @both", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [
      item("naver.com", "네이버"),
      item("shop.example", "shop.example"),
      item("wanted.jobs", "원티드", { status: "RECHECK" }),
    ],
    deleted: [],
  });
  await page.goto("/connections");

  const section = page.getByRole("main");
  const rows = section.getByTestId("saved-login");
  await expect(rows).toHaveCount(3);
  // 서비스 이름 순이다. 한국어 순서라 한글 이름이 먼저다
  await expect(rows.nth(0)).toContainText("네이버");
  await expect(rows.nth(2)).toContainText("shop.example");
  const naver = rows.filter({ hasText: "네이버" });
  await expect(naver).toContainText("네이버");
  await expect(naver).toContainText("naver.com");
  await expect(naver).not.toContainText("naver.com-id");
  await expect(
    naver.getByRole("button", { name: "네이버 끊기" }),
  ).toBeVisible();
  // 「지우기」 는 「끊기」 하나로 합쳤다(chat-service-connection spec DECISION63)
  await expect(
    section.getByRole("button", { name: /로그인 지우기$/ }),
  ).toHaveCount(0);
  await openRow(page, "네이버");
  await expect(naver).toContainText("naver.com-id");
  await expect(naver).toContainText("쓸 수 있음");
  await expect(naver).toContainText("저장했어요");
  await expect(rows.filter({ hasText: "shop.example" })).toContainText(
    "쓸 수 있음",
  );
  await expect(rows.filter({ hasText: "원티드" })).toContainText(
    "다시 확인 필요",
  );
  await expect(section.locator('input[type="password"]')).toHaveCount(0);
  await expect(
    section.getByText("지금은 저장한 로그인을 쓰지 않아요."),
  ).toHaveCount(0);
});

test("스위치를 끈 사이트를 끊으면 목록에서 빠지고 지운 로그인의 기록에 꺼진 채 남아 다시 켤 수 있다 @both", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [item("naver.com", "네이버")],
    deleted: [],
  });
  await page.goto("/connections");
  const section = page.getByRole("main");
  await openRow(page, "네이버");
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

  await section.getByRole("button", { name: "네이버 끊기" }).click();
  const dialog = page.getByRole("alertdialog");
  await expect(
    dialog.getByRole("heading", { name: "네이버 연결을 끊을까요?" }),
  ).toBeVisible();
  await expect(dialog).toContainText(
    "비서 브라우저가 지울 수 없는 쿠키는 남을 수 있어요.",
  );
  await clickAndWaitForResponse(
    page,
    dialog.getByRole("button", { name: "끊기" }),
    "DELETE",
    /^\/api\/browser\/saved-logins\/naver\.com$/,
  );
  await expect(dialog).toHaveCount(0);
  await expect(section.getByTestId("saved-login")).toHaveCount(0);
  await expect(
    section.getByRole("heading", { name: "저장한 로그인" }),
  ).toHaveCount(0);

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

test("사람이 브라우저를 쥐었거나 로그인 중이라 끊기를 거절하면 이유를 보여 주고 목록은 그대로 둔다", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [item("wanted.jobs", "원티드")],
    deleted: [],
  });
  await page.route("**/api/browser/saved-logins/wanted.jobs", (route) =>
    json(route, { code: "BROWSER_LOGIN_BUSY" }, 409),
  );
  await page.goto("/connections");

  const section = page.getByRole("main");
  await section.getByRole("button", { name: "원티드 끊기" }).click();
  const dialog = page.getByRole("alertdialog");
  const response = page.waitForResponse(
    (candidate) =>
      candidate.request().method() === "DELETE" &&
      candidate.url().endsWith("/saved-logins/wanted.jobs"),
  );
  await dialog.getByRole("button", { name: "끊기" }).click();
  expect((await response).status()).toBe(409);
  await expect(section.getByRole("alert")).toHaveText(
    "지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요.",
  );
  await expect(section.getByTestId("saved-login")).toContainText("원티드");
  await expect(section.getByTestId("deleted-saved-login")).toHaveCount(0);
});

test("끊기에서 쿠키 삭제가 실패해 500 이 오면 오류를 보이고 목록을 다시 읽어 지운 기록으로 옮긴다", async ({
  page,
}) => {
  const state: FakeSavedLogins = {
    available: true,
    items: [item("naver.com", "네이버")],
    deleted: [],
  };
  await fakeRoutes(page, state);
  await page.route("**/api/browser/saved-logins/naver.com", (route) => {
    if (route.request().method() !== "DELETE") return route.fallback();
    // 서버는 값을 지우고 쿠키 삭제를 남긴 채 500 을 낸다
    state.items = [];
    state.deleted.push({
      site: "naver.com",
      siteName: "네이버",
      enabled: true,
      cookieClearPending: true,
      history: [],
    });
    return json(
      route,
      {
        code: "INTERNAL_ERROR",
        message: "쿠키를 지금 지우지 못했어요. 잠시 뒤 다시 해 주세요.",
      },
      500,
    );
  });
  await page.goto("/connections");
  await page.getByRole("button", { name: "네이버 끊기" }).click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: "끊기" })
    .click();

  const main = page.getByRole("main");
  await expect(main.getByRole("alert")).toBeVisible();
  await expect(main.getByTestId("saved-login")).toHaveCount(0);
  await expect(main.getByTestId("deleted-saved-login")).toContainText(
    "이 사이트의 쿠키 삭제가 남았어요",
  );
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
  await page.goto("/connections");
  const section = page.getByRole("main");
  const deleted = section.getByTestId("deleted-saved-login");
  await expect(deleted).toContainText(
    "이 사이트의 쿠키 삭제가 남았어요. 브라우저를 켜면 먼저 지워요.",
  );
  await deleted
    .getByRole("button", { name: "원티드 쿠키 다시 지우기" })
    .click();
  const dialog = page.getByRole("alertdialog");
  await expect(
    dialog.getByRole("heading", { name: "원티드 쿠키를 다시 지울까요?" }),
  ).toBeVisible();
  await expect(dialog).toContainText(
    "비서 브라우저가 지울 수 없는 쿠키는 남을 수 있어요.",
  );
  await clickAndWaitForResponse(
    page,
    dialog.getByRole("button", { name: "다시 지우기" }),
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
  await page.goto("/connections");
  const section = page.getByRole("main");
  await expect(
    section.getByText("지금은 저장한 로그인을 쓰지 않아요."),
  ).toBeVisible();
  await expect(section.getByTestId("saved-login")).toHaveCount(1);
  await expect(
    section.getByRole("button", { name: "네이버 끊기" }),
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

test("간편 로그인으로 들어온 사이트는 줄을 펼치면 아이디 없이 방식을 보이고, 방식을 바꾸거나 지울 수 있다 @both", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [
      item("oliveyoung.co.kr", "올리브영", { username: "", method: KAKAO }),
    ],
    deleted: [],
  });
  await page.goto("/connections");
  const section = page.getByRole("main");
  await openRow(page, "올리브영");
  const method = section.getByTestId("saved-login-method");
  await expect(method).toContainText("카카오로 로그인");
  // 아이디와 비밀번호가 없는 줄이라 아이디 칸이 없다. 「끊기」 는 방식까지 함께 지우므로 이 줄에도 있다
  await expect(section.getByTestId("saved-login")).not.toContainText("아이디");
  await expect(
    section.getByRole("button", { name: "올리브영 끊기" }),
  ).toBeVisible();

  await method.getByRole("button", { name: "방식 바꾸기" }).click();
  await expect(
    method.getByRole("group", { name: "바꿀 로그인 방식" }),
  ).toBeVisible();
  // 아이디가 없는 줄은 사이트 아이디로 바꿀 수 없다
  await expect(
    method.getByRole("button", { name: "올리브영 아이디로" }),
  ).toHaveCount(0);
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
  await expect(section.getByTestId("deleted-saved-login")).toContainText(
    "올리브영",
  );
});

test("스위치가 꺼진 사이트의 방식은 흐리게 쓰지 않는다고 보이고 바꾸기 없이 지우기만 둔다 @both", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [
      item("oliveyoung.co.kr", "올리브영", {
        username: "",
        method: KAKAO,
        enabled: false,
      }),
    ],
    deleted: [],
  });
  await page.goto("/connections");
  await openRow(page, "올리브영");
  const method = page.getByRole("main").getByTestId("saved-login-method");

  await expect(method).toContainText("꺼져 있어 쓰지 않아요");
  await expect(method.getByText("카카오로 로그인")).toHaveClass(/opacity-50/);
  await expect(method.getByRole("button", { name: "방식 바꾸기" })).toHaveCount(
    0,
  );
  await expect(
    method.getByRole("button", { name: "올리브영 로그인 방식 지우기" }),
  ).toBeEnabled();
});

test("같은 사이트의 로그인 줄과 간편인증 줄을 따로 보이고, 간편인증 줄은 이름과 휴대폰 뒤 네 자리, 앱만 보이며 스위치와 끊기는 그 줄만 바꾼다 @both", async ({
  page,
}) => {
  /** 간편인증 줄이 로그인 줄과 섞이거나, 주민등록번호 뒷자리가 보이거나, 끊기와 스위치가 kind 질의 없이 로그인 줄을 바꾸면 깨진다(chat-service-connection 스펙 REQ17). */
  const state: FakeSavedLogins = {
    available: true,
    items: [
      item("gov.kr", "정부24", { kind: "LOGIN", identity: null, method: null }),
      item("gov.kr", "정부24", {
        kind: "SIMPLE_AUTH",
        username: "",
        method: null,
        identity: { name: "김합성", phoneLast4: "5678", app: "네이버" },
        lastUsedAt: "2026-12-02T01:00:00Z",
      }),
    ],
    deleted: [],
  };
  const calls: string[] = [];
  await page.route("**/api/connectors", (route) => json(route, []));
  await page.route("**/api/browser/saved-logins", (route) =>
    json(route, state),
  );
  await page.route("**/api/browser/saved-logins/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const kind = url.searchParams.get("kind") ?? "LOGIN";
    calls.push(`${request.method()} ${url.pathname.split("/").pop()} ${kind}`);
    const found = state.items.find((entry) => entry.kind === kind);
    if (found && request.method() === "PATCH")
      found.enabled = (request.postDataJSON() as { enabled: boolean }).enabled;
    if (found && request.method() === "DELETE") {
      state.items = state.items.filter((entry) => entry !== found);
      state.deleted.push({
        site: found.site,
        siteName: found.siteName,
        kind,
        enabled: found.enabled,
        history: [],
      });
    }
    return json(route, state);
  });
  await page.goto("/connections");

  const rows = page.getByRole("main").getByTestId("saved-login");
  await expect(rows).toHaveCount(2);
  const auth = rows.filter({ hasText: "정부24 간편인증" });
  await expect(auth).toHaveCount(1);
  await auth.locator("[aria-expanded=false]").click();
  await expect(auth).toContainText("김합성");
  await expect(auth).toContainText("뒤 네 자리 5678");
  await expect(auth).toContainText("네이버");
  await expect(auth).not.toContainText("아이디");
  await expect(auth).not.toContainText("주민등록번호");

  await auth
    .getByRole("switch", { name: "정부24 간편인증 저장과 자동 요청" })
    .click();
  await expect.poll(() => calls).toEqual(["PATCH gov.kr SIMPLE_AUTH"]);

  await auth.getByRole("button", { name: "정부24 간편인증 끊기" }).click();
  const dialog = page.getByRole("alertdialog");
  await expect(dialog).toContainText("정부24 간편인증 연결을 끊을까요?");
  await expect(dialog).toContainText("저장한 본인 정보를 지우고");
  await dialog.getByRole("button", { name: "끊기" }).click();
  await expect
    .poll(() => calls)
    .toEqual(["PATCH gov.kr SIMPLE_AUTH", "DELETE gov.kr SIMPLE_AUTH"]);
  // 로그인 줄은 그대로이고 간편인증 줄은 지운 기록으로 간다
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).not.toContainText("간편인증");
  await expect(page.getByTestId("deleted-saved-login")).toContainText(
    "정부24 간편인증",
  );
});
