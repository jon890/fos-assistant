import type {
  Locator,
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

/** 요약 절이 없는 로그인 줄의 서버 설명이다. 서버가 고른 글을 화면이 그대로 그리는지만 본다. */
const PLAIN_GUIDE = {
  abilities: [
    { name: null, text: "내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요" },
  ],
  notices: [],
  safety: [
    {
      id: "CREDENTIALS_SEALED",
      text: "아이디와 비밀번호는 암호화해 보관하고, 비서에게는 그 값을 보여 주지도 건네지도 않아요",
    },
    {
      id: "PAYMENT",
      text: "지금: 구매는 비서가 주문서까지 준비하고 그 탭을 넘겨 직접 결제해요.",
    },
    {
      id: "COOKIES_IN_PROFILE",
      text: "로그인 상태는 나만 쓰는 브라우저에 남아요",
    },
  ],
};

function item(site: string, siteName: string, extra: object = {}) {
  return {
    site,
    siteName,
    guide: PLAIN_GUIDE,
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
    // 간편인증 줄은 같은 사이트의 로그인 줄과 `kind` 로만 구분된다
    const kind = new URL(request.url()).searchParams.get("kind") ?? "LOGIN";
    const same = (entry: Record<string, unknown>) =>
      entry.site === site && (entry.kind ?? "LOGIN") === kind;
    const found = state.items.find(same) ?? state.deleted.find(same);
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
        kind,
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

const COUPANG_GUIDE = {
  abilities: [
    {
      name: "쿠팡",
      text: "- 상품을 **찾고** 값을 비교해요\n- 주문 내역을 읽어요",
    },
  ],
  notices: ["쿠팡은 약관으로 AI 접속을 금지해 계정 이용이 제한될 수 있어요"],
  safety: PLAIN_GUIDE.safety,
};

const KAKAO = {
  kind: "PROVIDER",
  label: "카카오로 로그인",
  name: "카카오",
  options: [
    { name: "카카오", label: "카카오로 로그인" },
    { name: "네이버", label: "네이버로 로그인" },
  ],
};

/** 줄에 보이는 안전 글의 종류를 차례대로 읽는다. */
function safetyIds(row: Locator) {
  return row
    .locator("[data-safety-id]")
    .evaluateAll((lines) =>
      lines.map((line) => line.getAttribute("data-safety-id")),
    );
}

test("저장한 로그인을 이름과 상태, 끊기로 보이고 줄을 펼치면 설명 세 절과 아이디, 최근 기록이 보이며 비밀번호 칸은 없다 @both", async ({
  page,
}) => {
  /** 세 절의 차례나 자리가 바뀌거나, 작업 지식 요약이 글자 그대로 나오거나, 공통 글을 Markdown 으로 풀거나, HTML 을 그리거나, 안전 줄이 빠지면 깨진다(connection-guide spec REQ2, REQ3, REQ8, rule-55). */
  await fakeRoutes(page, {
    available: true,
    items: [
      item("naver.com", "네이버", {
        guide: {
          abilities: [
            { name: "네이버 쇼핑", text: "상품을 *찾아요*" },
            { name: "네이버 블로그", text: "글을 읽어요 <b>굵게</b>" },
            {
              name: null,
              text: "다른 사이트에 네이버로 로그인할 때도 이 계정을 써요 **",
            },
          ],
          notices: ["알아 둘 **한 줄**"],
          safety: [
            ...PLAIN_GUIDE.safety,
            {
              id: "PROVIDER_PERSON_STEPS",
              text: "간편 로그인 중 휴대폰 승인이 나오면 직접 해요",
            },
          ],
        },
      }),
      item("shop.example", "shop.example"),
      item("wanted.jobs", "원티드", { status: "RECHECK" }),
      item("coupang.com", "쿠팡", { guide: COUPANG_GUIDE }),
      item("gov.kr", "정부24", {
        kind: "SIMPLE_AUTH",
        username: "",
        method: null,
        identity: { name: "김합성", phoneLast4: "5678", app: "네이버" },
        guide: {
          abilities: [
            {
              name: null,
              text: "대화에서 부탁하면 이 사이트의 간편인증 화면에 저장한 본인 정보를 넣고 인증 요청까지 해요",
            },
          ],
          notices: [],
          safety: [
            { id: "IDENTITY_SEALED", text: "본인 정보는 암호화해 보관해요" },
            { id: "IDENTITY_THIS_SITE", text: "이 사이트의 간편인증에만 써요" },
            {
              id: "AUTH_APP_BY_PERSON",
              text: "인증 앱에서 승인하는 일은 직접 해요",
            },
          ],
        },
      }),
    ],
    deleted: [],
  });
  await page.goto("/connections");
  const section = page.getByRole("main");
  const rows = section.getByTestId("saved-login");
  const naver = rows.filter({ hasText: "naver.com" });

  await test.step("접힌 줄은 이름과 상태, 끊기만 보인다", async () => {
    await expect(rows).toHaveCount(5);
    // 서비스 이름 순이다. 한국어 순서라 한글 이름이 먼저다
    await expect(rows.nth(0)).toContainText("네이버");
    await expect(rows.nth(4)).toContainText("shop.example");
    await expect(naver).toContainText("네이버");
    await expect(naver).not.toContainText("naver.com-id");
    await expect(
      naver.getByRole("button", { name: "네이버 끊기" }),
    ).toBeVisible();
    // 「지우기」 는 「끊기」 하나로 합쳤다(chat-service-connection spec DECISION63)
    await expect(
      section.getByRole("button", { name: /로그인 지우기$/ }),
    ).toHaveCount(0);
    await expect(rows.filter({ hasText: "shop.example" })).toContainText(
      "로그인 저장됨",
    );
    await expect(rows.filter({ hasText: "원티드" })).toContainText(
      "다시 확인 필요",
    );
    await expect(
      section.getByText("지금은 저장한 로그인을 쓰지 않아요."),
    ).toHaveCount(0);
  });

  await test.step("작업 지식이 여럿이면 이름마다 요약을 보이고 공통 글과 알아 둘 점은 Markdown 으로 그리지 않는다", async () => {
    await openRow(page, "naver.com");
    await expect(naver).toContainText("naver.com-id");
    await expect(naver).toContainText("로그인 저장됨");
    await expect(naver).toContainText("저장했어요");
    const abilities = naver.getByTestId("saved-login-ability");
    await expect(abilities).toHaveCount(3);
    await expect(abilities.nth(0)).toContainText("네이버 쇼핑");
    await expect(abilities.nth(0).locator("em")).toHaveText("찾아요");
    await expect(abilities.nth(1)).toContainText("네이버 블로그");
    await expect(abilities.nth(1).locator("b")).toHaveCount(0);
    await expect(abilities.nth(2)).toHaveText(
      "다른 사이트에 네이버로 로그인할 때도 이 계정을 써요 **",
    );
    await expect(
      naver.getByRole("region", { name: "알아 둘 점" }).getByRole("listitem"),
    ).toHaveText("알아 둘 **한 줄**");
    expect(await safetyIds(naver)).toEqual([
      "CREDENTIALS_SEALED",
      "PAYMENT",
      "COOKIES_IN_PROFILE",
      "PROVIDER_PERSON_STEPS",
    ]);
  });

  await test.step("지금 칸 위에 할 수 있는 일, 알아 둘 점, 안전하게 지키는 방법을 차례로 보인다", async () => {
    const row = await openRow(page, "쿠팡");
    const guide = row.getByTestId("saved-login-guide");
    await expect(guide.getByRole("heading", { level: 3 })).toHaveText([
      "할 수 있는 일",
      "알아 둘 점",
      "안전하게 지키는 방법",
    ]);
    const ability = guide.getByTestId("saved-login-ability");
    await expect(ability).toContainText("쿠팡");
    await expect(ability.locator("strong")).toHaveText("찾고");
    await expect(ability.getByRole("listitem")).toHaveCount(2);
    await expect(ability).not.toContainText("**");
    await expect(
      guide.getByRole("region", { name: "알아 둘 점" }),
    ).toContainText(
      "쿠팡은 약관으로 AI 접속을 금지해 계정 이용이 제한될 수 있어요",
    );
    expect(await safetyIds(guide)).toEqual([
      "CREDENTIALS_SEALED",
      "PAYMENT",
      "COOKIES_IN_PROFILE",
    ]);
    // 설명은 지금 칸(아이디, 저장한 때) 위에 있다
    const guideBox = await guide.boundingBox();
    const idBox = await row.getByText("아이디", { exact: true }).boundingBox();
    expect(guideBox && idBox && guideBox.y < idBox.y).toBe(true);
  });

  await test.step("요약이 없는 사이트는 공통 글을 보이고 알아 둘 점 절이 없다", async () => {
    const row = await openRow(page, "shop.example");
    const guide = row.getByTestId("saved-login-guide");
    await expect(guide.getByTestId("saved-login-ability")).toHaveText(
      "내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요",
    );
    await expect(guide.getByText("알아 둘 점")).toHaveCount(0);
  });

  await test.step("간편인증 줄은 서버가 고른 간편인증 글과 안전 줄만 보인다", async () => {
    const row = await openRow(page, "정부24 간편인증");
    const guide = row.getByTestId("saved-login-guide");
    await expect(guide.getByTestId("saved-login-ability")).toContainText(
      "간편인증 화면에 저장한 본인 정보를 넣고",
    );
    expect(await safetyIds(guide)).toEqual([
      "IDENTITY_SEALED",
      "IDENTITY_THIS_SITE",
      "AUTH_APP_BY_PERSON",
    ]);
  });

  // 줄을 모두 펼친 뒤에도 비밀번호 칸이 없다
  await expect(section.locator('input[type="password"]')).toHaveCount(0);
});

test("저장한 로그인의 긴 이름과 긴 도메인은 끝까지 보이고 화면 밖으로 넘치지 않는다 @both", async ({
  page,
}) => {
  const site = `${"long-login-domain-".repeat(3)}end.example`;
  const siteName = "가".repeat(64);
  await fakeRoutes(page, {
    available: true,
    items: [item(site, siteName)],
    deleted: [],
  });
  await page.goto("/connections");
  const row = page.getByRole("main").getByTestId("saved-login");
  for (const text of [siteName, site]) {
    const shown = row.getByText(text, { exact: true });
    await expect(shown).toBeVisible();
    const box = await shown.boundingBox();
    const frame = await row.boundingBox();
    expect(box!.x).toBeGreaterThanOrEqual(frame!.x);
    expect(box!.x + box!.width).toBeLessThanOrEqual(frame!.x + frame!.width);
  }
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
});

test("스위치와 로그인 방식, 끊기는 누른 줄만 바꾸고 끊은 줄은 지운 로그인의 기록에 남는다 @both", async ({
  page,
}) => {
  await fakeRoutes(page, {
    available: true,
    items: [
      item("naver.com", "네이버"),
      item("oliveyoung.co.kr", "올리브영", { username: "", method: KAKAO }),
      item("card.example", "예시카드", {
        username: "",
        method: { kind: "CODE", label: null, name: null, options: [] },
      }),
      item("musinsa.com", "무신사", {
        username: "",
        method: KAKAO,
        enabled: false,
      }),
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
  });
  /** 정부24 에 보낸 변경이다. `kind` 없이 보내면 로그인 줄이 바뀐다(chat-service-connection 스펙 REQ17). */
  const calls: string[] = [];
  page.on("request", (request) => {
    const url = new URL(request.url());
    if (url.pathname === "/api/browser/saved-logins/gov.kr")
      calls.push(
        `${request.method()} gov.kr ${url.searchParams.get("kind") ?? "LOGIN"}`,
      );
  });
  await page.goto("/connections");
  const section = page.getByRole("main");

  await test.step("끈 사이트를 끊으면 지운 기록에 꺼진 채 남아 다시 켤 수 있다", async () => {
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
    await expect(
      section.getByTestId("saved-login").filter({ hasText: "naver.com" }),
    ).toHaveCount(0);

    const deleted = section
      .getByTestId("deleted-saved-login")
      .filter({ hasText: "네이버" });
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

  await test.step("간편 로그인 줄은 아이디 없이 방식을 보이고 바꾸거나 지운다", async () => {
    const row = await openRow(page, "올리브영");
    const method = row.getByTestId("saved-login-method");
    await expect(method).toContainText("카카오로 로그인");
    // 아이디와 비밀번호가 없는 줄이라 아이디 칸이 없다. 「끊기」 는 방식까지 함께 지우므로 이 줄에도 있다
    // 안전 줄의 「아이디와 비밀번호는…」 은 서버가 고른 글이라 칸 이름만 본다
    await expect(row.getByText("아이디", { exact: true })).toHaveCount(0);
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
    await expect(row).toHaveCount(0);
    await expect(
      section
        .getByTestId("deleted-saved-login")
        .filter({ hasText: "올리브영" }),
    ).toHaveCount(1);
  });

  await test.step("앱에 코드를 넣어 로그인한 줄은 아이디 칸 없이 방식을 보이고 지울 수 있다", async () => {
    const row = await openRow(page, "예시카드");
    const method = row.getByTestId("saved-login-method");
    await expect(row).toContainText("로그인 방식 기억함");
    await expect(row).not.toContainText("로그인 저장됨");
    await expect(method).toContainText("앱에 코드 넣기로 로그인");
    await expect(row.getByText("아이디", { exact: true })).toHaveCount(0);
    await clickAndWaitForResponse(
      page,
      method.getByRole("button", { name: "예시카드 로그인 방식 지우기" }),
      "PATCH",
      /^\/api\/browser\/saved-logins\/card\.example$/,
    );
    await expect(row).toHaveCount(0);
  });

  await test.step("꺼진 줄의 방식은 흐리게 보이고 바꾸기 없이 지우기만 둔다", async () => {
    const row = await openRow(page, "무신사");
    const method = row.getByTestId("saved-login-method");

    await expect(method).toContainText("꺼져 있어 쓰지 않아요");
    await expect(method.getByText("카카오로 로그인")).toHaveClass(/opacity-50/);
    await expect(
      method.getByRole("button", { name: "방식 바꾸기" }),
    ).toHaveCount(0);
    await expect(
      method.getByRole("button", { name: "무신사 로그인 방식 지우기" }),
    ).toBeEnabled();
  });

  await test.step("간편인증 줄은 이름과 휴대폰 뒤 네 자리, 앱만 보이고 그 줄만 바뀐다", async () => {
    const rows = section
      .getByTestId("saved-login")
      .filter({ hasText: "정부24" });
    await expect(rows).toHaveCount(2);
    const auth = rows.filter({ hasText: "정부24 간편인증" });
    await expect(auth).toHaveCount(1);
    await auth.locator("[aria-expanded=false]").click();
    await expect(auth).toContainText("김합성");
    await expect(auth).toContainText("뒤 네 자리 5678");
    await expect(auth).toContainText("네이버");
    await expect(auth.getByText("아이디", { exact: true })).toHaveCount(0);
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
    await expect(
      section
        .getByTestId("deleted-saved-login")
        .filter({ hasText: "정부24 간편인증" }),
    ).toHaveCount(1);
  });
});

test("끊기를 거절하거나 쿠키 삭제가 실패하면 이유를 보이고, 남은 쿠키는 다시 지우며, 기능이 꺼져도 목록은 보인다", async ({
  page,
}) => {
  await test.step("사람이 쥐었거나 로그인 중이라 거절하면 목록은 그대로다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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

  await test.step("쿠키 삭제가 실패하면 오류를 보이고 지운 기록으로 옮긴다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
    await expect(
      main.getByRole("heading", { name: "저장한 로그인" }),
    ).toHaveCount(0);
    await expect(main.getByTestId("deleted-saved-login")).toContainText(
      "이 사이트의 쿠키 삭제가 남았어요",
    );
  });

  await test.step("남은 쿠키는 다시 열어도 지울 수 있고 끝나면 안내가 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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

  await test.step("기능이 꺼졌으면 안내를 보이고 목록은 그대로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
});

test("줄을 다시 펼치면 설명을 다시 받고, 다시 받기가 실패하거나 응답에 설명이 없으면 앞 글을 그대로 둔다", async ({
  page,
}) => {
  await test.step("고친 요약을 보이고 실패하면 앞 글을 둔다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 펼칠 때 다시 받지 않거나, 실패한 응답으로 글을 지우거나, 다른 줄의 스위치 값을 되돌리면 깨진다(connection-guide spec REQ5, DECISION7). */
    const state: FakeSavedLogins = {
      available: true,
      items: [
        item("oliveyoung.co.kr", "올리브영", {
          guide: {
            ...PLAIN_GUIDE,
            abilities: [{ name: "올리브영", text: "상품을 찾아요" }],
          },
        }),
        item("naver.com", "네이버"),
      ],
      deleted: [],
    };
    await fakeRoutes(page, state);
    let fail = false;
    await page.route("**/api/browser/saved-logins", (route) =>
      fail
        ? json(route, { code: "INTERNAL_ERROR", message: "x" }, 500)
        : route.fallback(),
    );
    await page.goto("/connections");
    const row = await openRow(page, "올리브영");
    const ability = row.getByTestId("saved-login-ability");
    await expect(ability).toContainText("상품을 찾아요");
    const toggle = row.locator("[aria-expanded=true]");

    // 화면을 연 채 관리자가 요약을 고쳤다. 화면의 네이버 스위치 값은 서버와 다르게 둔다
    state.items[0]!.guide = {
      ...PLAIN_GUIDE,
      abilities: [{ name: "올리브영", text: "고친 요약이에요" }],
    };
    state.items[1]!.enabled = false;
    await toggle.click();
    const reread = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/browser/saved-logins",
    );
    await row.locator("[aria-expanded=false]").click();
    await reread;
    await expect(ability).toContainText("고친 요약이에요");
    // 다른 줄은 다시 받은 목록으로 바꾸지 않는다
    await openRow(page, "네이버");
    await expect(
      page.getByRole("switch", { name: "네이버 저장과 자동 다시 로그인" }),
    ).toBeChecked();

    fail = true;
    await row.locator("[aria-expanded=true]").click();
    const failed = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/browser/saved-logins",
    );
    await row.locator("[aria-expanded=false]").click();
    expect((await failed).status()).toBe(500);
    await expect(ability).toContainText("고친 요약이에요");
    await expect(page.getByRole("main").getByRole("alert")).toHaveCount(0);
  });

  await test.step("설명 칸이 없는 응답이면 설명 영역만 빠진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** backend 보다 web 이 먼저 배포돼 guide 가 없을 때 펼침이 깨지거나, 다시 받은 응답의 빈 guide 로 앞 글을 지우면 깨진다(connection-guide design 「실패와 일관성」). */
    const state: FakeSavedLogins = {
      available: true,
      items: [item("shop.example", "shop.example", { guide: undefined })],
      deleted: [],
    };
    await fakeRoutes(page, state);
    await page.goto("/connections");
    const row = await openRow(page, "shop.example");
    await expect(row.getByText("저장한 때")).toBeVisible();
    await expect(row.getByTestId("saved-login-guide")).toHaveCount(0);
    await expect(page.getByRole("main").getByRole("alert")).toHaveCount(0);

    // 앞 글이 있는 뒤에 다시 받은 응답에 설명이 없으면 앞 글을 그대로 둔다
    state.items[0]!.guide = PLAIN_GUIDE;
    await row.locator("[aria-expanded=true]").click();
    await row.locator("[aria-expanded=false]").click();
    await expect(row.getByTestId("saved-login-ability")).toHaveText(
      "내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요",
    );
    delete state.items[0]!.guide;
    await row.locator("[aria-expanded=true]").click();
    const reread = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/browser/saved-logins",
    );
    await row.locator("[aria-expanded=false]").click();
    await reread;
    await expect(row.getByTestId("saved-login-ability")).toHaveText(
      "내 브라우저로 이 사이트에서 찾고 읽는 일을 도와요",
    );
  });
});

test("늦게 온 설명 조회는 마지막 펼침의 글과 스위치 뒤의 설명을 덮지 않는다", async ({
  page,
}) => {
  await test.step("빠르게 접었다 펼치면 마지막 펼침의 글이 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 늦게 온 앞 응답이 새 글을 덮으면 깨진다(connection-guide design 「화면」). */
    const state: FakeSavedLogins = {
      available: true,
      items: [item("shop.example", "shop.example")],
      deleted: [],
    };
    await fakeRoutes(page, state);
    let calls = 0;
    let releaseSlow: () => void = () => {};
    const slowGate = new Promise<void>((resolve) => {
      releaseSlow = resolve;
    });
    await page.route("**/api/browser/saved-logins", async (route) => {
      calls += 1;
      if (calls === 2) {
        // 첫 펼침의 응답은 옛 글로 늦게 온다
        const old = JSON.parse(JSON.stringify(state)) as FakeSavedLogins;
        await slowGate;
        return json(route, old);
      }
      return route.fallback();
    });
    await page.goto("/connections");
    const row = await openRow(page, "shop.example");
    await expect.poll(() => calls).toBe(2);
    state.items[0]!.guide = {
      ...PLAIN_GUIDE,
      abilities: [{ name: "가게", text: "새 요약이에요" }],
    };
    await row.locator("[aria-expanded=true]").click();
    await row.locator("[aria-expanded=false]").click();
    const ability = row.getByTestId("saved-login-ability");
    await expect(ability).toContainText("새 요약이에요");
    const slow = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/browser/saved-logins",
    );
    releaseSlow();
    await slow;
    await expect(ability).toContainText("새 요약이에요");
  });

  await test.step("조회가 늦는 동안 스위치를 바꾸면 바뀐 뒤 설명이 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 늦게 온 설명 조회가 스위치 응답(바뀐 설명)을 되돌리면 깨진다(rule-68). 간편인증 줄은 스위치에 따라 설명이 달라진다. */
    const on = {
      abilities: [{ name: null, text: "켜진 줄의 설명" }],
      notices: [],
      safety: [],
    };
    const off = {
      abilities: [{ name: null, text: "꺼진 줄의 설명" }],
      notices: [],
      safety: [],
    };
    const state: FakeSavedLogins = {
      available: true,
      items: [item("shop.example", "shop.example", { guide: on })],
      deleted: [],
    };
    await fakeRoutes(page, state);
    let calls = 0;
    let release: () => void = () => {};
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    await page.route("**/api/browser/saved-logins", async (route) => {
      calls += 1;
      if (calls === 2) {
        const before = JSON.parse(JSON.stringify(state)) as FakeSavedLogins;
        await gate;
        return json(route, before);
      }
      return route.fallback();
    });
    await page.route("**/api/browser/saved-logins/shop.example", (route) => {
      state.items[0]!.enabled = false;
      state.items[0]!.guide = off;
      return json(route, state);
    });
    await page.goto("/connections");
    const row = await openRow(page, "shop.example");
    await expect.poll(() => calls).toBe(2);
    await clickAndWaitForResponse(
      page,
      row.getByRole("switch"),
      "PATCH",
      /^\/api\/browser\/saved-logins\/shop\.example$/,
    );
    const ability = row.getByTestId("saved-login-ability");
    await expect(ability).toHaveText("꺼진 줄의 설명");
    const late = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/browser/saved-logins",
    );
    release();
    await late;
    await expect(ability).toHaveText("꺼진 줄의 설명");
  });

  await test.step("스위치 요청 도중 시작한 조회도 바뀐 뒤 설명을 덮지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    /** 변경 도중 시작한 조회가 바뀌기 전 목록으로 바뀐 뒤의 설명을 되돌리면 깨진다(rule-68). */
    const on = {
      abilities: [{ name: null, text: "켜진 줄의 설명" }],
      notices: [],
      safety: [],
    };
    const off = {
      abilities: [{ name: null, text: "꺼진 줄의 설명" }],
      notices: [],
      safety: [],
    };
    const state: FakeSavedLogins = {
      available: true,
      items: [item("shop.example", "shop.example", { guide: on })],
      deleted: [],
    };
    await fakeRoutes(page, state);
    let releasePatch: () => void = () => {};
    const patchGate = new Promise<void>((resolve) => {
      releasePatch = resolve;
    });
    let releaseRead: () => void = () => {};
    const readGate = new Promise<void>((resolve) => {
      releaseRead = resolve;
    });
    let calls = 0;
    await page.route("**/api/browser/saved-logins", async (route) => {
      calls += 1;
      if (calls === 3) {
        // 스위치 요청 도중 다시 펼친 조회다. 바뀌기 전 목록을 읽고 늦게 온다
        const before = JSON.parse(JSON.stringify(state)) as FakeSavedLogins;
        await readGate;
        return json(route, before);
      }
      return route.fallback();
    });
    await page.route(
      "**/api/browser/saved-logins/shop.example",
      async (route) => {
        await patchGate;
        state.items[0]!.enabled = false;
        state.items[0]!.guide = off;
        return json(route, state);
      },
    );
    await page.goto("/connections");
    const row = await openRow(page, "shop.example");
    await expect.poll(() => calls).toBe(2);
    const patched = page.waitForResponse(
      (response) => response.request().method() === "PATCH",
    );
    await row.getByRole("switch").click();
    await row.locator("[aria-expanded=true]").click();
    await row.locator("[aria-expanded=false]").click();
    await expect.poll(() => calls).toBe(3);
    releasePatch();
    await patched;
    const ability = row.getByTestId("saved-login-ability");
    await expect(ability).toHaveText("꺼진 줄의 설명");
    const late = page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === "/api/browser/saved-logins",
    );
    releaseRead();
    await late;
    await expect(ability).toHaveText("꺼진 줄의 설명");
  });
});
