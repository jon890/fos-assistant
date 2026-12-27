// 브라우저 entrypoint 가 프로필 잠금을 다루고, 가상 디스플레이 위에 Chromium 을 headless 없이 띄우는지 확인한다.

import assert from "node:assert/strict";
import { spawn, type StdioOptions } from "node:child_process";
import {
  closeSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { once } from "node:events";
import { createServer } from "node:http";
import { type AddressInfo, connect } from "node:net";
import type { Readable } from "node:stream";
import test, { type TestContext } from "node:test";
import { createInterface } from "node:readline";
import {
  CDP_FAILED,
  CDP_POLL_MS,
  CDP_TIMEOUT_MS,
  type Child,
  DISPLAY_FAILED,
  RENDERER_PROCESS_LIMIT,
  type EntrypointHost,
  SCREEN_HEIGHT,
  SCREEN_WIDTH,
  SERVICE_FAILED,
  SERVICE_HEAP_MB,
  WINDOW_SIZE,
  chromiumCommand,
  clearSingletons,
  closeChromium,
  holdProfile,
  KOREAN_LANGUAGES,
  listening,
  preferKorean,
  main,
  readServiceKey,
  removeOldLogs,
  stopChildren,
  stopChromium,
  waitDisplay,
  wrapChild,
  xvfbCommand,
} from "../../entrypoint.ts";

const ENTRYPOINT = new URL("../../entrypoint.ts", import.meta.url).pathname;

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

test("Chromium을 한국어 화면으로 띄우고 요청 언어는 한국어 뒤에 영어를 둔다", () => {
  const args = chromiumCommand("/profile", 9222);
  assert.ok(args.includes("--lang=ko-KR"));
  assert.ok(args.includes("--accept-lang=ko-KR,ko,en-US,en"));
  assert.equal(args.at(-1), "about:blank");
  assert.ok(
    args.includes("--kiosk-printing"),
    "페이지가 부른 인쇄가 탭을 멈추지 않고 PDF 로 저장된다",
  );
});

test("이미 있는 프로필의 언어 목록이 Chromium 기본값이면 한국어를 앞에 두고 다른 설정은 그대로 둔다", (t) => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "Default"));
  const file = join(profile, "Default", "Preferences");
  writeFileSync(
    file,
    JSON.stringify({ intl: { selected_languages: "en-US,en" }, other: 1 }),
  );
  preferKorean(profile);
  assert.deepEqual(JSON.parse(readFileSync(file, "utf-8")), {
    intl: {
      selected_languages: KOREAN_LANGUAGES,
      accept_languages: KOREAN_LANGUAGES,
    },
    other: 1,
  });
});

test("사람이 고른 언어 목록과 프로필 없는 새 자리는 건드리지 않는다", (t) => {
  const profile = tempDir(t);
  preferKorean(profile);
  assert.equal(existsSync(join(profile, "Default", "Preferences")), false);
  mkdirSync(join(profile, "Default"));
  const file = join(profile, "Default", "Preferences");
  writeFileSync(
    file,
    JSON.stringify({ intl: { selected_languages: "ja,en" } }),
  );
  preferKorean(profile);
  assert.equal(
    JSON.parse(readFileSync(file, "utf-8")).intl.selected_languages,
    "ja,en",
  );
});

test("이전 이미지가 만든 한국어 프로필에도 영어를 뒤에 붙인다", (t) => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "Default"));
  const file = join(profile, "Default", "Preferences");
  writeFileSync(
    file,
    JSON.stringify({
      intl: {
        selected_languages: "ko-KR,ko",
        accept_languages: "ko-KR,ko,en-US,en",
      },
    }),
  );
  preferKorean(profile);
  assert.deepEqual(JSON.parse(readFileSync(file, "utf-8")).intl, {
    selected_languages: KOREAN_LANGUAGES,
    accept_languages: KOREAN_LANGUAGES,
  });
});

test("언어 목록 파일이 링크면 따라가지 않고 그대로 둔다", (t) => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "Default"));
  const target = join(profile, "elsewhere.json");
  writeFileSync(
    target,
    JSON.stringify({ intl: { selected_languages: "en-US,en" } }),
  );
  symlinkSync(target, join(profile, "Default", "Preferences"));
  preferKorean(profile);
  assert.equal(
    JSON.parse(readFileSync(target, "utf-8")).intl.selected_languages,
    "en-US,en",
  );
});

test("다른 호스트 이름의 잠금 링크를 지우고 링크가 가리키는 파일과 다른 프로필 파일은 남긴다", (t) => {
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

test("지울 수 없는 잠금 자리는 이름만 알리고 나머지 잠금은 계속 지운다", (t) => {
  const profile = tempDir(t);
  mkdirSync(join(profile, "SingletonLock"));
  symlinkSync("1234567890", join(profile, "SingletonCookie"));
  const lines = captureStderr(t);

  clearSingletons(profile);

  assert.deepEqual(readdirSync(profile).sort(), ["SingletonLock"]);
  assert.equal(lines.length, 1);
  assert.match(lines[0], /^singleton cleanup failed: SingletonLock E[A-Z]+$/);
});

test("잠금이 없는 새 프로필은 그대로 둔다", (t) => {
  const profile = tempDir(t);
  clearSingletons(profile);
  assert.deepEqual(readdirSync(profile), []);
});

test("다른 프로세스가 프로필 잠금을 쥐고 있으면 거절되고, 그 프로세스가 SIGKILL 로 끝나면 잡힌다", async (t) => {
  const profile = tempDir(t);
  const script = `import { holdProfile } from ${JSON.stringify(ENTRYPOINT)};
if (holdProfile(process.argv[1]) === null) process.exit(3);
console.log("held");
setInterval(() => {}, 1000);`;
  const holder = spawn(
    process.execPath,
    ["--input-type=module", "-e", script, profile],
    { stdio: ["ignore", "pipe", "inherit"] },
  );
  t.after(() => holder.kill("SIGKILL"));
  const [line] = await createInterface({ input: holder.stdout })
    [Symbol.asyncIterator]()
    .next()
    .then((result) => [result.value]);
  assert.equal(line, "held");

  assert.equal(holdProfile(profile), null);

  holder.kill("SIGKILL");
  await new Promise((resolve) => holder.once("exit", resolve));
  const fd = holdProfile(profile);
  assert.notEqual(fd, null);
  closeSync(fd!);
});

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
    this.exited =
      exitCode === null
        ? new Promise((resolve) => (this.finish = resolve))
        : Promise.resolve(exitCode);
  }

  terminate(): void {
    this.log.push(this.name);
    this.end(-15);
  }

  /** 닫기 요청을 받아 스스로 끝난다. */
  close(): void {
    this.log.push(this.name);
    this.end(0);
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
async function callMain(
  t: TestContext,
  host: Omit<EntrypointHost, "holdProfile">,
): Promise<number> {
  const umask = process.umask();
  try {
    return await main({
      ...host,
      holdProfile: (profile) => {
        const fd = holdProfile(profile);
        if (fd !== null) t.after(() => closeSync(fd));
        return fd;
      },
    });
  } finally {
    process.umask(umask);
  }
}

interface RunOptions {
  display?: string | null;
  /** Chromium 대역의 종료 코드다. null 이면 끝나지 않고 종료 신호를 기다린다. */
  chromiumExit?: number | null;
  signalDuringDisplay?: boolean;
  port?: string;
  /** n 번째(0부터) 서비스 대역이 바로 끝날 종료 코드다. null 이면 끝나지 않는다. */
  serviceExit?: (index: number) => number | null;
  healthy?: (index: number) => boolean;
  /** n 번째 서비스를 띄울 때의 시각이다. */
  clock?: (spawned: number) => number;
  /** 서비스를 이만큼 띄운 뒤 종료 신호를 보낸다. */
  stopAfterServices?: number;
  profile?: string;
  beforeChromium?: () => void;
  /** Chromium 대역이 CDP 포트를 열기까지 확인하는 횟수다. 주지 않으면 바로 연다. */
  cdpOpensAfter?: number;
  /** 포트가 열리면 제한 시간을 넘긴 뒤 종료 신호를 보낸다. */
  stopAfterCdpOpens?: boolean;
  /** Chromium 대역이 닫기 요청에 답하는지다. */
  closeAnswered?: boolean;
}

async function runMain(t: TestContext, options: RunOptions = {}) {
  const {
    display = ":5",
    chromiumExit = 0,
    signalDuringDisplay = false,
    port = "40000",
  } = options;
  const profile = options.profile ?? tempDir(t);
  const started: Started[] = [];
  const stopped: string[] = [];
  const services: {
    command: string[];
    env: NodeJS.ProcessEnv;
    key: string | null;
    child: FakeChild;
  }[] = [];
  const sleeps: number[] = [];
  const closePorts: number[] = [];
  const cdpPorts: number[] = [];
  let slept = 0;
  let chromium: FakeChild | undefined;
  let stop = () => {};
  const host: Omit<EntrypointHost, "holdProfile"> = {
    env: {
      BROWSER_PROFILE_DIR: profile,
      BROWSER_CDP_PORT: port,
      BROWSER_BACKEND_ADDRESS: "127.0.0.1",
    },
    startDisplay: async () => {
      if (signalDuringDisplay) stop();
      return { child: new FakeChild("xvfb", stopped), display };
    },
    spawn: (command, spawnOptions) => {
      started.push({ command, ...spawnOptions });
      assert.equal(command[0], "chromium");
      options.beforeChromium?.();
      return (chromium = new FakeChild("chromium", stopped, chromiumExit));
    },
    closeChromium: async (cdpPort) => {
      closePorts.push(cdpPort);
      if (options.closeAnswered === false) return false;
      chromium?.close();
      return true;
    },
    spawnService: (command, spawnOptions, key) => {
      const index = services.length;
      const child = new FakeChild(
        "browser-service",
        stopped,
        options.serviceExit?.(index) ?? null,
      );
      services.push({ command, env: spawnOptions.env, key, child });
      if (
        options.stopAfterServices !== undefined &&
        services.length >= options.stopAfterServices
      )
        setImmediate(() => stop());
      return child;
    },
    serviceHealthy: async () => options.healthy?.(services.length - 1) ?? true,
    listening: (cdpPort) => {
      const open = cdpPorts.push(cdpPort) > (options.cdpOpensAfter ?? 0);
      if (open && options.stopAfterCdpOpens) {
        // 포트가 열린 뒤에 제한 시간이 지나도 도는지 보려고, 시각을 넘기고 다른 일이 돌 차례를 준 다음 멈춘다
        slept += CDP_TIMEOUT_MS * 2;
        void (async () => {
          for (let turn = 0; turn < 20; turn++)
            await new Promise((resolve) => setImmediate(resolve));
          stop();
        })();
      }
      return open;
    },
    now: () => options.clock?.(services.length) ?? slept,
    // 살아 있음 확인과 CDP 포트 확인의 간격은 다음 차례로 넘기고, 다시 띄우기 간격만 기록한다
    sleep: (ms) => {
      if (ms === CDP_POLL_MS) slept += ms;
      else if (ms !== 2_000) sleeps.push(ms);
      return new Promise((resolve) => setImmediate(resolve));
    },
    onStopSignal: (handler) => {
      stop = handler;
    },
  };
  const stderr = captureStderr(t);
  const code = await callMain(t, host);
  return {
    code,
    started,
    stopped,
    stderr,
    services,
    sleeps,
    profile,
    closePorts,
    cdpPorts,
    chromium,
  };
}

test("Chromium 이 headless 와 User-Agent 덮어쓰기 없이 정한 창 크기로 가상 디스플레이에 뜬다", async (t) => {
  const { code, started } = await runMain(t, { chromiumExit: 0 });

  assert.equal(code, 0);
  const chrome = started.filter((item) => item.command[0] === "chromium");
  assert.equal(chrome.length, 1);
  const args = chrome[0].command;
  assert.ok(args.includes(`--window-size=${WINDOW_SIZE}`));
  assert.deepEqual(
    args.filter(
      (arg) => arg.startsWith("--headless") || arg.startsWith("--user-agent"),
    ),
    [],
  );
  assert.equal(
    args.find((arg) => arg.startsWith("--remote-debugging-port")),
    "--remote-debugging-port=40001",
  );
  assert.equal(chrome[0].env?.DISPLAY, ":5");
  assert.ok(
    args.some(
      (arg) => arg.startsWith("--user-data-dir=") && arg !== "--user-data-dir=",
    ),
  );
  assert.ok(args.includes("--enable-unsafe-swiftshader"));
});

test("복원된 탭이 많아도 렌더러 수가 상한을 넘지 않게 Chromium 에 렌더러 상한을 준다(프로세스 수 한도 512 대비)", async (t) => {
  const { started } = await runMain(t, { chromiumExit: 0 });

  const chrome = started.find(
    (item) => item.command[0] === "chromium",
  )!.command;
  assert.deepEqual(
    chrome.filter((arg) => arg.startsWith("--renderer-process-limit=")),
    [`--renderer-process-limit=${RENDERER_PROCESS_LIMIT}`],
  );
  assert.ok(RENDERER_PROCESS_LIMIT >= 1 && RENDERER_PROCESS_LIMIT <= 17);
});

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

test("Chromium 이 CDP 포트를 열지 못한 채 돌면 77 로 끝나고 Chromium 과 서비스, 가상 디스플레이를 끈다", async (t) => {
  const { code, cdpPorts, stopped, stderr } = await runMain(t, {
    chromiumExit: null,
    cdpOpensAfter: Infinity,
  });

  assert.equal(code, CDP_FAILED);
  assert.equal(cdpPorts[0], 40001);
  assert.equal(cdpPorts.length, CDP_TIMEOUT_MS / CDP_POLL_MS + 1);
  assert.ok(stderr.includes("browser cdp port did not open"));
  assert.deepEqual(stopped, ["chromium", "browser-service", "xvfb"]);
});

test("CDP 포트가 정한 시간 안에 늦게 열리면 끝내지 않는다", async (t) => {
  const { code, cdpPorts } = await runMain(t, {
    chromiumExit: null,
    cdpOpensAfter: 10,
    stopAfterCdpOpens: true,
  });

  assert.equal(code, 0);
  assert.equal(cdpPorts.length, 11);
});

test(
  "자기 자신에게 붙은 접속이 쥔 포트는 열리지 않은 것으로 보고, 연결을 받기 시작하면 열린 것으로 본다",
  { skip: process.platform !== "linux" && "/proc/net/tcp 가 없다" },
  async (t) => {
    const server = createServer().listen(0, "127.0.0.1");
    await once(server, "listening");
    const { port } = server.address() as AddressInfo;
    assert.equal(listening(port), true);
    server.close();
    await once(server, "close");
    assert.equal(listening(port), false);

    const own = connect({
      port,
      host: "127.0.0.1",
      localPort: port,
      localAddress: "127.0.0.1",
    });
    t.after(() => own.destroy());
    await once(own, "connect");
    assert.equal(own.remotePort, own.localPort);
    assert.equal(listening(port), false);
  },
);

test("다른 컨테이너가 프로필을 쓰고 있으면 자식을 띄우지 않고 75 로 끝난다", async (t) => {
  const profile = tempDir(t);
  const script = `import { holdProfile } from ${JSON.stringify(ENTRYPOINT)};
holdProfile(process.argv[1]); console.log("held"); setInterval(() => {}, 1000);`;
  const holder = spawn(
    process.execPath,
    ["--input-type=module", "-e", script, profile],
    { stdio: ["ignore", "pipe", "inherit"] },
  );
  t.after(() => holder.kill("SIGKILL"));
  await createInterface({ input: holder.stdout })
    [Symbol.asyncIterator]()
    .next();
  let displayStarted = false;
  const stderr = captureStderr(t);

  const code = await callMain(t, {
    env: {
      BROWSER_PROFILE_DIR: profile,
      BROWSER_CDP_PORT: "40000",
      BROWSER_BACKEND_ADDRESS: "127.0.0.1",
    },
    startDisplay: async () => {
      displayStarted = true;
      return { child: new FakeChild("xvfb", []), display: ":5" };
    },
    spawn: () => assert.fail("자식을 띄우면 안 된다"),
    spawnService: () => assert.fail("서비스를 띄우면 안 된다"),
    serviceHealthy: async () => true,
    now: () => 0,
    sleep: async () => {},
    onStopSignal: () => {},
  });

  assert.equal(code, 75);
  assert.equal(displayStarted, false);
  assert.deepEqual(stderr, ["browser profile is used by another container"]);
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

test("Chromium 이 닫기 요청에 답하고도 끝나지 않으면 정한 시간 뒤 강제로 끝낸다", async () => {
  const stopped: string[] = [];
  const chromium = new FakeChild("chromium", stopped);

  await stopChromium(chromium, async () => true, 50);

  assert.equal(chromium.exitCode, -9);
  assert.deepEqual(stopped, []);
});

test("닫기 요청과 종료 신호에 모두 답이 없어도 정한 시간 뒤 강제로 끝낸다", async (t) => {
  captureStderr(t);
  const chromium = new FakeChild("chromium", []);
  chromium.terminate = () => {};

  await stopChromium(chromium, async () => false, 50);

  assert.equal(chromium.exitCode, -9);
});

test("닫기 요청은 연결을 받고 답하지 않는 Chromium 을 정한 시간까지만 기다린다", async (t) => {
  const silent = createServer(() => {}).listen(0, "127.0.0.1");
  await once(silent, "listening");
  t.after(() => {
    silent.closeAllConnections();
    silent.close();
  });
  const { port } = silent.address() as AddressInfo;

  const started = performance.now();
  assert.equal(await closeChromium(port, 100), false);
  assert.ok(performance.now() - started < 2_000);
});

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

// 브라우저 서비스

const KEY_TEXT = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=\n";

function writeKey(profile: string, text = KEY_TEXT): string {
  mkdirSync(join(profile, ".fos-service"), { recursive: true });
  const file = join(profile, ".fos-service", "key");
  writeFileSync(file, text, { mode: 0o600 });
  return file;
}

test("열쇠 파일을 Chromium 을 띄우기 전에 읽어 지우고 서비스에 넘긴다. 실행 인자와 환경 변수에는 열쇠가 없다", async (t) => {
  const profile = tempDir(t);
  const file = writeKey(profile);
  let keyAtChromium = true;

  const { services } = await runMain(t, {
    profile,
    beforeChromium: () => (keyAtChromium = existsSync(file)),
  });

  assert.equal(keyAtChromium, false);
  assert.equal(existsSync(file), false);
  assert.equal(services.length, 1);
  assert.equal(services[0].key, KEY_TEXT);
  const command = services[0].command;
  assert.ok(!command.join(" ").includes(KEY_TEXT.trim()));
  assert.ok(
    !Object.values(services[0].env).some((value) =>
      value?.includes(KEY_TEXT.trim()),
    ),
  );
  assert.equal(services[0].env.UV_THREADPOOL_SIZE, "1");
  assert.deepEqual(command.slice(1, 4), [
    "--v8-pool-size=1",
    `--max-old-space-size=${SERVICE_HEAP_MB}`,
    "/usr/local/lib/browser-service/server/server.ts",
  ]);
  assert.deepEqual(command.slice(4), [
    "--port",
    "40002",
    "--cdp-port",
    "40001",
    "--allow",
    "127.0.0.1",
  ]);
});

test("열쇠 파일이 없으면 열쇠 없이 서비스를 띄우고 다른 자식은 그대로 띄운다", async (t) => {
  const { services, started } = await runMain(t);
  assert.equal(services[0].key, null);
  assert.deepEqual(
    started.map((item) => item.command[0]),
    ["chromium"],
  );
});

test(".fos-service 가 링크이면 링크를 따라가지 않고 열쇠 없이 간다", (t) => {
  const profile = tempDir(t);
  const outside = tempDir(t);
  writeFileSync(join(outside, "key"), KEY_TEXT);
  symlinkSync(outside, join(profile, ".fos-service"));
  captureStderr(t);

  assert.equal(readServiceKey(profile), null);
  assert.equal(readFileSync(join(outside, "key"), "utf8"), KEY_TEXT);
});

test("열쇠 파일이 링크이면 가리키는 파일을 읽지 않고 링크만 지운다", (t) => {
  const profile = tempDir(t);
  const outside = tempDir(t);
  writeFileSync(join(outside, "secret"), "outside");
  mkdirSync(join(profile, ".fos-service"));
  symlinkSync(join(outside, "secret"), join(profile, ".fos-service", "key"));
  const lines = captureStderr(t);

  assert.equal(readServiceKey(profile), null);
  assert.equal(existsSync(join(profile, ".fos-service", "key")), false);
  assert.equal(readFileSync(join(outside, "secret"), "utf8"), "outside");
  assert.match(
    lines.join("\n"),
    /browser service key read failed kind=E[A-Z]+/,
  );
});

test("앞 이미지가 남긴 동작 기록 폴더만 지우고, 폴더가 링크이면 가리키는 곳은 그대로 둔다", (t) => {
  const profile = tempDir(t);
  const outside = tempDir(t);
  const log = join(profile, ".fos-service", "log");
  removeOldLogs(profile);
  mkdirSync(log, { recursive: true });
  writeFileSync(join(log, "actions-2026-12-09-001.jsonl"), "{}");
  writeFileSync(join(profile, ".fos-service", "keep"), "keep");
  removeOldLogs(profile);
  assert.equal(existsSync(log), false);
  assert.ok(existsSync(join(profile, ".fos-service", "keep")));

  writeFileSync(join(outside, "keep"), "keep");
  symlinkSync(outside, log);
  removeOldLogs(profile);
  assert.equal(existsSync(log), false);
  assert.ok(existsSync(join(outside, "keep")));

  const linked = tempDir(t);
  mkdirSync(join(outside, "log"));
  symlinkSync(outside, join(linked, ".fos-service"));
  removeOldLogs(linked);
  assert.ok(existsSync(join(outside, "log")));
});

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

test("Chromium 이 끝나 모두 멈출 때 서비스도 함께 끈다", async (t) => {
  const { stopped } = await runMain(t, { chromiumExit: 0 });
  assert.ok(stopped.includes("browser-service"));
});
