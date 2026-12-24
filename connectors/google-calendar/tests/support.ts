import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { expect } from "bun:test";
import {
  createGoogleCalendarServer,
  type GoogleCalendarOptions,
} from "../src/server.ts";

export const credentials = {
  GOOGLE_CALENDAR_OAUTH_CLIENT_ID:
    "fake-client-for-tests.apps.googleusercontent.com",
  GOOGLE_CALENDAR_OAUTH_CLIENT_SECRET: "fake-client-secret-for-tests",
  GOOGLE_CALENDAR_OAUTH_REFRESH_TOKEN: "fake-refresh-token-for-tests",
};
export const accessToken = "fake-access-token-for-tests";
export const upstreamText = "upstream-error-text-for-tests";
export const PASSAGE = "/internal/connector-token/k7.signature-for-tests";
export const LIST = "/calendar/users/me/calendarList";

export const MINE = "me@example.com";
export const FAMILY = "family@group.calendar.google.com";
export const BUSY = "coworker@example.com";
/** 구글 공휴일 캘린더처럼 `#` 이 든 ID 다. */
export const HOLIDAY = "ko.sample#holiday@group.v.calendar.google.com";

export const eventsPath = (calendar: string) =>
  `/calendar/calendars/${encodeURIComponent(calendar)}/events`;

/** 도구 결과의 JSON 이다. 도구마다 있는 칸이 다르고, 테스트가 이어서 읽는 칸만 자세히 적는다. */
export type ToolBody = Record<string, unknown> & {
  error?: { code: string } & Record<string, unknown>;
  event?: Record<string, unknown>;
  events?: Array<Record<string, unknown>>;
};

export type RecordedRequest = {
  method: string;
  path: string;
  query: URLSearchParams;
  headers: Headers;
  body: string;
};
type Route =
  | Response
  | ((request: RecordedRequest) => Response | Promise<Response>);

/** 대역이 받아도 되는 요청이다. 서버의 허용 목록과 따로 적어 서로 어긋나면 드러나게 한다. */
const ALLOWED = [
  /^POST \/token$/,
  /^GET \/internal\/connector-token\/[A-Za-z0-9._-]+$/,
  /^GET \/calendar\/users\/me\/calendarList$/,
  /^GET \/calendar\/calendars\/[^/]+\/events(?:\/[A-Za-z0-9_-]+)?$/,
  /^POST \/calendar\/calendars\/[^/]+\/events(?:\/[A-Za-z0-9_-]+\/move)?$/,
  /^(?:PATCH|DELETE) \/calendar\/calendars\/[^/]+\/events\/[A-Za-z0-9_-]+$/,
];

export function json(body: unknown, status = 200, headers?: HeadersInit) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", ...headers },
  });
}

/** Google 이 실패할 때 주는 본문이다. 원문이 모델에게 가지 않는지도 이 글로 본다. */
export function googleError(status: number, reason: string) {
  return json(
    { error: { code: status, message: upstreamText, errors: [{ reason }] } },
    status,
  );
}

/** 실제 Google 대신 도구가 만든 HTTP 요청만 받는 짧게 사는 대역이다. */
export class FakeGoogle {
  readonly requests: RecordedRequest[] = [];
  readonly routes = new Map<string, Route>();
  private readonly outside: string[] = [];
  private readonly server: ReturnType<typeof Bun.serve>;

  constructor() {
    this.server = Bun.serve({
      hostname: "127.0.0.1",
      port: 0,
      fetch: async (request) => {
        const url = new URL(request.url);
        const recorded = {
          method: request.method,
          path: url.pathname,
          query: url.searchParams,
          headers: request.headers,
          body: await request.text(),
        };
        this.requests.push(recorded);
        const call = `${recorded.method} ${recorded.path}`;
        if (!ALLOWED.some((allowed) => allowed.test(call)))
          this.outside.push(call);
        const route = this.routes.get(call);
        if (!route) return googleError(404, "notFound");
        return route instanceof Response ? route.clone() : route(recorded);
      },
    });
    this.on("/token", { access_token: accessToken }, "POST");
  }

  get url() {
    return this.server.url.toString().replace(/\/$/, "");
  }

  on(path: string, body: unknown, method = "GET") {
    this.route(path, json(body), method);
  }

  route(path: string, route: Route, method = "GET") {
    this.routes.set(`${method} ${path}`, route);
  }

  /** 캘린더 목록과, 캘린더마다 한 쪽짜리 일정을 둔다. */
  calendars(items: Array<Record<string, unknown> & { events?: unknown[] }>) {
    this.on(LIST, { items: items.map(({ events: _events, ...item }) => item) });
    for (const item of items)
      if (item.events)
        this.on(eventsPath(String(item.id)), { items: item.events });
  }

  /** 일정을 바꾸는 요청이다. 토큰 요청은 뺀다. */
  writes() {
    return this.requests.filter(
      (request) => request.method !== "GET" && request.path !== "/token",
    );
  }

  seen(path: string) {
    return this.requests.filter((request) => request.path === path);
  }

  stop() {
    this.server.stop(true);
    expect(this.outside).toEqual([]);
    // 어느 쓰기도 참석자에게 알림을 보내지 않는다.
    for (const write of this.writes())
      expect(write.query.get("sendUpdates")).toBe("none");
  }
}

/** 대역과 서버를 띄워 일을 하고 닫는다. 표준 오류의 진단 줄은 모아서 넘긴다. */
export async function withCalendar(
  work: (context: {
    fake: FakeGoogle;
    call: (
      name: string,
      input?: Record<string, unknown>,
    ) => Promise<{ isError: boolean; body: ToolBody }>;
    written: string[];
  }) => Promise<void>,
  options: (fake: FakeGoogle) => GoogleCalendarOptions = () => ({}),
) {
  const fake = new FakeGoogle();
  const written: string[] = [];
  const originalWrite = process.stderr.write;
  process.stderr.write = ((chunk: unknown) => {
    written.push(String(chunk));
    return true;
  }) as typeof process.stderr.write;
  const server = createGoogleCalendarServer({
    tokenUrl: `${fake.url}/token`,
    apiBase: `${fake.url}/calendar`,
    env: credentials,
    ...options(fake),
  });
  const client = new Client({ name: "calendar-test", version: "1.0.0" });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  const noSecrets = (text: string) => {
    for (const secret of [
      ...Object.values(credentials),
      accessToken,
      upstreamText,
      PASSAGE,
    ])
      expect(text).not.toContain(secret);
  };
  try {
    await server.connect(serverTransport);
    await client.connect(clientTransport);
    await work({
      fake,
      written,
      call: async (name, input = {}) => {
        const result = await client.callTool({ name, arguments: input });
        const text = (result.content as Array<{ text: string }>)[0]!.text;
        noSecrets(text);
        return { isError: result.isError === true, body: JSON.parse(text) };
      },
    });
    noSecrets(written.join(""));
  } finally {
    process.stderr.write = originalWrite;
    await client.close();
    await server.close();
    fake.stop();
  }
}

export const mine = (events: unknown[] = []) => ({
  id: MINE,
  summary: "내 캘린더",
  accessRole: "owner",
  primary: true,
  events,
});
export const family = (events: unknown[] = []) => ({
  id: FAMILY,
  summary: "원래 이름",
  summaryOverride: "가족",
  accessRole: "writer",
  events,
});
export const busy = (events: unknown[] = []) => ({
  id: BUSY,
  summary: "동료",
  accessRole: "freeBusyReader",
  events,
});
export const timed = (
  id: string,
  summary: string,
  from: string,
  to: string,
) => ({
  id,
  etag: `"${id}-v1"`,
  status: "confirmed",
  summary,
  start: { dateTime: from },
  end: { dateTime: to },
});
