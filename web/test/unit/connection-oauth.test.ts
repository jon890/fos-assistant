import assert from "node:assert/strict";
import test from "node:test";
import {
  isOAuthOutcome,
  isOAuthReason,
  oauthOutcomeMessage,
  oauthFailureMessage,
  providerName,
  recallOAuthStart,
  rememberOAuthStart,
  safeConnectionExtras,
  safeAuth,
  safeCompletion,
  safeRevoke,
  safeStart,
} from "../../packages/shared/src/lib/connection-oauth.ts";
test("제공자 이름은 화면 이름으로 바꾸고 모르는 이름은 그대로 쓴다", () => {
  assert.equal(providerName("github"), "GitHub");
  assert.equal(providerName("google"), "Google");
  assert.equal(providerName("google-agent"), "Google");
  assert.equal(providerName("toss"), "toss");
  assert.equal(providerName(null), "서비스");
});

test("연결 방식이 없거나 틀리면 직접 입력으로 읽는다", () => {
  const manual = { method: "manual", provider: null, reconnectRequired: false };
  assert.deepEqual(safeAuth(undefined), manual);
  assert.deepEqual(
    safeAuth({ method: "manual", provider: null, reconnectRequired: false }),
    manual,
  );
  assert.deepEqual(safeAuth({ method: "oauth", provider: "Bad Name" }), manual);
  assert.deepEqual(
    safeAuth({ method: "oauth", provider: "github", reconnectRequired: true }),
    {
      method: "oauth",
      provider: "github",
      reconnectRequired: true,
    },
  );
});

test("값을 옮기지 못한 직접 입력 연결은 다시 연결 필요로 읽는다", () => {
  assert.deepEqual(safeAuth({ method: "manual", reconnectRequired: true }), {
    method: "manual",
    provider: null,
    reconnectRequired: true,
  });
  assert.deepEqual(
    safeAuth({ method: "manual", reconnectRequired: "yes" }).reconnectRequired,
    false,
  );
});

test("해제 결과는 두 상태만 받고 https 가 아닌 주소는 버린다", () => {
  assert.equal(safeRevoke(null), null);
  assert.equal(safeRevoke({ status: "unknown" }), null);
  assert.deepEqual(
    safeRevoke({
      status: "failed",
      settingsUrl: "https://github.com/settings/applications",
      installSettingsUrl: "http://example.com/install",
    }),
    {
      status: "failed",
      settingsUrl: "https://github.com/settings/applications",
      installSettingsUrl: null,
      sharedApp: false,
    },
  );
});

test("해제 결과의 같은 앱 건너뜀은 참일 때만 참으로 읽고, 칸이 없으면 거짓이다", () => {
  assert.equal(
    safeRevoke({ status: "failed", sharedApp: true })?.sharedApp,
    true,
  );
  assert.equal(
    safeRevoke({ status: "failed", sharedApp: "true" })?.sharedApp,
    false,
  );
  assert.equal(safeRevoke({ status: "failed" })?.sharedApp, false);
});

test("시작 응답의 로그인 주소는 https 만 받는다", () => {
  assert.deepEqual(
    safeStart({
      authorizeUrl: "https://github.com/apps/x/installations/new?state=s",
    }),
    {
      authorizeUrl: "https://github.com/apps/x/installations/new?state=s",
    },
  );
  assert.throws(() => safeStart({ authorizeUrl: "javascript:alert(1)" }));
  assert.throws(() => safeStart({}));
});

test("돌아온 결과는 정한 값만 받고, 다시 보낼 주소가 없는 REAUTHORIZE 는 거절한다", () => {
  assert.deepEqual(
    safeCompletion({ outcome: "CONNECTED", connectorId: "career", token: "x" }),
    {
      outcome: "CONNECTED",
      connectorId: "career",
      authorizeUrl: null,
      reason: null,
    },
  );
  assert.equal(
    safeCompletion({ outcome: "INVALID_STATE", connectorId: "../x" })
      .connectorId,
    null,
  );
  assert.equal(
    safeCompletion({ outcome: "VERIFY_FAILED", reason: "bad reason" }).reason,
    null,
  );
  assert.throws(() =>
    safeCompletion({ outcome: "REAUTHORIZE", authorizeUrl: null }),
  );
  assert.throws(() => safeCompletion({ outcome: "SOMETHING" }));
});

test("앱이 없어 시작하지 못하면 단추로만 연결하는 플러그인에만 관리자에게 부탁하라고 한다", () => {
  const failure = {
    code: "CONNECTOR_OAUTH_NOT_CONFIGURED",
    message: "값을 직접 입력해 연결해 주세요.",
  };
  const google = { provider: "google", fields: [] as string[] };
  assert.match(
    oauthFailureMessage(google, failure),
    /관리자에게 부탁해 주세요/,
  );
  assert.equal(
    oauthFailureMessage({ ...google, fields: ["client_id"] }, failure),
    failure.message,
  );
  assert.equal(
    oauthFailureMessage(google, { code: "OTHER", message: "다른 까닭" }),
    "다른 까닭",
  );
});

test("단추로만 연결하는 플러그인은 확인에 실패해도 넣은 값을 탓하지 않는다", () => {
  const google = { provider: "google", fields: [] as string[] };
  for (const [code, expected] of [
    ["CONNECTOR_NOT_CONNECTED", "다시 연결해 주세요."],
    ["CONNECTOR_CREDENTIAL_REJECTED", "다시 연결해 주세요."],
    ["CONNECTOR_FORBIDDEN", "이 계정의 권한으로는 쓸 수 없어요."],
  ] as const) {
    assert.equal(
      oauthOutcomeMessage("VERIFY_FAILED", code, google),
      `연결을 확인하지 못했어요. ${expected}`,
    );
  }
  assert.equal(
    oauthOutcomeMessage("VERIFY_FAILED", "CONNECTOR_FORBIDDEN", {
      ...google,
      fields: ["client_id"],
    }),
    "연결을 확인하지 못했어요. 이 값으로는 쓸 수 없어요.",
  );
});

test("결과 검색어는 정한 값만 받는다", () => {
  assert.equal(isOAuthOutcome("DENIED"), true);
  assert.equal(isOAuthOutcome("denied"), false);
  assert.equal(isOAuthReason("CONNECTOR_CREDENTIAL_REJECTED"), true);
  assert.equal(isOAuthReason("<script>"), false);
});

test("실패한 결과마다 까닭을 보이고 성공은 까닭이 없다", () => {
  assert.equal(oauthOutcomeMessage("CONNECTED", null, null), null);
  assert.match(
    oauthOutcomeMessage("DENIED", null, null) ?? "",
    /^연결하지 않았어요/,
  );
  assert.equal(
    oauthOutcomeMessage("APP_REJECTED", null, null),
    "관리자 설정 문제로 연결하지 못했어요.",
  );
  assert.equal(
    oauthOutcomeMessage("SCOPE_DENIED", null, null),
    "요청한 권한을 모두 허락해야 연결돼요.",
  );
  assert.equal(
    oauthOutcomeMessage("VERIFY_FAILED", "CONNECTOR_UNAVAILABLE", null),
    "연결을 확인하지 못했어요. 서비스에 닿지 못했어요. 잠시 뒤 다시 해 주세요.",
  );
});

test("시작 기억은 같은 플러그인의 15분 안 값만 되살리고 틀린 칸과 에이전트 번호는 버린다", () => {
  const store = new Map<string, string>();
  const storage = {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => void store.set(key, value),
  };
  const globals = globalThis as { window?: unknown };
  globals.window = { sessionStorage: storage };
  try {
    rememberOAuthStart("career", { repo: "me/site" });
    assert.deepEqual(recallOAuthStart("career"), {
      values: { repo: "me/site" },
    });
    assert.equal(recallOAuthStart("gmail"), null);
    store.set(
      "connector-oauth-start",
      JSON.stringify({
        id: "career",
        values: { "BAD KEY": "x", repo: 1 },
        at: Date.now(),
      }),
    );
    assert.deepEqual(recallOAuthStart("career"), { values: {} });
    store.set(
      "connector-oauth-start",
      JSON.stringify({
        id: "career",
        values: {},
        at: Date.now() - 16 * 60 * 1000,
      }),
    );
    assert.equal(recallOAuthStart("career"), null);
  } finally {
    delete globals.window;
  }
});

test("연결 응답의 붙이기 결과는 정한 모양만 옮기고, 틀리면 비운다", () => {
  assert.deepEqual(
    safeConnectionExtras({
      attachment: {
        status: "ATTACHED",
        reason: null,
        extra: "x",
      },
    }).attachment,
    {
      status: "ATTACHED",
      reason: null,
    },
  );
  assert.deepEqual(
    safeConnectionExtras({
      attachment: { status: "FAILED", reason: "AGENT_LIMIT_REACHED" },
    }).attachment,
    {
      status: "FAILED",
      reason: "AGENT_LIMIT_REACHED",
    },
  );
  assert.equal(
    safeConnectionExtras({ attachment: { status: "SKIPPED" } }).attachment,
    null,
  );
  assert.equal(safeConnectionExtras({}).attachment, null);
  assert.equal(
    safeConnectionExtras({
      attachment: { status: "FAILED", reason: "<script>" },
    }).attachment?.reason,
    null,
  );
});

test("연결 부가 칸 파서는 상한에 걸린 정기 작업 줄을 옮기고, 칸이 없으면 빈 목록이다", () => {
  assert.deepEqual(
    safeConnectionExtras({
      scheduledTasks: [
        {
          key: "month-end-review",
          title: "말일 지출 리뷰",
          state: "LIMIT_REACHED",
        },
      ],
    }).scheduledTasks,
    [
      {
        key: "month-end-review",
        title: "말일 지출 리뷰",
        state: "LIMIT_REACHED",
      },
    ],
  );
  assert.deepEqual(safeConnectionExtras({}).scheduledTasks, []);
});

test("값의 사본이 남는지 알 수 없는 연결 응답은 남는 것으로 읽는다", () => {
  assert.equal(safeConnectionExtras({}).secretCopied, true);
  assert.equal(
    safeConnectionExtras({ secretCopied: false }).secretCopied,
    false,
  );
});

test("남은 로그인은 상태와 사이트 이름만 옮기고, 모르는 상태는 모름으로, 없는 칸은 null 로 읽는다", () => {
  const read = (browserLogin?: unknown) =>
    safeConnectionExtras({ browserLogin }).browserLogin;
  assert.equal(read(), null);
  assert.equal(read(null), null);
  assert.deepEqual(
    read({
      status: "REMAINS",
      siteNames: ["Google", 1],
      browserEnabled: true,
      username: "me",
    }),
    { status: "REMAINS", siteNames: ["Google"], browserEnabled: true },
  );
  assert.deepEqual(read({ status: "NONE", siteNames: ["x"] }), {
    status: "NONE",
    siteNames: [],
    browserEnabled: false,
  });
  assert.deepEqual(read({ status: "LATER" }), {
    status: "UNKNOWN",
    siteNames: [],
    browserEnabled: false,
  });
});
