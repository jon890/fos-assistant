import type { Route } from "../../node_modules/@playwright/test/index.js";
import { expect, HOME_URL, setSession, test } from "./fixtures.ts";
import { clickAndWaitForResponse, expectAdminPlace } from "./helpers.ts";

/** 관리자 「서버 비밀값」 화면(서버 비밀값 스펙 REQ1-REQ4, REQ6). Control Plane 응답은 고정한다. */

function json(route: Route, body: unknown, status = 200) {
  return route.fulfill({
    status,
    contentType: "application/json",
    body: JSON.stringify(body),
  });
}

const EMPTY_VAPID = {
  set: false,
  publicKey: null,
  subject: null,
  updatedBy: null,
  updatedAt: null,
  deviceCount: 0,
};

const OVERVIEW = { storeAvailable: true, vapid: EMPTY_VAPID };

/** 중계 서명 비밀을 아직 주는 옛 Control Plane 의 응답이다. 웹이 먼저 배포되면 이 응답을 받는다. */
const OLD_OVERVIEW = {
  ...OVERVIEW,
  browserGateway: {
    set: true,
    prefix: "a1b2",
    updatedBy: { id: 1, name: "관리자" },
    updatedAt: "2026-11-20T01:00:00Z",
    gatewayUrlConfigured: true,
    bindingCount: 2,
  },
};

test("서버 비밀값은 KEK 가 없거나 상태를 읽지 못하면 까닭을 알리고 쓰지 않는 줄이 없다 @both", async ({
  page,
}, testInfo) => {
  for (const [name, body] of [
    ["새 Control Plane", OVERVIEW],
    ["옛 Control Plane", OLD_OVERVIEW],
  ] as const)
    await test.step(`${name} 의 응답을 받아도 서버 비밀값 탭에 VAPID 줄이 보이고 쓰지 않는 중계 서명 비밀은 없다`, async () => {
      await page.unrouteAll({ behavior: "ignoreErrors" });
      await page.route("**/api/admin/secrets", (route) => json(route, body));
      await page.goto("/admin/secrets");

      await expectAdminPlace(page, testInfo, "사용자와 자원", "서버 비밀값");
      const row = page.getByTestId("secret-vapid");
      await expect(row.getByText("비어 있음")).toBeVisible();
      await expect(
        row.getByRole("button", { name: "새로 만들기" }),
      ).toBeEnabled();
      await expect(page.getByText(/중계/)).toHaveCount(0);
    });

  await test.step("KEK 가 없으면 단추가 꺼지고 안내가 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.route("**/api/admin/secrets", (route) =>
      json(route, { ...OVERVIEW, storeAvailable: false }),
    );
    await page.goto("/admin/secrets");

    await expect(
      page.getByText("KEK 가 없어 저장할 수 없습니다"),
    ).toBeVisible();
    await expect(
      page
        .getByTestId("secret-vapid")
        .getByRole("button", { name: "새로 만들기" }),
    ).toBeDisabled();
  });

  await test.step("상태를 읽지 못하면 오류 안내가 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await page.route("**/api/admin/secrets", (route) =>
      json(route, { code: "INTERNAL_ERROR", message: "x" }, 500),
    );
    await page.goto("/admin/secrets");

    await expect(
      page.getByText("서버 비밀값을 읽지 못했어요. 화면을 다시 열어 주세요."),
    ).toBeVisible();
  });
});

test("서버 비밀값은 앞부분만 보이고 확인을 거쳐 새로 만들며 MEMBER 역할은 열지 못한다 @both", async ({
  page,
  context,
}) => {
  await test.step("VAPID 키가 있으면 기기 해제 확인 창을 거쳐 새로 만든다", async () => {
    const vapid = {
      set: true,
      publicKey: "BPublicKeyValue",
      subject: "mailto:admin@example.com",
      updatedBy: { id: 1, name: "관리자" },
      updatedAt: "2026-11-20T01:00:00Z",
      deviceCount: 3,
    };
    await page.route("**/api/admin/secrets", (route) =>
      json(route, { ...OVERVIEW, vapid }),
    );
    await page.route("**/api/admin/secrets/vapid/regenerate", (route) =>
      json(route, { storeAvailable: true, vapid, releasedUsers: 2 }),
    );
    await page.goto("/admin/secrets");
    const row = page.getByTestId("secret-vapid");
    await expect(row.getByText("BPublicKeyValue")).toBeVisible();

    await row.getByRole("button", { name: "새로 만들기" }).click();
    const dialog = page.getByRole("alertdialog");
    await expect(
      dialog.getByText(
        "등록된 기기 3대가 모두 해제되고 사용자마다 다시 등록해야 합니다.",
      ),
    ).toBeVisible();
    await clickAndWaitForResponse(
      page,
      dialog.getByRole("button", { name: "새로 만들기" }),
      "POST",
      /^\/api\/admin\/secrets\/vapid\/regenerate$/,
    );
  });

  await test.step("단추 연결 앱 줄은 client ID 와 App 이름을 원문으로, secret 은 앞부분만 보이고 저장하면 세 값을 보낸다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const app = {
      connectorId: "career",
      connectorTitle: "커리어",
      connectorTitles: ["커리어"],
      provider: "github",
      clientId: "Iv1.public",
      appSlug: "career-app",
      set: true,
      prefix: "abcd",
      updatedBy: { id: 1, name: "관리자" },
      updatedAt: "2026-11-21T01:00:00Z",
    };
    const google = {
      ...app,
      connectorId: "gmail",
      connectorTitle: "Gmail",
      connectorTitles: ["Gmail", "캘린더"],
      provider: "google",
      clientId: "shared.public",
      appSlug: null,
    };
    const googleAgent = {
      ...google,
      connectorId: "sheets",
      connectorTitle: "시트",
      connectorTitles: ["시트"],
      provider: "google-agent",
      clientId: null,
      set: false,
      prefix: null,
    };
    const signing = {
      storeAvailable: true,
      set: true,
      updatedBy: null,
      updatedAt: "2026-11-21T01:00:00Z",
      passageConfigured: true,
      connectionCount: 2,
    };
    let saved: unknown;
    await page.route("**/api/admin/secrets", (route) => json(route, OVERVIEW));
    await page.route("**/api/admin/secrets/connector-oauth/apps", (route) =>
      json(route, { storeAvailable: true, apps: [app, google, googleAgent] }),
    );
    await page.route(
      "**/api/admin/secrets/connector-oauth/apps/career",
      (route) => {
        saved = route.request().postDataJSON();
        return json(route, app);
      },
    );
    await page.route("**/api/admin/secrets/connector-oauth/signing", (route) =>
      json(route, signing),
    );
    await page.route(
      "**/api/admin/secrets/connector-oauth/signing/regenerate",
      (route) => json(route, { signing, rewrite: { total: 2, failed: 1 } }),
    );
    await page.goto("/admin/secrets");

    const row = page.getByTestId("secret-oauth-app-career");
    await expect(row.getByText("GitHub 앱(커리어)")).toBeVisible();
    await expect(row.getByText("Iv1.public")).toBeVisible();
    await expect(
      page
        .getByTestId("secret-oauth-app-gmail")
        .getByText("Google 앱(Gmail, 캘린더)"),
    ).toBeVisible();
    await expect(
      page.getByTestId("secret-oauth-app-sheets").getByText("Google 앱(시트)"),
    ).toBeVisible();
    await expect(row.getByText("career-app")).toBeVisible();
    await expect(row.getByText("abcd…")).toBeVisible();
    await row
      .getByLabel("GitHub 앱(커리어) client secret")
      .fill("secret-value");
    await clickAndWaitForResponse(
      page,
      row.getByRole("button", { name: "저장" }),
      "PUT",
      /^\/api\/admin\/secrets\/connector-oauth\/apps\/career$/,
    );
    expect(saved).toEqual({
      clientId: "Iv1.public",
      clientSecret: "secret-value",
      appSlug: "career-app",
    });
    await expect(page.getByText("앱 설정을 저장했어요.")).toBeVisible();
    await expect(row.getByLabel("GitHub 앱(커리어) client secret")).toHaveValue(
      "",
    );

    const signingRow = page.getByTestId("secret-oauth-signing");
    await expect(signingRow.getByText("자동 관리")).toBeVisible();
    await signingRow.getByRole("button", { name: "새로 만들기" }).click();
    const dialog = page.getByRole("alertdialog");
    await expect(
      dialog.getByText(/^단추 연결 2개의 토큰 통로 주소를 다시 써요/),
    ).toBeVisible();
    await clickAndWaitForResponse(
      page,
      dialog.getByRole("button", { name: "새로 만들기" }),
      "POST",
      /^\/api\/admin\/secrets\/connector-oauth\/signing\/regenerate$/,
    );
    await expect(
      page.getByText("단추 연결 1개의 통로 주소를 다시 썼어요."),
    ).toBeVisible();
    await expect(page.getByText(/1개는 다시 쓰지 못했어요/)).toBeVisible();
  });

  await test.step("MEMBER 역할이 서버 비밀값 주소를 열면 홈으로 넘어간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await setSession(context, {
      email: "member@example.com",
      name: "가족 사용자",
    });
    await page.goto("/admin/secrets");
    await expect(page).toHaveURL(HOME_URL);
  });
});
