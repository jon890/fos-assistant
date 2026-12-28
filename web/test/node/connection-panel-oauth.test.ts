import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType } from "react";
import {
  answerRequests,
  loadMounted,
  mount,
  type Asked,
  type Screen,
} from "./mounted-screen.ts";
import {
  CONNECTION_DEFAULTS,
  CONNECTOR_DEFAULTS,
} from "../browser/connector-fixture.ts";

/**
 * 연결 하나의 화면이 연결한 방식과 해제 결과를 어떤 글로 알리는지 실제 부품으로 본다(단추 연결 스펙 REQ3-REQ8).
 * 단추로 서비스 화면에 갔다 돌아오는 것과 칸을 펼치는 것은 connector-oauth.spec.ts 가 본다.
 */

const { ConnectorConnectionPanel } = loadMounted<{
  ConnectorConnectionPanel: ComponentType<Record<string, unknown>>;
}>("src/components/connector/connector-connection-panel.tsx");

const ID = "oauth-demo";
const SETTINGS = "https://github.com/settings/applications";
const INSTALL = "https://github.com/settings/installations";
const field = (key: string, label: string, extra: object) => ({
  key,
  label,
  description: null,
  secret: false,
  required: true,
  pattern: null,
  hasOptions: false,
  autoSelectSingle: false,
  ...extra,
});
const connector = (tokenRequired: boolean) => ({
  ...CONNECTOR_DEFAULTS,
  id: ID,
  title: "검사용 커리어",
  description: "단추 연결 검사용 플러그인입니다.",
  myStatus: "DISCONNECTED",
  available: true,
  bindings: [],
  tools: [],
  fields: [
    field("repo", "저장소", {}),
    field("github_token", "GitHub token", {
      secret: true,
      required: tokenRequired,
    }),
  ],
  oauth: {
    provider: "github",
    ready: true,
    fields: ["github_token"],
    settingsUrl: SETTINGS,
    installSettingsUrl: INSTALL,
  },
});
const DISCONNECTED = {
  ...CONNECTION_DEFAULTS,
  connectorId: ID,
  status: "DISCONNECTED",
  secretPrefixes: {},
  values: {},
  checkedAt: null,
  bindings: [],
  undeclaredTools: 0,
};
const CONNECTED = {
  ...DISCONNECTED,
  status: "READY",
  values: { repo: "me/site" },
  checkedAt: "2026-11-21T01:00:00Z",
  auth: { method: "oauth", provider: "github", reconnectRequired: false },
};

async function open(
  t: TestContext,
  connection: object,
  { tokenRequired = true, removed = DISCONNECTED as object } = {},
) {
  const asked = answerRequests(t, ({ method, path }) =>
    path === "/api/connectors"
      ? [connector(tokenRequired)]
      : method === "DELETE"
        ? removed
        : connection,
  );
  const screen = await mount(
    t,
    createElement(ConnectorConnectionPanel, {
      id: ID,
      admin: false,
      oauthResult: null,
    }),
  );
  return { asked, screen };
}

test("단추 연결을 해제하면 허락 취소 결과에 맞는 안내를 보인다", async (t) => {
  const release = async (t: TestContext, extra: object) => {
    const { asked, screen } = await open(t, CONNECTED, {
      removed: {
        ...DISCONNECTED,
        oauthRevoke: {
          status: "failed",
          settingsUrl: SETTINGS,
          installSettingsUrl: INSTALL,
          ...extra,
        },
      },
    });
    assert.equal(screen.one("connection-status").text, "연결됨");
    await screen.click("연결 해제");
    assert.deepEqual(
      asked.filter(({ method }) => method === "DELETE").map(({ path }) => path),
      [`/api/connections/${ID}`],
    );
    assert.equal(screen.one("connection-status").text, "연결 안 됨");
    return screen.one("oauth-revoke");
  };
  await t.test("허락 취소 실패면 직접 거두는 링크", async (t) => {
    const notice = await release(t, {});
    assert.match(notice.text, /GitHub 설정에서 앱 허락을 직접 거둬 주세요\./);
    assert.equal(notice.links("GitHub 설정 열기")[0]!.attr("href"), SETTINGS);
    assert.equal(notice.links("앱 설치 화면 열기")[0]!.attr("href"), INSTALL);
  });
  await t.test("같은 앱을 쓰는 다른 연결이 있으면 링크 없이", async (t) => {
    const notice = await release(t, { sharedApp: true });
    assert.equal(
      notice.text,
      "다른 연결이 같은 앱을 쓰고 있어 GitHub 의 앱 허락은 남겼어요.",
    );
    assert.equal(notice.tags("a").length, 0);
  });
});

test("해제하면 비서 쪽에 남은 로그인을 알리고 지우는 화면으로 가는 링크만 준다", async (t) => {
  const release = async (t: TestContext, extra: object) => {
    const { asked, screen } = await open(t, CONNECTED, {
      removed: { ...DISCONNECTED, ...extra },
    });
    assert.equal(screen.all("browser-login-remains").length, 0);
    await screen.click("연결 해제");
    // 로그인을 저절로 지우지 않는다. 지우는 요청은 연결 해제 하나뿐이다.
    assert.deepEqual(
      asked.filter(({ method }) => method !== "GET").map(({ path }) => path),
      [`/api/connections/${ID}`],
    );
    return screen;
  };
  const remains = {
    status: "REMAINS",
    siteNames: ["GitHub"],
    browserEnabled: true,
  };
  await t.test("저장한 로그인이 남음", async (t) => {
    const screen = await release(t, { browserLogin: remains });
    const notice = screen.one("browser-login-remains");
    assert.match(notice.text, /^비서에 저장한 GitHub 로그인은 남아 있어요\./);
    assert.equal(
      notice.links("저장한 로그인에서 끊기")[0]!.attr("href"),
      "/connections#saved-logins-title",
    );
  });
  await t.test("남았는지 모름", async (t) => {
    const screen = await release(t, {
      browserLogin: { status: "UNKNOWN", siteNames: [], browserEnabled: true },
    });
    const notice = screen.one("browser-login-remains");
    assert.match(notice.text, /로그인이 남아 있는지는 알 수 없어요\./);
    assert.equal(
      notice.links("브라우저 로그인 관리")[0]!.attr("href"),
      "/connections#browser",
    );
    assert.equal(
      notice.links("저장한 로그인 확인")[0]!.attr("href"),
      "/connections#saved-logins-title",
    );
  });
  await t.test("남았는지 모르고 브라우저 기능이 꺼짐", async (t) => {
    const screen = await release(t, {
      browserLogin: { status: "UNKNOWN", siteNames: [], browserEnabled: false },
    });
    const notice = screen.one("browser-login-remains");
    assert.equal(notice.links("저장한 로그인 확인").length, 1);
    assert.equal(notice.links("브라우저 로그인 관리").length, 0);
  });
  await t.test("남지 않음", async (t) => {
    const screen = await release(t, {
      browserLogin: { status: "NONE", siteNames: [], browserEnabled: true },
    });
    assert.equal(screen.all("browser-login-remains").length, 0);
  });
  await t.test("서비스 쪽 허락 취소까지 실패함", async (t) => {
    const screen = await release(t, {
      browserLogin: remains,
      oauthRevoke: {
        status: "failed",
        settingsUrl: SETTINGS,
        installSettingsUrl: null,
      },
    });
    assert.match(screen.one("oauth-revoke").text, /직접 거둬 주세요/);
    assert.match(screen.one("browser-login-remains").text, /남아 있어요/);
  });
});

test("연결마다 연결한 방식과 다시 연결 안내를 보이고 칸 값은 보이지 않는다", async (t) => {
  // 선택 token 칸을 비운 채 직접 입력으로 등록한 연결이다. 선언에서 빠진 옛 칸의 앞부분 기록이 남아 있다(커리어 연결의 운영 재현).
  const manual = {
    ...DISCONNECTED,
    status: "READY",
    values: { repo: "me/site" },
    secretPrefixes: { token: "abcd" },
    checkedAt: "2026-11-21T01:00:00Z",
  };
  const optional = { tokenRequired: false };
  await t.test("선택 칸을 비운 직접 입력", async (t) => {
    const { screen } = await open(t, manual, optional);
    assert.equal(screen.one("connection-status").text, "연결됨");
    assert.doesNotMatch(screen.text, /입력 안 함/);
    assert.equal(screen.all("connection-method").length, 0);
    assert.equal(screen.buttons("GitHub 으로 연결").length, 1);
  });
  await t.test("선택 칸을 넣은 직접 입력", async (t) => {
    const { screen } = await open(
      t,
      { ...manual, secretPrefixes: { github_token: "gith" } },
      optional,
    );
    assert.equal(screen.one("connection-status").text, "연결됨");
    assert.equal(screen.one("connection-method").text, "직접 입력함");
    assert.doesNotMatch(screen.text, /GitHub token:|gith\b|me\/site/);
  });
  await t.test("단추로 연결했지만 끊김", async (t) => {
    const { screen } = await open(
      t,
      {
        ...CONNECTED,
        status: "PENDING",
        auth: { method: "oauth", provider: "github", reconnectRequired: true },
      },
      optional,
    );
    assert.equal(screen.one("connection-status").text, "준비 중");
    assert.equal(screen.one("connection-method").text, "단추로 연결함");
    assert.match(screen.text, /GitHub 연결이 끊겼어요\. 다시 연결해 주세요\./);
    assert.equal(screen.buttons("GitHub 으로 다시 연결").length, 1);
  });
});

/** 입력 칸 없이 단추로만 연결하는 플러그인의 화면이다. */
async function openButtonOnly(
  t: TestContext,
  connection: object,
  {
    ready = true,
    admin = false,
    fields = [] as object[],
    oauthResult = null as { outcome: string; reason: string | null } | null,
    answer = (() => undefined) as (asked: Asked) => unknown,
  } = {},
) {
  const asked = answerRequests(t, (request) =>
    request.path === "/api/connectors"
      ? [
          {
            ...connector(true),
            fields,
            oauth: {
              provider: "google",
              ready,
              fields: [],
              settingsUrl: "https://myaccount.google.com/connections",
              installSettingsUrl: null,
            },
          },
        ]
      : (answer(request) ?? connection),
  );
  const screen = await mount(
    t,
    createElement(ConnectorConnectionPanel, {
      id: ID,
      admin,
      oauthResult,
    }),
  );
  return { asked, screen };
}
const GOOGLE = { method: "oauth", provider: "google" };
const REJECT_START = () =>
  Response.json({ code: "CONNECTOR_UNAVAILABLE" }, { status: 503 });
const noManualEntry = (screen: Screen) => {
  assert.equal(screen.all("manual-entry").length, 0);
  assert.equal(screen.all("connection-edit").length, 0);
  assert.equal(screen.buttons("연결하기").length, 0);
  assert.equal(screen.buttons("값 바꾸기").length, 0);
};

test("입력 칸이 없는 플러그인은 단추만 보이고 빈 값으로 연결을 시작한다", async (t) => {
  const { asked, screen } = await openButtonOnly(t, DISCONNECTED, {
    answer: ({ method }) => (method === "POST" ? REJECT_START() : undefined),
  });
  noManualEntry(screen);
  await screen.click("Google 으로 연결");
  assert.deepEqual(
    asked.filter(({ method }) => method === "POST"),
    [
      {
        method: "POST",
        path: `/api/connections/${ID}/oauth/start`,
        body: { values: {} },
      },
    ],
  );
});

test("입력 칸이 없는 플러그인의 연결이 끊기면 다시 연결 단추만 보이고 빈 값으로 시작한다", async (t) => {
  let code = "CONNECTOR_NOT_CONNECTED";
  const { asked, screen } = await openButtonOnly(
    t,
    {
      ...CONNECTED,
      status: "PENDING",
      values: {},
      auth: { ...GOOGLE, reconnectRequired: true },
    },
    {
      answer: ({ method, path }) =>
        method !== "POST"
          ? undefined
          : path.endsWith("/oauth/start")
            ? REJECT_START()
            : Response.json({ code }, { status: 409 }),
    },
  );
  noManualEntry(screen);
  assert.match(screen.text, /Google 연결이 끊겼어요\. 다시 연결해 주세요\./);
  for (code of [
    "CONNECTOR_NOT_CONNECTED",
    "CONNECTOR_CREDENTIAL_REJECTED",
    "CONNECTOR_FORBIDDEN",
  ]) {
    await screen.click("연결 다시 확인");
    const [alert] = screen.role("alert");
    assert.match(alert!.text, /다시 연결해 주세요|이 계정의 권한으로는/, code);
  }
  await screen.click("Google 으로 다시 연결");
  assert.deepEqual(asked.at(-1)?.body, { values: {} });
});

test("입력 칸이 없는데 관리자가 앱을 설정하지 않았으면 단추 대신 까닭을 보인다", async (t) => {
  await t.test("MEMBER 는 관리자에게 부탁하라는 안내", async (t) => {
    const { screen } = await openButtonOnly(t, DISCONNECTED, { ready: false });
    noManualEntry(screen);
    assert.equal(screen.buttons("Google 으로 연결").length, 0);
    assert.match(
      screen.one("oauth-connect").text,
      /관리자에게 부탁해 주세요\./,
    );
  });
  await t.test("관리자는 서버 비밀값 안내", async (t) => {
    const { screen } = await openButtonOnly(t, DISCONNECTED, {
      ready: false,
      admin: true,
    });
    noManualEntry(screen);
    assert.match(
      screen.one("oauth-connect").text,
      /Google 앱이 아직 설정되지 않아 연결할 수 없어요\. 서버 비밀값에서 앱을 설정해 주세요\./,
    );
    assert.equal(
      screen.links("서버 비밀값 열기")[0]!.attr("href"),
      "/admin/secrets",
    );
    assert.doesNotMatch(screen.text, /관리자에게 부탁/);
  });
  for (const admin of [false, true])
    await t.test(
      `끊긴 연결에서 ${admin ? "관리자" : "MEMBER"} 에게 다시 연결하라고 하지 않음`,
      async (t) => {
        const { screen } = await openButtonOnly(
          t,
          {
            ...CONNECTED,
            status: "PENDING",
            values: {},
            auth: { ...GOOGLE, reconnectRequired: true },
          },
          { ready: false, admin },
        );
        noManualEntry(screen);
        assert.match(
          screen.one("oauth-connect").text,
          /Google 연결이 끊겼어요\./,
        );
        assert.doesNotMatch(screen.text, /다시 연결해 주세요/);
        assert.equal(screen.buttons("Google 으로 다시 연결").length, 0);
      },
    );
});

test("입력 칸이 없는 플러그인도 서비스 화면에서 돌아온 결과를 같은 자리에 보이고 다시 시도는 빈 값으로 시작한다", async (t) => {
  // 화면이 결과 검색어를 지운 주소를 모은다. 이 문서 대역에는 주소 기록이 없다.
  const cleaned: string[] = [];
  Object.defineProperty(globalThis, "history", {
    configurable: true,
    value: {
      replaceState: (_: unknown, __: string, url: string) =>
        void cleaned.push(url),
    },
  });
  t.after(() => Reflect.deleteProperty(globalThis, "history"));
  for (const [outcome, reason, message] of [
    ["DENIED", null, /연결하지 않았어요/],
    ["SCOPE_DENIED", null, /요청한 권한을 모두 허락해야 연결돼요/],
    [
      "VERIFY_FAILED",
      "CONNECTOR_CREDENTIAL_REJECTED",
      /연결을 확인하지 못했어요\. 다시 연결해 주세요\./,
    ],
  ] as const)
    await t.test(outcome, async (t) => {
      const { asked, screen } = await openButtonOnly(t, DISCONNECTED, {
        oauthResult: { outcome, reason },
        answer: ({ method }) =>
          method === "POST" ? REJECT_START() : undefined,
      });
      noManualEntry(screen);
      assert.match(screen.one("oauth-result").text, message);
      assert.equal(screen.one("connection-status").text, "연결 안 됨");
      await screen.click("다시 시도");
      assert.deepEqual(asked.at(-1), {
        method: "POST",
        path: `/api/connections/${ID}/oauth/start`,
        body: { values: {} },
      });
    });
  await t.test("CONNECTED", async (t) => {
    const { screen } = await openButtonOnly(
      t,
      {
        ...CONNECTED,
        values: {},
        auth: { ...GOOGLE, reconnectRequired: false },
      },
      { oauthResult: { outcome: "CONNECTED", reason: null } },
    );
    noManualEntry(screen);
    assert.equal(screen.one("oauth-result").text, "Google 으로 연결했어요.");
    assert.equal(screen.one("connection-status").text, "연결됨");
    assert.equal(screen.one("connection-method").text, "단추로 연결함");
  });
  assert.deepEqual(cleaned, Array(4).fill(`/connections/${ID}`));
});

test("단추가 대신하지 않는 칸만 있는 플러그인은 그 칸과 단추를 보이고 직접 입력은 두지 않는다", async (t) => {
  const { asked, screen } = await openButtonOnly(t, DISCONNECTED, {
    fields: [field("folder", "폴더", { required: false })],
  });
  noManualEntry(screen);
  assert.equal(screen.tags("input").length, 1);
  assert.equal(screen.buttons("Google 으로 연결").length, 1);
  // 칸에서 Enter 를 눌러 폼이 제출돼도 값을 저장하지 않는다.
  await screen.submit();
  assert.equal(asked.filter(({ method }) => method !== "GET").length, 0);
});
