// 브라우저 entrypoint 가 프로필 잠금을 다루고, 가상 디스플레이 위에 Chromium 을 headless 없이 띄우는지 확인한다.

import assert from "node:assert/strict";
import { spawn, type StdioOptions } from "node:child_process";
import { closeSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Readable } from "node:stream";
import test, { type TestContext } from "node:test";
import { createInterface } from "node:readline";
import {
  type Child, DISPLAY_FAILED, type NamedChild, RENDERER_PROCESS_LIMIT, type EntrypointHost, SCREEN_HEIGHT, SCREEN_WIDTH, WINDOW_SIZE,
  clearSingletons, holdProfile, main, stopChildren, waitDisplay, wrapChild, xvfbCommand,
} from "../entrypoint.ts";

const ENTRYPOINT = new URL("../entrypoint.ts", import.meta.url).pathname;

function tempDir(t: TestContext): string {
  const directory = mkdtempSync(join(tmpdir(), "browser-entrypoint-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  return directory;
}

/** console.error 를 잠시 모은다. 테스트 출력에 섞이지 않게 한다. */
function captureStderr(t: TestContext): string[] {
  const lines: string[] = [];
  t.mock.method(console, "error", (line: string) => lines.push(line));
  return lines;
}

test("다른 호스트 이름의 잠금 링크를 지우고 링크가 가리키는 파일과 다른 프로필 파일은 남긴다", t => {
  const directory = tempDir(t);
  const profile = join(directory, "profile");
  mkdirSync(profile);
  const target = join(directory, "outside");
  writeFileSync(target, "fixture");
  symlinkSync("previous-container-21", join(profile, "SingletonLock"));
  symlinkSync(target, join(profile, "SingletonSocket"));
  symlinkSync("1234567890", join(profile, "SingletonCookie"));
  writeFileSync(join(profile, "Local State"), "{}");

  clearSingletons(profile);

  assert.deepEqual(readdirSync(profile).sort(), ["Local State"]);
  assert.equal(readFileSync(target, "utf8"), "fixture");
});

test("지울 수 없는 잠금 자리는 이름만 알리고 나머지 잠금은 계속 지운다", t => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "SingletonLock"));
  symlinkSync("1234567890", join(profile, "SingletonCookie"));
  const lines = captureStderr(t);

  clearSingletons(profile);

  assert.deepEqual(readdirSync(profile).sort(), ["SingletonLock"]);
  assert.equal(lines.length, 1);
  assert.match(lines[0], /^singleton cleanup failed: SingletonLock E[A-Z]+$/);
});

test("잠금이 없는 새 프로필은 그대로 둔다", t => {
  const profile = tempDir(t);
  clearSingletons(profile);
  assert.deepEqual(readdirSync(profile), []);
});

test("다른 프로세스가 프로필 잠금을 쥐고 있으면 거절되고, 그 프로세스가 SIGKILL 로 끝나면 잡힌다", async t => {
  const profile = tempDir(t);
  const script = `import { holdProfile } from ${JSON.stringify(ENTRYPOINT)};
if (holdProfile(process.argv[1]) === null) process.exit(3);
console.log("held");
setInterval(() => {}, 1000);`;
  const holder = spawn(process.execPath, ["--input-type=module", "-e", script, profile], { stdio: ["ignore", "pipe", "inherit"] });
  t.after(() => holder.kill("SIGKILL"));
  const [line] = await createInterface({ input: holder.stdout })[Symbol.asyncIterator]().next().then(result => [result.value]);
  assert.equal(line, "held");

  assert.equal(holdProfile(profile), null);

  holder.kill("SIGKILL");
  await new Promise(resolve => holder.once("exit", resolve));
  const fd = holdProfile(profile);
  assert.notEqual(fd, null);
  closeSync(fd!);
});

/** 디스플레이 번호를 fd 3 에 적는 Xvfb 대역을 띄우고 자식과 읽는 쪽을 돌려준다. */
function fakeXvfb(t: TestContext, script: string): { child: Child; ready: Readable } {
  const process = spawn(globalThis.process.execPath, ["-e", script], { stdio: ["ignore", "ignore", "inherit", "pipe"] });
  const ready = process.stdio[3] as Readable;
  t.after(() => {
    ready.destroy();
    process.kill("SIGKILL");
  });
  return { child: wrapChild(process), ready };
}

test("Xvfb 가 준비되며 적은 번호를 `:<번호>` 로 돌려준다. 번호를 나눠 적어도 줄 끝까지 읽는다", async t => {
  const { child, ready } = fakeXvfb(t, "const fs=require('fs'); fs.writeSync(3,'4'); setTimeout(()=>fs.writeSync(3,'2\\n'),100); setTimeout(()=>{},5000)");
  assert.equal(await waitDisplay(ready, child, 5000), ":42");
});

test("번호를 적기 전에 Xvfb 가 끝나면 준비되지 않은 것으로 본다", async t => {
  const { child, ready } = fakeXvfb(t, "process.exit(1)");
  assert.equal(await waitDisplay(ready, child, 5000), null);
});

test("번호를 적지 않고 시간이 지나면 준비되지 않은 것으로 본다", async t => {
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

/** 자식 프로세스 대역이다. 끈 순서를 함께 기록한다. */
class FakeChild implements Child {
  exitCode: number | null;
  readonly exited: Promise<number>;
  private finish: (code: number) => void = () => {};
  private readonly name: string;
  private readonly log: string[];

  constructor(name: string, log: string[], exitCode: number | null = null) {
    this.name = name;
    this.log = log;
    this.exitCode = exitCode;
    this.exited = exitCode === null ? new Promise(resolve => (this.finish = resolve)) : Promise.resolve(exitCode);
  }

  terminate(): void {
    this.log.push(this.name);
    this.end(-15);
  }

  kill(): void {
    this.end(-9);
  }

  private end(code: number): void {
    if (this.exitCode !== null) return;
    this.exitCode = code;
    this.finish(code);
  }
}

interface Started {
  command: string[];
  env?: NodeJS.ProcessEnv;
  stdio: StdioOptions;
}

/** entrypoint 를 대역 자식들로 실행해 종료 코드, 시작한 명령, 끈 순서를 돌려준다. */
/** main 을 부르고 테스트 프로세스의 umask 를 되돌린다. 잡은 프로필 잠금 fd 는 테스트가 끝나면 닫는다. */
async function callMain(t: TestContext, host: Omit<EntrypointHost, "holdProfile">): Promise<number> {
  const umask = process.umask();
  try {
    return await main({
      ...host,
      holdProfile: profile => {
        const fd = holdProfile(profile);
        if (fd !== null) t.after(() => closeSync(fd));
        return fd;
      },
    });
  } finally {
    process.umask(umask);
  }
}

async function runMain(t: TestContext, { display = ":5" as string | null, chromiumExit = 0, signalDuringDisplay = false, port = "40000" } = {}) {
  const profile = tempDir(t);
  const started: Started[] = [];
  const stopped: string[] = [];
  let stop = () => {};
  const host: Omit<EntrypointHost, "holdProfile"> = {
    env: { BROWSER_PROFILE_DIR: profile, BROWSER_CDP_PORT: port, BROWSER_BACKEND_ADDRESS: "127.0.0.1" },
    startDisplay: async () => {
      if (signalDuringDisplay) stop();
      return { child: new FakeChild("xvfb", stopped), display };
    },
    spawn: (command, options) => {
      started.push({ command, ...options });
      const chromium = command[0] === "chromium";
      return new FakeChild(chromium ? "chromium" : "cdp-relay", stopped, chromium ? chromiumExit : null);
    },
    onStopSignal: handler => {
      stop = handler;
    },
  };
  const stderr = captureStderr(t);
  const code = await callMain(t, host);
  return { code, started, stopped, stderr };
}

test("Chromium 이 headless 와 User-Agent 덮어쓰기 없이 정한 창 크기로 가상 디스플레이에 뜬다", async t => {
  const { code, started } = await runMain(t, { chromiumExit: 0 });

  assert.equal(code, 0);
  const chrome = started.filter(item => item.command[0] === "chromium");
  assert.equal(chrome.length, 1);
  const args = chrome[0].command;
  assert.ok(args.includes(`--window-size=${WINDOW_SIZE}`));
  assert.deepEqual(args.filter(arg => arg.startsWith("--headless") || arg.startsWith("--user-agent")), []);
  assert.equal(args.find(arg => arg.startsWith("--remote-debugging-port")), "--remote-debugging-port=40001");
  assert.equal(chrome[0].env?.DISPLAY, ":5");
  assert.ok(args.some(arg => arg.startsWith("--user-data-dir=") && arg !== "--user-data-dir="));
  assert.ok(args.includes("--enable-unsafe-swiftshader"));
});

test("복원된 탭이 많아도 렌더러 수가 상한을 넘지 않게 Chromium 에 렌더러 상한을 준다(프로세스 수 한도 512 대비)", async t => {
  const { started } = await runMain(t, { chromiumExit: 0 });

  const chrome = started.find(item => item.command[0] === "chromium")!.command;
  assert.deepEqual(chrome.filter(arg => arg.startsWith("--renderer-process-limit=")), [`--renderer-process-limit=${RENDERER_PROCESS_LIMIT}`]);
  assert.ok(RENDERER_PROCESS_LIMIT >= 1 && RENDERER_PROCESS_LIMIT <= 17);
});

test("CDP 중계의 오류 출력을 버리지 않아 연결을 닫은 까닭이 컨테이너 로그에 남는다", async t => {
  const { started } = await runMain(t, { chromiumExit: 0 });

  const relay = started.find(item => item.command[0] !== "chromium")!;
  assert.deepEqual(relay.command.slice(1), ["--v8-pool-size=1", "/usr/local/bin/cdp-relay.ts", "--port", "40000", "--allow", "127.0.0.1"]);
  assert.equal((relay.stdio as string[])[2], "inherit");
  const chrome = started.find(item => item.command[0] === "chromium")!;
  assert.equal((chrome.stdio as string[])[2], "ignore");
});

test("가상 디스플레이가 준비되지 않으면 Chromium 을 띄우지 않고 실패 코드로 끝난다", async t => {
  const { code, started, stopped } = await runMain(t, { display: null });

  assert.equal(code, DISPLAY_FAILED);
  assert.deepEqual(started, []);
  assert.deepEqual(stopped, ["xvfb"]);
});

test("가상 디스플레이를 기다리는 동안 종료 신호가 오면 Chromium 을 띄우지 않고 정상 종료한다", async t => {
  const { code, started, stopped } = await runMain(t, { signalDuringDisplay: true });

  assert.equal(code, 0);
  assert.deepEqual(started, []);
  assert.deepEqual(stopped, ["xvfb"]);
});

test("Chromium 이 끝나면 그 종료 코드로 끝나고 남은 중계와 가상 디스플레이를 끈다", async t => {
  const { code, stopped, stderr } = await runMain(t, { chromiumExit: 21 });

  assert.equal(code, 21);
  assert.deepEqual(stopped, ["xvfb", "cdp-relay"]);
  assert.ok(stderr.includes("browser child exited: chromium code=21"), stderr.join("\n"));
});

test("다른 컨테이너가 프로필을 쓰고 있으면 자식을 띄우지 않고 75 로 끝난다", async t => {
  const profile = tempDir(t);
  const script = `import { holdProfile } from ${JSON.stringify(ENTRYPOINT)};
holdProfile(process.argv[1]); console.log("held"); setInterval(() => {}, 1000);`;
  const holder = spawn(process.execPath, ["--input-type=module", "-e", script, profile], { stdio: ["ignore", "pipe", "inherit"] });
  t.after(() => holder.kill("SIGKILL"));
  await createInterface({ input: holder.stdout })[Symbol.asyncIterator]().next();
  let displayStarted = false;
  const stderr = captureStderr(t);

  const code = await callMain(t, {
    env: { BROWSER_PROFILE_DIR: profile, BROWSER_CDP_PORT: "40000", BROWSER_BACKEND_ADDRESS: "127.0.0.1" },
    startDisplay: async () => {
      displayStarted = true;
      return { child: new FakeChild("xvfb", []), display: ":5" };
    },
    spawn: () => assert.fail("자식을 띄우면 안 된다"),
    onStopSignal: () => {},
  });

  assert.equal(code, 75);
  assert.equal(displayStarted, false);
  assert.deepEqual(stderr, ["browser profile is used by another container"]);
});

test("CDP 포트가 비었거나 숫자가 아니면 자식을 띄우지 않고 실패한다", async t => {
  for (const port of ["", " ", "47311x"]) {
    await assert.rejects(runMain(t, { port }), /BROWSER_CDP_PORT/, JSON.stringify(port));
  }
});

test("main 을 불러도 테스트 프로세스의 umask 가 그대로다", async t => {
  const before = process.umask();
  await runMain(t);
  assert.equal(process.umask(), before);
});

test("끌 때 Chromium 을 먼저 끄고 가상 디스플레이를 나중에 끈다", async () => {
  const stopped: string[] = [];
  const named: NamedChild[] = [
    ["xvfb", new FakeChild("xvfb", stopped)], ["chromium", new FakeChild("chromium", stopped)], ["cdp-relay", new FakeChild("cdp-relay", stopped)],
  ];

  await stopChildren(named);

  assert.deepEqual(stopped, ["chromium", "xvfb", "cdp-relay"]);
});

test("종료 신호에 끝나지 않는 자식은 정한 시간 뒤 강제로 끝낸다", async () => {
  const stubborn = new FakeChild("chromium", []);
  stubborn.terminate = () => {};

  await stopChildren([["chromium", stubborn]], 50);

  assert.equal(stubborn.exitCode, -9);
});

test("실제 자식이 신호로 끝나면 Python 의 returncode 처럼 음수 신호 번호로 알린다", async () => {
  const child = wrapChild(spawn(process.execPath, ["-e", "setTimeout(()=>{},5000)"], { stdio: "ignore" }));
  child.kill();
  assert.equal(await child.exited, -9);
  assert.equal(child.exitCode, -9);
});
