// 가상 디스플레이의 실행 인자와 준비를 기다리는 일을 확인한다.

import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import type { Readable } from "node:stream";
import test, { type TestContext } from "node:test";
import { type Child, wrapChild } from "../../entrypoint/child.ts";
import {
  SCREEN_HEIGHT,
  SCREEN_WIDTH,
  WINDOW_SIZE,
} from "../../entrypoint/constants.ts";
import { waitDisplay, xvfbCommand } from "../../entrypoint/display.ts";

/** 디스플레이 번호를 fd 3 에 적는 Xvfb 대역을 띄우고 자식과 읽는 쪽을 돌려준다. */
function fakeXvfb(
  t: TestContext,
  script: string,
): { child: Child; ready: Readable } {
  const process = spawn(globalThis.process.execPath, ["-e", script], {
    stdio: ["ignore", "ignore", "inherit", "pipe"],
  });
  const ready = process.stdio[3] as Readable;
  t.after(() => {
    ready.destroy();
    process.kill("SIGKILL");
  });
  return { child: wrapChild(process), ready };
}

test("Xvfb 가 준비되며 적은 번호를 `:<번호>` 로 돌려준다. 번호를 나눠 적어도 줄 끝까지 읽는다", async (t) => {
  const { child, ready } = fakeXvfb(
    t,
    "const fs=require('fs'); fs.writeSync(3,'4'); setTimeout(()=>fs.writeSync(3,'2\\n'),100); setTimeout(()=>{},5000)",
  );
  assert.equal(await waitDisplay(ready, child, 5000), ":42");
});

test("번호를 적기 전에 Xvfb 가 끝나면 준비되지 않은 것으로 본다", async (t) => {
  const { child, ready } = fakeXvfb(t, "process.exit(1)");
  assert.equal(await waitDisplay(ready, child, 5000), null);
});

test("번호를 적지 않고 시간이 지나면 준비되지 않은 것으로 본다", async (t) => {
  const { child, ready } = fakeXvfb(t, "setTimeout(()=>{},5000)");
  assert.equal(await waitDisplay(ready, child, 300), null);
});

test("가상 디스플레이의 화면 크기가 Chromium 창 크기와 같고 TCP 로 받지 않는다", () => {
  const command = xvfbCommand(7);
  assert.deepEqual(command.slice(1, 3), ["-displayfd", "7"]);
  assert.ok(command.includes(`${SCREEN_WIDTH}x${SCREEN_HEIGHT}x24`));
  assert.equal(WINDOW_SIZE, `${SCREEN_WIDTH},${SCREEN_HEIGHT}`);
  assert.equal(command[command.indexOf("-nolisten") + 1], "tcp");
});
