import { afterEach, expect, test } from "bun:test";
import { ConnectorError } from "./errors.ts";
import { createServiceCall, type ServiceCallOptions } from "./service-call.ts";

let fake: ReturnType<typeof Bun.serve> | undefined;
afterEach(() => fake?.stop(true));

/** 로컬 대역에 붙은 호출 하나와, 대역이 받은 메서드 목록이다. */
function open(
  respond: () => Response | Promise<Response>,
  options: Partial<ServiceCallOptions> = {},
) {
  const seen: string[] = [];
  fake = Bun.serve({
    hostname: "127.0.0.1",
    port: 0,
    fetch(request) {
      seen.push(request.method);
      return respond();
    },
  });
  const call = createServiceCall({
    unavailable: (diagnostic, extra) =>
      new ConnectorError("SAMPLE_UNAVAILABLE", diagnostic, extra),
    apiBase: fake.url.origin,
    allowedCalls: [/^(GET|POST) \/notes$/],
    headers: {},
    timeoutMs: 200,
    deadlineMs: 1_000,
    responseMaxBytes: 100,
    readToken: async () => "sample-token",
    ...options,
  });
  return { call, seen, url: fake.url.origin };
}

test("허용 목록 밖의 요청은 토큰도 읽지 않고 거절한다", async () => {
  let read = 0;
  const { call, seen } = open(() => Response.json({}), {
    readToken: async () => `${read++}`,
  });
  await expect(call.api("DELETE", "/notes")).rejects.toMatchObject({
    diagnostic: { reason: "call_not_allowed" },
    outcomeUnknown: false,
  });
  expect([read, seen.length]).toEqual([0, 0]);
});

test("토큰은 호출 하나에서 한 번만 읽는다", async () => {
  let read = 0;
  const { call } = open(() => Response.json({}), {
    readToken: async () => `${read++}`,
  });
  await Promise.all([call.api("GET", "/notes"), call.api("GET", "/notes")]);
  expect(read).toBe(1);
});

test.each([
  ["답이 늦은", () => Bun.sleep(1_000).then(() => Response.json({}))],
  ["답을 읽지 못한", () => new Response("{")],
  ["답이 너무 큰", () => Response.json("x".repeat(200))],
])("%s 쓰기는 다시 보내지 않고 결과를 모른다고 알린다", async (_, respond) => {
  const { call, seen } = open(respond);
  await expect(call.api("POST", "/notes", { body: {} })).rejects.toMatchObject({
    outcomeUnknown: true,
  });
  expect(seen).toEqual(["POST"]);
});

test("5xx 로 끝난 쓰기는 결과를 모르고 4xx 로 끝난 쓰기와 조회는 안다", async () => {
  let status = 503;
  const { call, seen } = open(() => new Response(null, { status }));
  expect((await call.api("POST", "/notes")).outcomeUnknown).toBe(true);
  expect((await call.api("GET", "/notes")).outcomeUnknown).toBe(false);
  status = 400;
  expect((await call.api("POST", "/notes")).outcomeUnknown).toBe(false);
  // 조회만 한 번 더 보낸다.
  expect(seen).toEqual(["POST", "GET", "GET", "POST"]);
});

test("토큰을 받는 POST 의 실패는 쓰기의 결과를 모르는 실패가 아니다", async () => {
  const { call, url } = open(() => new Response("{"));
  await expect(
    call.fetchJson("token", url, { method: "POST" }),
  ).rejects.toMatchObject({ outcomeUnknown: false });
});

test("전체 시간이 다 됐으면 쓰기를 보내지 않으므로 결과를 모르는 실패가 아니다", async () => {
  const { call, seen } = open(() => Response.json({}), { deadlineMs: 0 });
  await expect(call.api("POST", "/notes")).rejects.toMatchObject({
    diagnostic: { reason: "deadline" },
    outcomeUnknown: false,
  });
  expect(seen).toEqual([]);
});
