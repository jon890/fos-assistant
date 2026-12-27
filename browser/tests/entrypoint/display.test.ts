// 가상 디스플레이의 실행 인자와 준비를 기다리는 일을 확인한다.

import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { delimiter, join } from "node:path";
import test, { type TestContext } from "node:test";
import { SCREEN_HEIGHT, SCREEN_WIDTH } from "../../entrypoint/constants.ts";
import { startDisplay } from "../../entrypoint/display.ts";
import { tempDir } from "../support/entrypoint-run.ts";

/** 디스플레이 번호를 fd 3 에 적는 Xvfb 대역을 PATH 앞에 두고 띄워 DISPLAY 값과 받은 인자를 돌려준다. */
async function displayOf(
  t: TestContext,
  script: string,
  timeoutMs = 5000,
): Promise<{ display: string | null; args: () => string[] }> {
  const directory = tempDir(t);
  const argsFile = join(directory, "args.json");
  writeFileSync(
    join(directory, "Xvfb"),
    `#!${process.execPath}
const fs = require("fs");
fs.writeFileSync(${JSON.stringify(argsFile)}, JSON.stringify(process.argv.slice(2)));
${script}`,
    { mode: 0o700 },
  );
  const path = process.env.PATH;
  t.after(() => (process.env.PATH = path));
  process.env.PATH = `${directory}${delimiter}${path}`;
  const { child, display } = await startDisplay(timeoutMs);
  child.kill();
  await child.exited;
  return { display, args: () => JSON.parse(readFileSync(argsFile, "utf8")) };
}

test("Xvfb 가 준비되며 적은 번호를 `:<번호>` 로 돌려준다. 번호를 나눠 적어도 줄 끝까지 읽는다", async (t) => {
  const { display } = await displayOf(
    t,
    "fs.writeSync(3,'4'); setTimeout(()=>fs.writeSync(3,'2\\n'),100); setTimeout(()=>{},5000)",
  );
  assert.equal(display, ":42");
});

test("번호를 적기 전에 Xvfb 가 끝나면 준비되지 않은 것으로 본다", async (t) => {
  const { display } = await displayOf(t, "process.exit(1)");
  assert.equal(display, null);
});

test("번호를 적지 않고 시간이 지나면 준비되지 않은 것으로 본다", async (t) => {
  const { display } = await displayOf(t, "setTimeout(()=>{},5000)", 300);
  assert.equal(display, null);
});

test("가상 디스플레이의 화면 크기가 Chromium 창 크기와 같고 TCP 로 받지 않는다", async (t) => {
  const { args: received } = await displayOf(t, "fs.writeSync(3,'7\\n')");
  const args = received();
  assert.deepEqual(args.slice(0, 2), ["-displayfd", "3"]);
  assert.ok(args.includes(`${SCREEN_WIDTH}x${SCREEN_HEIGHT}x24`));
  assert.equal(args[args.indexOf("-nolisten") + 1], "tcp");
});
