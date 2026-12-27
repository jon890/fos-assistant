// 자식 프로세스를 감싸고 끄는 일을 확인한다.

import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import test from "node:test";
import { stopChildren, wrapChild } from "../../entrypoint/child.ts";
import { FakeChild } from "../support/entrypoint-run.ts";

test("종료 신호에 끝나지 않는 자식은 정한 시간 뒤 강제로 끝낸다", async () => {
  const stubborn = new FakeChild("chromium", []);
  stubborn.terminate = () => {};

  await stopChildren([["chromium", stubborn]], 50);

  assert.equal(stubborn.exitCode, -9);
});

test("실제 자식이 신호로 끝나면 Python 의 returncode 처럼 음수 신호 번호로 알린다", async () => {
  const child = wrapChild(
    spawn(process.execPath, ["-e", "setTimeout(()=>{},5000)"], {
      stdio: "ignore",
    }),
  );
  child.kill();
  assert.equal(await child.exited, -9);
  assert.equal(child.exitCode, -9);
});
