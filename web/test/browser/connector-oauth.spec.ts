import {
  CONNECTION_DEFAULTS,
  CONNECTOR_DEFAULTS,
} from "./connector-fixture.ts";
import { expect, setSession, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";

/** 단추 연결(OAuth)의 연결 화면과 돌아오는 화면(단추 연결 스펙 REQ3-REQ8). Control Plane 응답은 고정한다. */

const ID = "oauth-demo";
const AUTHORIZE =
  "https://github.com/apps/oauth-demo/installations/new?state=s";
const SETTINGS = "https://github.com/settings/applications";
const INSTALL = "https://github.com/settings/installations";

function connector(
  oauth: Record<string, unknown> | null,
  tokenRequired = true,
) {
  return {
    ...CONNECTOR_DEFAULTS,
    id: ID,
    title: "검사용 커리어",
    description: "단추 연결 검사용 플러그인입니다.",
    myStatus: "DISCONNECTED",
    available: true,
    bindings: [],
    tools: [],
    fields: [
      {
        key: "repo",
        label: "저장소",
        description: null,
        secret: false,
        required: true,
        pattern: null,
        hasOptions: false,
        autoSelectSingle: false,
      },
      {
        key: "github_token",
        label: "GitHub token",
        description: null,
        secret: true,
        required: tokenRequired,
        pattern: null,
        hasOptions: false,
        autoSelectSingle: false,
      },
    ],
    oauth,
  };
}

const OAUTH = {
  provider: "github",
  ready: true,
  fields: ["github_token"],
  settingsUrl: SETTINGS,
  installSettingsUrl: INSTALL,
};

const disconnected = {
  ...CONNECTION_DEFAULTS,
  connectorId: ID,
  status: "DISCONNECTED",
  secretPrefixes: {},
  values: {},
  checkedAt: null,
  bindings: [],
  undeclaredTools: 0,
};
const connected = {
  ...disconnected,
  status: "READY",
  values: { repo: "me/site" },
  checkedAt: "2026-11-21T01:00:00Z",
  auth: { method: "oauth", provider: "github", reconnectRequired: false },
};

type Page = import("@playwright/test").Page;

/** 돌려준 객체의 값을 바꾸면 다음 읽기부터 그 응답을 준다. */
async function serve(
  page: Page,
  connection: Record<string, unknown>,
  {
    oauth = OAUTH,
    tokenRequired = true,
  }: { oauth?: Record<string, unknown>; tokenRequired?: boolean } = {},
) {
  const state = { connection, removed: disconnected as object };
  await page.route("**/api/connectors", (route) =>
    route.fulfill({ json: [connector(oauth, tokenRequired)] }),
  );
  await page.route(`**/api/connections/${ID}`, (route) =>
    route.fulfill({
      json:
        route.request().method() === "DELETE"
          ? state.removed
          : state.connection,
    }),
  );
  return state;
}

/** 단추가 보낸 시작 요청을 모으고 GitHub 화면을 대신한다. */
async function serveGithub(page: Page) {
  const starts: unknown[] = [];
  await page.route(`**/api/connections/${ID}/oauth/start`, (route) => {
    starts.push(route.request().postDataJSON());
    return route.fulfill({ json: { authorizeUrl: AUTHORIZE } });
  });
  await page.route("https://github.com/**", (route) =>
    route.fulfill({ contentType: "text/html", body: "<p>GitHub 대역</p>" }),
  );
  return starts;
}

/** 돌아온 뒤의 마무리 요청에 그 결과로 답하고 보낸 본문을 모은다. */
async function serveComplete(
  page: Page,
  outcome: string,
  connectorId: string | null = ID,
) {
  const completed: unknown[] = [];
  await page.route("**/api/connections/oauth/complete", (route) => {
    completed.push(route.request().postDataJSON());
    return route.fulfill({
      json: { outcome, connectorId, authorizeUrl: null, reason: null },
    });
  });
  return completed;
}

test("단추 연결은 칸을 되살려 다시 시작하고 해제와 방식, 실패를 알리며 관리자 안내는 관리자에게만 보인다 @both", async ({
  page,
  context,
  isolatedMember,
}, testInfo) => {
  await test.step("단추는 단추 밖 칸만 보내고, 거절하고 돌아오면 까닭과 함께 넣었던 칸이 되살아나 같은 값으로 다시 시작한다", async () => {
    await serve(page, disconnected);
    const starts = await serveGithub(page);
    const completed = await serveComplete(page, "DENIED");
    await page.goto(`/connections/${ID}`);

    const button = page.getByRole("button", { name: "GitHub 으로 연결" });
    await expect(button).toBeDisabled();
    await expect(page.getByLabel("GitHub token", { exact: true })).toBeHidden();
    await page.getByLabel("저장소", { exact: true }).fill(" me/site ");
    await button.click();
    await page.waitForURL(AUTHORIZE);
    expect(starts).toEqual([{ values: { repo: "me/site" } }]);

    await page.goto("/connections/oauth/callback?error=access_denied&state=s");
    const result = page.getByTestId("oauth-result");
    await expect(result).toContainText("연결하지 않았어요");
    // 연결 화면은 에이전트 번호를 읽지 않는다(spec single-chat-ui DECISION54). 결과 검색어를 지운 주소로 남는다.
    await expect(page).toHaveURL(new RegExp(`/connections/${ID}$`));
    expect(completed).toEqual([
      { state: "s", code: null, error: "access_denied", setupAction: null },
    ]);
    await expect(page.getByLabel("저장소", { exact: true })).toHaveValue(
      "me/site",
    );
    await result.getByRole("button", { name: "다시 시도" }).click();
    await page.waitForURL(AUTHORIZE);
    expect(starts).toEqual([
      { values: { repo: "me/site" } },
      { values: { repo: "me/site" } },
    ]);
  });

  await test.step("연결하고 돌아오면 연결됨과 저장소 바꾸기 링크를 보이고, 다시 연결은 저장된 값으로 시작한다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await serve(page, connected);
    // 앞 조건이 이 탭에 남긴 입력값이 있으면 저장된 값을 쓰지 않아도 통과한다. 앱 주소를 열어 지우고 시작한다.
    await page.goto(`/connections/${ID}`);
    await page.evaluate(() => sessionStorage.clear());
    const starts = await serveGithub(page);
    await serveComplete(page, "CONNECTED");
    await page.goto(
      "/connections/oauth/callback?code=c&state=s&setup_action=install",
    );

    await expect(page.getByTestId("oauth-result")).toHaveText(
      "GitHub 으로 연결했어요.",
    );
    await expect(page.getByTestId("connection-status")).toHaveText("연결됨");
    await expect(page.getByTestId("connection-method")).toHaveText(
      "단추로 연결함",
    );
    await expect(page.getByText(/GitHub token:/)).toHaveCount(0);
    await expect(
      page.getByRole("link", { name: "GitHub 에서 저장소 바꾸기" }),
    ).toHaveAttribute("href", INSTALL);

    await page.getByRole("button", { name: "GitHub 으로 다시 연결" }).click();
    await page.waitForURL(AUTHORIZE);
    expect(starts).toEqual([{ values: { repo: "me/site" } }]);
  });

  await test.step("어느 플러그인인지 알 수 없는 결과는 돌아오는 화면에 까닭을 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await serveComplete(page, "INVALID_STATE", null);
    await page.goto("/connections/oauth/callback?code=c&state=forged");
    await expect(page.getByTestId("oauth-callback")).toContainText(
      "연결 요청이 만료됐거나",
    );
    await expect(
      page.getByRole("link", { name: "외부 서비스 연결로 돌아가기" }),
    ).toBeVisible();
  });

  await test.step("단추 연결을 해제하면 허락 취소 결과에 따라 직접 거두는 안내나 허락을 남겼다는 안내를 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const state = await serve(page, connected);
    const notice = page.getByTestId("oauth-revoke");
    const release = async (extra: object) => {
      state.removed = {
        ...disconnected,
        oauthRevoke: {
          status: "failed",
          settingsUrl: SETTINGS,
          installSettingsUrl: INSTALL,
          ...extra,
        },
      };
      await page.goto(`/connections/${ID}`);
      await clickAndWaitForResponse(
        page,
        page.getByRole("button", { name: "연결 해제" }),
        "DELETE",
        new RegExp(`^/api/connections/${ID}$`),
      );
      await expect(page.getByTestId("connection-status")).toHaveText(
        "연결 안 됨",
      );
    };
    await test.step("허락 취소 실패", async () => {
      await release({});
      await expect(notice).toContainText(
        "GitHub 설정에서 앱 허락을 직접 거둬 주세요.",
      );
      await expect(
        notice.getByRole("link", { name: "GitHub 설정 열기" }),
      ).toHaveAttribute("href", SETTINGS);
      await expect(
        notice.getByRole("link", { name: "앱 설치 화면 열기" }),
      ).toHaveAttribute("href", INSTALL);
    });
    await test.step("같은 앱을 쓰는 다른 연결이 있음", async () => {
      await release({ sharedApp: true });
      await expect(notice).toHaveText(
        "다른 연결이 같은 앱을 쓰고 있어 GitHub 의 앱 허락은 남겼어요.",
      );
      await expect(notice.getByRole("link")).toHaveCount(0);
    });
  });

  await test.step("연결마다 연결한 방식과 다시 연결 안내를 보이고 칸 값은 보이지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 선택 token 칸을 비운 채 직접 입력으로 등록한 연결이다. 선언에서 빠진 옛 칸의 앞부분 기록이 남아 있다(커리어 연결의 운영 재현).
    const manual = {
      ...disconnected,
      status: "READY",
      values: { repo: "me/site" },
      secretPrefixes: { token: "abcd" },
      checkedAt: "2026-11-21T01:00:00Z",
    };
    const state = await serve(page, manual, { tokenRequired: false });
    const status = page.getByTestId("connection-status");
    const method = page.getByTestId("connection-method");
    const open = async (connection: Record<string, unknown>, label: string) => {
      state.connection = connection;
      await page.goto(`/connections/${ID}`);
      await expect(status).toHaveText(label);
    };
    await test.step("선택 칸을 비운 직접 입력", async () => {
      await open(manual, "연결됨");
      await expect(page.getByText("입력 안 함")).toHaveCount(0);
      await expect(method).toHaveCount(0);
      await expect(
        page.getByRole("button", { name: "GitHub 으로 연결" }),
      ).toBeVisible();
    });
    await test.step("선택 칸을 넣은 직접 입력", async () => {
      await open(
        { ...manual, secretPrefixes: { github_token: "gith" } },
        "연결됨",
      );
      await expect(method).toHaveText("직접 입력함");
      await expect(page.getByText(/GitHub token:/)).toHaveCount(0);
      await expect(page.getByText(/me\/site/)).toHaveCount(0);
    });
    await test.step("단추로 연결했지만 끊김", async () => {
      await open(
        {
          ...connected,
          status: "PENDING",
          auth: {
            method: "oauth",
            provider: "github",
            reconnectRequired: true,
          },
        },
        "준비 중",
      );
      await expect(method).toHaveText("단추로 연결함");
      await expect(
        page.getByText("GitHub 연결이 끊겼어요. 다시 연결해 주세요."),
      ).toBeVisible();
      await expect(
        page.getByRole("button", { name: "GitHub 으로 다시 연결" }),
      ).toBeVisible();
    });
  });

  await test.step("직접 입력을 펼치면 모든 칸을 넣고, 앱이 설정되지 않으면 칸만 보이며 관리자에게만 서버 비밀값 안내를 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const token = page.getByLabel("GitHub token", { exact: true });
    const guide = page.getByText(/서버 비밀값에서 GitHub 앱을 설정하면/);
    await test.step("앱이 설정됨", async () => {
      await serve(page, disconnected);
      await page.goto(`/connections/${ID}`);
      await page.getByText("직접 입력", { exact: true }).click();
      await expect(token).toBeVisible();
      const connect = page.getByRole("button", { name: "연결하기" });
      await expect(connect).toBeDisabled();
      await page.getByLabel("저장소", { exact: true }).fill("me/site");
      await token.fill("ghp_value");
      await expect(connect).toBeEnabled();
      await expect(guide).toHaveCount(0);
    });
    await test.step("앱이 없을 때 관리자", async () => {
      await serve(page, disconnected, { oauth: { ...OAUTH, ready: false } });
      await page.goto(`/connections/${ID}`);
      await expect(token).toBeVisible();
      await expect(
        page.getByRole("button", { name: "GitHub 으로 연결" }),
      ).toHaveCount(0);
      await expect(guide).toHaveText(
        /서버 비밀값에서 GitHub 앱을 설정하면 단추로 연결할 수 있어요\./,
      );
      await expect(
        page.getByRole("link", { name: "서버 비밀값 열기" }),
      ).toHaveAttribute("href", "/admin/secrets");
    });
    await test.step("앱이 없을 때 MEMBER", async () => {
      await setSession(context, isolatedMember);
      await page.goto(`/connections/${ID}`);
      await expect(token).toBeVisible();
      await expect(guide).toHaveCount(0);
    });
  });
});
