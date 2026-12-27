// 시작과 끄기의 순서, 끝나는 종료 코드를 확인한다.

import assert from "node:assert/strict";
import test from "node:test";
import { DISPLAY_FAILED } from "../../entrypoint.ts";
import { runMain } from "../support/entrypoint-run.ts";

test("가상 디스플레이가 준비되지 않으면 Chromium 을 띄우지 않고 실패 코드로 끝난다", async (t) => {
  const { code, started, stopped } = await runMain(t, { display: null });

  assert.equal(code, DISPLAY_FAILED);
  assert.deepEqual(started, []);
  assert.deepEqual(stopped, ["xvfb"]);
});

test("가상 디스플레이를 기다리는 동안 종료 신호가 오면 Chromium 을 띄우지 않고 정상 종료한다", async (t) => {
  const { code, started, stopped } = await runMain(t, {
    signalDuringDisplay: true,
  });

  assert.equal(code, 0);
  assert.deepEqual(started, []);
  assert.deepEqual(stopped, ["xvfb"]);
});

test("Chromium 이 끝나면 그 종료 코드로 끝나고 서비스와 가상 디스플레이를 끈다", async (t) => {
  const { code, stopped, stderr } = await runMain(t, { chromiumExit: 21 });

  assert.equal(code, 21);
  assert.deepEqual(stopped, ["browser-service", "xvfb"]);
  assert.ok(
    stderr.includes("browser child exited: chromium code=21"),
    stderr.join("\n"),
  );
});

test("CDP 포트가 비었거나 숫자가 아니면 자식을 띄우지 않고 실패한다", async (t) => {
  for (const port of ["", " ", "47311x"]) {
    await assert.rejects(
      runMain(t, { port }),
      /BROWSER_CDP_PORT/,
      JSON.stringify(port),
    );
  }
});

test("main 을 불러도 테스트 프로세스의 umask 가 그대로다", async (t) => {
  const before = process.umask();
  await runMain(t);
  assert.equal(process.umask(), before);
});

test("끌 때 Chromium 에 신호 대신 닫기를 요청하고, 끝난 뒤 서비스와 가상 디스플레이를 끈다", async (t) => {
  const { code, stopped, closePorts, chromium } = await runMain(t, {
    chromiumExit: null,
    stopAfterServices: 1,
  });

  assert.equal(code, 0);
  assert.deepEqual(closePorts, [40001]);
  assert.equal(chromium?.exitCode, 0);
  assert.deepEqual(stopped, ["chromium", "browser-service", "xvfb"]);
});

test("Chromium 이 닫기 요청에 답하지 않으면 종료 신호로 끈다", async (t) => {
  const { code, stopped, stderr, chromium } = await runMain(t, {
    chromiumExit: null,
    stopAfterServices: 1,
    closeAnswered: false,
  });

  assert.equal(code, 0);
  assert.equal(chromium?.exitCode, -15);
  assert.deepEqual(stopped, ["chromium", "browser-service", "xvfb"]);
  assert.ok(stderr.includes("browser close request was not answered"));
});

test("Chromium 이 끝나 모두 멈출 때 서비스도 함께 끈다", async (t) => {
  const { stopped } = await runMain(t, { chromiumExit: 0 });
  assert.ok(stopped.includes("browser-service"));
});
