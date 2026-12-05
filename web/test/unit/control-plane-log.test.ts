import assert from "node:assert/strict";
import test from "node:test";
import {
  describeError,
  fetchControlPlane,
  keepValidRows,
  redactControlPlanePath,
  warnControlPlane,
} from "../../packages/shared/src/lib/control-plane-log.ts";

/** undici 의 fetch 가 연결을 거절당했을 때 던지는 모양이다. 메시지에 주소가 들어간다. */
function refused(): TypeError {
  const cause = Object.assign(
    new Error("connect ECONNREFUSED 10.0.0.1:1234"),
    { code: "ECONNREFUSED" },
  );
  return new TypeError("fetch failed", { cause });
}

test("경로에서 번호, UUID, 메일 주소, 질의 문자열, 파일 이름을 지운다", () => {
  assert.equal(
    redactControlPlanePath(
      "/api/v1/chat/conversations/0190f5b4-0000-7000-8000-000000000001/handoffs?after=12",
    ),
    "/api/v1/chat/conversations/:id/handoffs",
  );
  assert.equal(
    redactControlPlanePath("/api/v1/admin/users/someone@example.com/role"),
    "/api/v1/admin/users/:id/role",
  );
  assert.equal(
    redactControlPlanePath("/api/v1/workspace/files/taxes/2026/receipt.pdf"),
    "/api/v1/workspace/files/:path",
  );
  assert.equal(
    redactControlPlanePath("/api/v1/connectors/naver-shopping/tools"),
    "/api/v1/connectors/naver-shopping/tools",
  );
});

test("오류는 종류와 원인의 종류, 코드만 꺼내고 메시지는 넣지 않는다", () => {
  assert.equal(
    describeError(refused()),
    "error=TypeError cause=Error/ECONNREFUSED",
  );
  assert.equal(
    describeError(new DOMException("시간이 다 됐다", "TimeoutError")),
    "error=TimeoutError",
  );
  assert.equal(describeError("문자열"), "error=string");
  assert.doesNotMatch(describeError(refused()), /10\.0\.0\.1|fetch failed/);
});

test("로그 한 줄에 단계, 메서드, 지운 경로, 상태를 붙인다", (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  warnControlPlane({
    stage: "parse",
    method: "GET",
    path: "/api/v1/memories/42",
    status: 200,
  });
  assert.deepEqual(warn.mock.calls[0].arguments, [
    "[control-plane] stage=parse method=GET path=/api/v1/memories/:id status=200",
  ]);
});

test("연결이 거절되면 경로와 원인 코드를 남기고 같은 오류를 다시 던진다", async (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const error = refused();
  await assert.rejects(
    fetchControlPlane(
      "http://control-plane/api/v1/tasks/7/runs",
      { method: "POST" },
      {
        path: "/api/v1/tasks/7/runs",
        timeout: { mode: "total", ms: 1_000 },
        fetchImpl: async () => {
          throw error;
        },
      },
    ),
    (thrown) => thrown === error,
  );
  assert.deepEqual(warn.mock.calls[0].arguments, [
    "[control-plane] stage=fetch method=POST path=/api/v1/tasks/:id/runs error=TypeError cause=Error/ECONNREFUSED",
  ]);
});

/** 받은 signal 이 끊길 때까지 응답하지 않는 fetch 다. */
const hanging: typeof fetch = (_, init) =>
  new Promise((_resolve, reject) => {
    const signal = init?.signal;
    signal?.addEventListener("abort", () => reject(signal.reason), {
      once: true,
    });
  });

test("응답이 오지 않으면 시간 한도가 끊고 TimeoutError 로 남긴다", async (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  for (const mode of ["total", "headers"] as const) {
    await assert.rejects(
      fetchControlPlane(
        "http://control-plane/api/v1/memories",
        {},
        { path: "/api/v1/memories", timeout: { mode, ms: 20 }, fetchImpl: hanging },
      ),
      { name: "TimeoutError" },
    );
  }
  assert.deepEqual(
    warn.mock.calls.map((call) => call.arguments[0]),
    [
      "[control-plane] stage=fetch method=GET path=/api/v1/memories error=TimeoutError",
      "[control-plane] stage=fetch method=GET path=/api/v1/memories error=TimeoutError",
    ],
  );
});

test("시간 한도는 부르는 쪽 signal 과 합치고, 부르는 쪽이 끊은 것은 남기지 않는다", async (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const caller = new AbortController();
  const pending = fetchControlPlane(
    "http://control-plane/api/v1/chat/messages/stream",
    { method: "POST", signal: caller.signal },
    {
      path: "/api/v1/chat/messages/stream",
      timeout: { mode: "total", ms: 60_000 },
      fetchImpl: hanging,
    },
  );
  caller.abort();
  await assert.rejects(pending, { name: "AbortError" });
  assert.equal(warn.mock.calls.length, 0);
});

test("응답 머리만 재는 한도는 응답이 온 뒤 본문을 끊지 않는다", async (t) => {
  t.mock.method(console, "warn", () => {});
  let received: AbortSignal | null | undefined;
  const response = await fetchControlPlane(
    "http://control-plane/api/v1/artifact-vault/3/archive",
    {},
    {
      path: "/api/v1/artifact-vault/3/archive",
      timeout: { mode: "headers", ms: 20 },
      fetchImpl: async (_, init) => {
        received = init?.signal;
        return new Response("zip");
      },
    },
  );
  await new Promise((resolve) => setTimeout(resolve, 40));
  assert.equal(received?.aborted, false);
  assert.equal(await response.text(), "zip");
});

test("계약에 맞지 않는 줄을 버리면 버린 수를 남기고, 모두 맞으면 남기지 않는다", (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const read = (row: unknown) => (typeof row === "number" ? row : null);
  assert.deepEqual(keepValidRows([1, "x", 2, null], read, "/api/v1/things/9"), [
    1, 2,
  ]);
  assert.deepEqual(keepValidRows([1], read, "/api/v1/things"), [1]);
  assert.deepEqual(
    warn.mock.calls.map((call) => call.arguments[0]),
    ["[control-plane] stage=shape path=/api/v1/things/:id dropped=2"],
  );
});
