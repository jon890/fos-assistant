import assert from "node:assert/strict";
import test from "node:test";
import {
  describeError,
  fetchControlPlane,
  keepValidRows,
  redactControlPlanePath,
  REFUSED_ALERT_MS,
  resetRefusals,
  warnControlPlane,
} from "../../packages/shared/src/lib/control-plane-log.ts";

/** undici 의 fetch 가 연결을 거절당했을 때 던지는 모양이다. 메시지에 주소가 들어간다. */
function refused(): TypeError {
  const cause = Object.assign(new Error("connect ECONNREFUSED 10.0.0.1:1234"), {
    code: "ECONNREFUSED",
  });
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

/** 지금 시각에 연결 거절을 한 번 겪게 한다. */
async function refuseOnce(path: string): Promise<void> {
  await assert.rejects(
    fetchControlPlane(
      `http://control-plane${path}`,
      {},
      {
        path,
        timeout: { mode: "none" },
        fetchImpl: async () => {
          throw refused();
        },
      },
    ),
  );
}

const REFUSED_LINE =
  "[control-plane] stage=fetch method=GET path=/api/v1/notifications error=TypeError cause=Error/ECONNREFUSED";

test("배포 중처럼 짧게 이어진 연결 거절은 경고 한 줄씩만 남기고 에러로 올리지 않는다", async (t) => {
  resetRefusals();
  t.after(resetRefusals);
  t.mock.timers.enable({ apis: ["Date"], now: 1_000_000 });
  const warn = t.mock.method(console, "warn", () => {});
  const error = t.mock.method(console, "error", () => {});

  // 배포 멈춤(실측 15~19초) 동안 5초마다 다시 붙는 화면을 흉내 낸다.
  for (let second = 0; second <= 20; second += 5) {
    await refuseOnce("/api/v1/notifications");
    t.mock.timers.tick(5_000);
  }

  assert.equal(error.mock.calls.length, 0);
  assert.deepEqual(
    warn.mock.calls.map((call) => call.arguments.join(" ")),
    Array(5).fill(REFUSED_LINE),
  );
});

test("연결 거절이 배포 멈춤보다 넉넉한 시간 넘게 이어지면 에러 한 줄로 올리고 이어진 시간을 붙인다", async (t) => {
  resetRefusals();
  t.after(resetRefusals);
  t.mock.timers.enable({ apis: ["Date"], now: 1_000_000 });
  t.mock.method(console, "warn", () => {});
  const error = t.mock.method(console, "error", () => {});

  for (let elapsed = 0; elapsed < REFUSED_ALERT_MS; elapsed += 5_000) {
    await refuseOnce("/api/v1/notifications");
    t.mock.timers.tick(5_000);
  }
  await refuseOnce("/api/v1/notifications");

  assert.deepEqual(
    error.mock.calls.map((call) => call.arguments),
    [[`${REFUSED_LINE} refused_for_ms=${REFUSED_ALERT_MS}`]],
  );
});

test("Control Plane 에 한 번 닿았거나 거절 사이가 오래 벌어지면 거절 시간을 처음부터 센다", async (t) => {
  resetRefusals();
  t.after(resetRefusals);
  t.mock.timers.enable({ apis: ["Date"], now: 1_000_000 });
  t.mock.method(console, "warn", () => {});
  const error = t.mock.method(console, "error", () => {});

  // 앞 배포의 거절 뒤 응답을 받았다면 다음 배포의 거절은 새로 센다.
  await refuseOnce("/api/v1/notifications");
  t.mock.timers.tick(REFUSED_ALERT_MS - 1_000);
  await fetchControlPlane(
    "http://control-plane/api/v1/notifications",
    {},
    {
      path: "/api/v1/notifications",
      timeout: { mode: "none" },
      fetchImpl: async () => new Response("{}"),
    },
  );
  t.mock.timers.tick(5_000);
  await refuseOnce("/api/v1/notifications");

  // 요청이 없어 응답을 받지 못한 채 한참(경고 기준의 두 배 넘게) 뒤 다시 거절당해도 앞 거절과 이어 세지 않는다.
  t.mock.timers.tick(2 * REFUSED_ALERT_MS + 1_000);
  await refuseOnce("/api/v1/notifications");

  assert.equal(error.mock.calls.length, 0);
});

test("뒤로 간 탭처럼 1분 남짓마다 거절당해도 이어진 것으로 세어 에러로 올린다", async (t) => {
  resetRefusals();
  t.after(resetRefusals);
  t.mock.timers.enable({ apis: ["Date"], now: 1_000_000 });
  t.mock.method(console, "warn", () => {});
  const error = t.mock.method(console, "error", () => {});

  // 브라우저는 뒤로 간 탭의 타이머를 1분 단위로 늦춘다. 그 사이 Control Plane 은 계속 죽어 있다.
  await refuseOnce("/api/v1/notifications");
  t.mock.timers.tick(REFUSED_ALERT_MS + 5_000);
  await refuseOnce("/api/v1/notifications");

  assert.deepEqual(
    error.mock.calls.map((call) => call.arguments),
    [[`${REFUSED_LINE} refused_for_ms=${REFUSED_ALERT_MS + 5_000}`]],
  );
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
        {
          path: "/api/v1/memories",
          timeout: { mode, ms: 20 },
          fetchImpl: hanging,
        },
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
  assert.deepEqual(
    keepValidRows([1, "x", 2, null], read, "/api/v1/things/9"),
    [1, 2],
  );
  assert.deepEqual(keepValidRows([1], read, "/api/v1/things"), [1]);
  assert.deepEqual(
    warn.mock.calls.map((call) => call.arguments[0]),
    ["[control-plane] stage=shape path=/api/v1/things/:id dropped=2"],
  );
});
