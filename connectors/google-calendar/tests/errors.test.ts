/** Google 의 실패가 모델에게는 선언한 코드로만 가고, 까닭은 표준 오류의 진단 줄에 남는지 본다. */
import { expect, test } from "bun:test";
import { GoogleCalendar } from "../src/google-client.ts";
import {
  credentials,
  FakeGoogle,
  googleError,
  json,
  LIST,
  upstreamText,
  withCalendar,
} from "./support.ts";

const exhausted = {
  reason: "retry_exhausted",
  remaining_attempts: 0,
  retry_after_seconds: 0,
};

test.each([
  [401, "authError", "UNAUTHORIZED", undefined],
  [403, "insufficientPermissions", "UNAUTHORIZED", "scope"],
  [403, "rateLimitExceeded", "UNAVAILABLE", "rate_limit"],
  [403, "accessNotConfigured", "FORBIDDEN", undefined],
  [400, "badRequest", "INVALID_INPUT", undefined],
])(
  "Google 이 %i %s 로 답하면 %s 코드다",
  (status, reason, code, diagnosticReason) =>
    withCalendar(async ({ fake, call, written }) => {
      fake.route(LIST, googleError(status, reason));
      const { isError, body } = await call("list_google_calendars");
      expect(isError).toBe(true);
      expect(body).toEqual({ error: { code: `GOOGLE_CALENDAR_${code}` } });
      expect(JSON.parse(written.join("")).google_calendar_diagnostic).toEqual({
        tool: "list_google_calendars",
        code: `google_calendar_${code.toLowerCase()}`,
        stage: "api",
        status: String(status),
        ...(diagnosticReason ? { reason: diagnosticReason } : {}),
      });
    }),
);

test.each([429, 503])(
  "조회가 %i 로 끝나면 한 번 더 읽고 다시 시도를 마쳤다고 알린다",
  (status) =>
    withCalendar(async ({ fake, call }) => {
      fake.route(LIST, googleError(status, "backendError"));
      const { body } = await call("list_google_calendars");
      expect(body).toEqual({
        error: { code: "GOOGLE_CALENDAR_UNAVAILABLE", ...exhausted },
      });
      expect(fake.seen(LIST)).toHaveLength(2);
    }),
);

test.each([
  ["invalid_grant", 400, "GOOGLE_CALENDAR_UNAUTHORIZED"],
  ["invalid_client", 401, "GOOGLE_CALENDAR_UNAUTHORIZED"],
  ["server_error", 500, "GOOGLE_CALENDAR_UNAVAILABLE"],
])("토큰 갱신이 %s 로 실패하면 캘린더를 부르지 않는다", (error, status, code) =>
  withCalendar(async ({ fake, call }) => {
    fake.route("/token", json({ error }, status), "POST");
    const { body } = await call("list_google_calendars");
    expect(body).toEqual({ error: { code } });
    expect(fake.seen(LIST)).toHaveLength(0);
  }),
);

test("손상된 본문과 시간 초과는 잠시 뒤 다시 할 오류다", () =>
  withCalendar(
    async ({ fake, call }) => {
      fake.route(LIST, new Response(upstreamText));
      expect((await call("list_google_calendars")).body.error?.code).toBe(
        "GOOGLE_CALENDAR_UNAVAILABLE",
      );
      fake.route(LIST, async () => {
        await Bun.sleep(1_000);
        return json({ items: [] });
      });
      expect((await call("list_google_calendars")).body.error?.code).toBe(
        "GOOGLE_CALENDAR_UNAVAILABLE",
      );
    },
    () => ({ timeoutMs: 300 }),
  ));

test("허용 목록 밖의 경로는 요청을 보내지 않고 실패한다", async () => {
  const fake = new FakeGoogle();
  try {
    const google = new GoogleCalendar({
      apiBase: `${fake.url}/calendar`,
      tokenUrl: `${fake.url}/token`,
      env: credentials,
    });
    for (const path of [
      "/calendars/primary",
      "/calendars/primary/acl",
      "/calendars/primary/clear",
      "/users/me/settings",
    ])
      await expect(google.call().get(path)).rejects.toMatchObject({
        diagnostic: { reason: "call_not_allowed" },
      });
    // 캘린더 지우기와 비우기, 공유 설정 바꾸기, 초대 가져오기는 쓰기 길로도 부르지 못한다.
    const etag = '"1"';
    for (const write of [
      { method: "DELETE", path: "/calendars/primary", etag },
      { method: "POST", path: "/calendars/primary/clear", body: {} },
      { method: "POST", path: "/calendars/primary/acl", body: {} },
      { method: "POST", path: "/calendars/primary/events/import", body: {} },
      { method: "DELETE", path: "/users/me/calendarList/primary", etag },
      { method: "PATCH", path: "/calendars/primary", body: {}, etag },
    ] as const)
      await expect(google.call().write(write)).rejects.toMatchObject({
        diagnostic: { reason: "call_not_allowed" },
      });
    expect(fake.requests).toHaveLength(0);
  } finally {
    fake.stop();
  }
});
