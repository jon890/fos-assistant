// 브라우저 서비스가 끝나거나 답하지 않으면 다시 띄우고, 거듭 죽으면 멈추는지 확인한다.

import assert from "node:assert/strict";
import test from "node:test";
import { SERVICE_FAILED } from "../../entrypoint.ts";
import { runMain } from "../support/entrypoint-run.ts";

test("서비스가 끝나면 다른 자식을 끄지 않고 0.5초, 1초 뒤에 다시 띄운다", async (t) => {
  const { code, services, sleeps, stopped, stderr } = await runMain(t, {
    chromiumExit: null,
    serviceExit: (index) => (index < 2 ? 1 : null),
    stopAfterServices: 3,
    clock: (spawned) => spawned * 60_000,
  });

  assert.equal(code, 0);
  assert.equal(services.length, 3);
  // 처음 뜬 서비스가 아니라고 알려야 앞 서비스가 받은 값을 코드로 내보내지 않는다
  assert.deepEqual(
    services.map((each) => each.command.includes("--restarted")),
    [false, true, true],
  );
  assert.deepEqual(sleeps, [500, 1_000]);
  assert.ok(
    stderr.includes("browser child exited: browser-service code=1"),
    stderr.join("\n"),
  );
  // 끈 것은 종료 신호 뒤의 정리뿐이다. Chromium 이 먼저, 그 다음 서비스다
  assert.deepEqual(stopped, ["chromium", "browser-service", "xvfb"]);
});

test("서비스가 10분 안에 3번 죽으면 76 으로 끝나고 Chromium 을 먼저 끈다", async (t) => {
  const { code, services, stopped, stderr } = await runMain(t, {
    chromiumExit: null,
    serviceExit: () => 1,
    clock: (spawned) => spawned * 60_000,
  });

  assert.equal(code, SERVICE_FAILED);
  assert.equal(SERVICE_FAILED, 76);
  assert.equal(services.length, 3);
  assert.deepEqual(stopped, ["chromium", "xvfb"]);
  assert.ok(
    stderr.some((line) => line.startsWith("browser service failed repeatedly")),
    stderr.join("\n"),
  );
});

test("10분보다 띄엄띄엄 죽으면 다시 띄우기를 멈추지 않는다", async (t) => {
  const { code, services } = await runMain(t, {
    chromiumExit: null,
    serviceExit: (index) => (index < 4 ? 1 : null),
    stopAfterServices: 5,
    clock: (spawned) => spawned * 6 * 60_000,
  });

  assert.equal(code, 0);
  assert.equal(services.length, 5);
});

test("서비스가 살아 있음 확인에 연달아 3번 답하지 않으면 강제로 끝내고 다시 띄운다", async (t) => {
  const { code, services, stderr } = await runMain(t, {
    chromiumExit: null,
    healthy: (index) => index > 0,
    stopAfterServices: 2,
  });

  assert.equal(code, 0);
  assert.equal(services.length, 2);
  assert.equal(services[0].child.exitCode, -9);
  assert.ok(
    stderr.includes("browser service unresponsive misses=3"),
    stderr.join("\n"),
  );
});
