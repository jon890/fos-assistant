import { expect, test } from "bun:test";
import { fetchWithRetry, retryDelay } from "../../core/runtime/retry.ts";

test("429 대기 시간은 초와 HTTP 날짜를 읽고 기한보다 길면 다시 보내지 않는다", async () => {
  expect(retryDelay("2", 0)).toBe(2000);
  expect(retryDelay("Thu, 01 Jan 1970 00:00:03 GMT", 1000)).toBe(2000);
  let calls = 0;
  let signal: AbortSignal | null | undefined;
  await fetchWithRetry(
    "https://example.test",
    { method: "GET", timeoutMs: 5000 },
    async (_, options) => {
      signal = options.signal;
      calls++;
      return new Response(null, {
        status: 429,
        headers: { "Retry-After": "60" },
      });
    },
  );
  expect(calls).toBe(1);
  expect(signal?.aborted).toBe(false);
});

test.each(["GET", "POST", "PATCH", "DELETE"])(
  "%s 요청이 503이면 조회만 같은 기한으로 한 번 더 보낸다",
  async (method) => {
    const init = { method, timeoutMs: 500 };
    let first: RequestInit | undefined;
    let calls = 0;
    const response = await fetchWithRetry(
      "https://example.test",
      init,
      async (_, options) => {
        first ??= options;
        expect(options).toBe(first);
        return new Response(null, { status: ++calls === 1 ? 503 : 200 });
      },
    );
    expect(response.status).toBe(method === "GET" ? 200 : 503);
    expect(calls).toBe(method === "GET" ? 2 : 1);
  },
);

test("재조회가 통신 오류로 끝나도 첫 실패 상태와 대기 안내를 잃지 않는다", async () => {
  let calls = 0;
  const response = await fetchWithRetry(
    "https://example.test",
    { method: "GET", timeoutMs: 500 },
    async () => {
      if (++calls === 1)
        return new Response(null, {
          status: 429,
          headers: { "Retry-After": "0" },
        });
      throw new Error("private");
    },
  );
  expect(response.status).toBe(429);
  expect(calls).toBe(2);
});
