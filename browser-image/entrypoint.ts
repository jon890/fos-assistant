// 가상 디스플레이에 Chromium 을 headless 없이 띄우고, loopback CDP 를 브라우저 망으로 연결한다.
//
// 세 자식(가상 디스플레이, Chromium, CDP 중계) 가운데 하나가 끝나면 모두 멈춘다.
// headless 로 되돌리는 설정은 두지 않는다(ADR-20261207 / browser-image-headful).
// 이미지의 node 가 타입 제거로 바로 실행한다. 그래서 enum 처럼 타입 제거로 지울 수 없는 문법을 쓰지 않는다.

import { spawn, spawnSync, type ChildProcess, type StdioOptions } from "node:child_process";
import { closeSync, constants, openSync, unlinkSync } from "node:fs";
import { constants as osConstants } from "node:os";
import { join } from "node:path";
import type { Readable } from "node:stream";

// Chrome은 정상 종료에서도 이 잠금을 남긴다. 잠금에는 앞 컨테이너의 호스트 이름이 적혀 있어,
// 지우지 않으면 다음 컨테이너의 Chrome이 다른 컴퓨터가 쓰는 프로필로 보고 종료 코드 21로 끝난다.
export const SINGLETONS = ["SingletonLock", "SingletonSocket", "SingletonCookie"];
// 프로필을 쓰는 컨테이너가 쥐는 파일 잠금이다. bind mount는 호스트의 같은 파일이라 컨테이너 사이에서도 걸리고,
// 프로세스가 SIGKILL로 끝나도 커널이 풀어 준다.
export const PROFILE_LOCK = ".container-lock";
// 다른 컨테이너가 이 프로필을 쓰고 있어 시작하지 않았다.
export const PROFILE_BUSY = 75;
// 가상 디스플레이가 정한 시간 안에 준비되지 않았다.
export const DISPLAY_FAILED = 70;
// 화면과 창의 크기다. 크기를 정하지 않으면 새 탭이 좁은(모바일) 배치로 열려 구매 단추 같은 요소를 찾지 못했다.
export const SCREEN_WIDTH = 1920;
export const SCREEN_HEIGHT = 1080;
export const WINDOW_SIZE = `${SCREEN_WIDTH},${SCREEN_HEIGHT}`;
const DISPLAY_TIMEOUT_MS = 10_000;
// 끌 때 Chromium 이 프로필을 정상 종료로 남길 시간이다. 그 뒤에 중계와 가상 디스플레이를 끈다.
// 가상 디스플레이를 먼저 끄면 Chromium 이 X 연결을 잃고 비정상 종료해 「이전 세션 이어서 열기」 가 흔들린다.
export const CHROMIUM_STOP_MS = 8_000;
// 렌더러 프로세스 수의 상한이다. 운영 컨테이너는 프로세스(스레드 포함) 수 한도 512 를 받는다(값은 운영 저장소가 갖는다).
// 2026-12-08 운영에서 한도에 닿았을 때 렌더러 20개가 스레드 407개(하나에 약 20개)를 썼고, 렌더러 밖 Chromium 프로세스가 약 100개를 썼다.
// 그 100개와 중계, 시작 스크립트, Xvfb 를 빼면 렌더러에 남는 자리는 약 17개다(중계와 시작 스크립트는 node 하나에 스레드 4개로 고정이다).
// 무거운 페이지에서 렌더러 하나의 스레드가 두 배로 느는 것을 감안해 그 절반인 8 로 둔다.
// 이 값은 느슨한 상한이다. 넘으면 Chromium 이 같은 사이트의 탭끼리만 렌더러를 함께 쓰고, 사이트 격리 때문에 서로 다른 사이트의 탭은
// 여전히 렌더러를 따로 띄운다. 그래서 다른 사이트 탭이 많으면 8개를 넘을 수 있고, 켤 때 복원된 탭을 닫는 정리와 되살리기 상한이 함께 막는다.
export const RENDERER_PROCESS_LIMIT = 8;
// CDP 중계 스크립트의 이미지 안 경로다. Dockerfile 이 이 자리에 둔다.
const RELAY_SCRIPT = "/usr/local/bin/cdp-relay.ts";
// node 가 켤 때 만드는 V8 작업 스레드를 하나로 줄인다. 기본값이면 node 하나가 스레드 7개, 이 값이면 4개다(2026-12-08 이미지에서 측정).
// 스레드도 컨테이너의 프로세스 수 한도를 쓴다. Dockerfile 의 ENTRYPOINT 와 HEALTHCHECK 도 같은 값을 준다.
export const NODE_FLAGS = ["--v8-pool-size=1"];
// Node 에는 flock 이 없다. 이 프로세스가 연 잠금 파일의 fd 를 자식 perl 의 fd 3 으로 넘겨 flock(2) 을 걸게 한다.
// flock 잠금은 열린 파일 설명에 붙으므로 perl 이 끝나도 이 프로세스가 fd 를 연 동안 남고, 이 프로세스가 SIGKILL 로 끝나도 커널이 푼다.
// perl 은 Debian 의 필수 패키지(perl-base)라 기반 이미지에 늘 있고, 개발 맥에도 있어 테스트가 같은 길을 탄다.
const LOCK_HELPER = ["perl", "-MFcntl=:flock", "-e", "open(my $f, '+<&=', 3) or exit 71; flock($f, LOCK_EX | LOCK_NB) or exit 75; exit 0"];
const LOCK_BUSY_STATUS = 75;

/** 자식 프로세스다. exitCode 는 Python 의 returncode 처럼 신호로 끝나면 음수의 신호 번호다. */
export interface Child {
  readonly exitCode: number | null;
  readonly exited: Promise<number>;
  terminate(): void;
  kill(): void;
}

/** 자식을 부르는 이름과 함께 묶는다. 끌 때와 끝난 자식을 알릴 때 이름을 쓴다. */
export type NamedChild = [name: string, child: Child];

/** Node 의 자식 프로세스를 Child 로 감싼다. 띄우지 못하면(실행 파일 없음 등) 종료 코드 1 로 끝난 것으로 본다. */
export function wrapChild(process: ChildProcess): Child {
  let code: number | null = null;
  const exited = new Promise<number>(resolve => {
    const finish = (value: number) => {
      if (code !== null) return;
      code = value;
      resolve(value);
    };
    process.once("exit", (exitCode, signal) => finish(exitCode ?? -(signal ? osConstants.signals[signal] : 1)));
    process.once("error", () => {
      if (process.pid === undefined) finish(1);
    });
  });
  return {
    get exitCode() {
      return code;
    },
    exited,
    terminate: () => void process.kill("SIGTERM"),
    kill: () => void process.kill("SIGKILL"),
  };
}

/** 프로필 잠금을 쥐고 그 fd를 돌려준다. 다른 컨테이너가 쥐고 있으면 null 이다. fd는 끝날 때까지 연 채로 둔다. */
export function holdProfile(profile: string): number | null {
  const fd = openSync(join(profile, PROFILE_LOCK), constants.O_RDWR | constants.O_CREAT | constants.O_NOFOLLOW, 0o600);
  const result = spawnSync(LOCK_HELPER[0], LOCK_HELPER.slice(1), { stdio: ["ignore", "ignore", "inherit", fd] });
  if (result.status === 0) return fd;
  closeSync(fd);
  if (result.status === LOCK_BUSY_STATUS) return null;
  throw new Error(`profile lock helper failed: status=${result.status} ${result.error?.message ?? ""}`.trim());
}

/** 프로필 잠금을 쥔 뒤에만 부른다. 앞 컨테이너가 남긴 Chrome 잠금을 링크를 따라가지 않고 지운다. */
export function clearSingletons(profile: string): void {
  for (const name of SINGLETONS) {
    try {
      unlinkSync(join(profile, name));
    } catch (error) {
      const code = (error as NodeJS.ErrnoException).code;
      if (code === "ENOENT") continue;
      // 지우지 못하면 Chrome이 스스로 판단하게 둔다. 남아 있으면 종료 코드 21이다
      console.error(`singleton cleanup failed: ${name} ${code ?? (error as Error).name}`);
    }
  }
}

/** 가상 디스플레이 명령. 번호는 Xvfb 가 빈 것을 골라 준비가 끝나면 readyFd 에 적는다. TCP 로는 받지 않는다. */
export function xvfbCommand(readyFd: number): string[] {
  return ["Xvfb", "-displayfd", String(readyFd), "-screen", "0", `${SCREEN_WIDTH}x${SCREEN_HEIGHT}x24`, "-nolisten", "tcp"];
}

/** Xvfb 가 적은 디스플레이 번호를 읽어 `:<번호>` 로 돌려준다. 그 전에 끝나거나 시간이 지나면 null 이다. */
export function waitDisplay(ready: Readable, child: Child, timeoutMs: number): Promise<string | null> {
  return new Promise(resolve => {
    let data = "";
    const finish = (value: string | null) => {
      clearTimeout(timer);
      ready.off("data", onData);
      ready.off("end", onEnd);
      resolve(value);
    };
    const onData = (chunk: Buffer) => {
      data += chunk.toString("latin1");
      const newline = data.indexOf("\n");
      if (newline < 0) return;
      const number = data.slice(0, newline).trim();
      finish(/^\d+$/.test(number) ? `:${number}` : null);
    };
    const onEnd = () => finish(null);
    const timer = setTimeout(() => finish(null), timeoutMs);
    ready.on("data", onData);
    ready.once("end", onEnd);
    void child.exited.then(() => finish(null));
  });
}

/** 가상 디스플레이를 띄우고 자식과 DISPLAY 값을 돌려준다. 준비되지 않으면 DISPLAY 값이 null 이다. */
export async function startDisplay(): Promise<{ child: Child; display: string | null }> {
  const process = spawn("Xvfb", xvfbCommand(3).slice(1), { stdio: ["ignore", "ignore", "ignore", "pipe"] });
  const child = wrapChild(process);
  const ready = process.stdio[3] as Readable;
  try {
    return { child, display: await waitDisplay(ready, child, DISPLAY_TIMEOUT_MS) };
  } finally {
    ready.destroy();
  }
}

/** Chromium 실행 인자. headless 와 User-Agent 덮어쓰기 없이 실제 창으로 띄워 식별을 사실대로 둔다. */
export function chromiumCommand(profile: string, port: number): string[] {
  return [
    "chromium", "--no-sandbox", `--user-data-dir=${profile}`,
    "--window-position=0,0", `--window-size=${WINDOW_SIZE}`,
    // 그래픽 장치가 없는 가상 디스플레이에서는 WebGL 이 꺼진다. WebGL 만 headless 때처럼 SwiftShader 로 그린다.
    // --use-angle=swiftshader 는 화면 합성까지 SwiftShader 로 돌려 같은 페이지에서 CPU 를 약 5배 썼다(2026-12-07 측정)
    "--enable-unsafe-swiftshader",
    `--renderer-process-limit=${RENDERER_PROCESS_LIMIT}`,
    "--remote-debugging-address=127.0.0.1", `--remote-debugging-port=${port + 1}`,
    "--no-first-run", "--no-default-browser-check", "--disable-background-networking",
    "--disable-sync", "--disable-component-update", "--password-store=basic",
    "about:blank",
  ];
}

/** promise 가 ms 안에 끝나면 true 다. 기다린 타이머는 지워 프로세스가 끝나는 것을 막지 않는다. */
async function settlesWithin(promise: Promise<unknown>, ms: number): Promise<boolean> {
  let timer: NodeJS.Timeout | undefined;
  const timeout = new Promise<false>(resolve => {
    timer = setTimeout(() => resolve(false), ms);
  });
  try {
    return await Promise.race([promise.then(() => true), timeout]);
  } finally {
    clearTimeout(timer);
  }
}

/** Chromium 을 먼저 끄고 기다린 뒤 나머지를 끈다. 끝나지 않으면 강제로 끝낸다. */
export async function stopChildren(named: NamedChild[], stopMs = CHROMIUM_STOP_MS): Promise<void> {
  const order = [...named.filter(([name]) => name === "chromium"), ...named.filter(([name]) => name !== "chromium")];
  for (const [, child] of order) {
    if (child.exitCode !== null) continue;
    child.terminate();
    if (!(await settlesWithin(child.exited, stopMs))) {
      child.kill();
      await child.exited;
    }
  }
}

/** main 이 바깥 세계와 닿는 곳이다. 테스트가 대역으로 바꾼다. */
export interface EntrypointHost {
  env: NodeJS.ProcessEnv;
  startDisplay(): Promise<{ child: Child; display: string | null }>;
  spawn(command: string[], options: { env?: NodeJS.ProcessEnv; stdio: StdioOptions }): Child;
  holdProfile(profile: string): number | null;
  onStopSignal(handler: () => void): void;
}

export const nodeHost: EntrypointHost = {
  env: process.env,
  startDisplay,
  holdProfile,
  spawn: (command, options) => wrapChild(spawn(command[0], command.slice(1), options)),
  onStopSignal: handler => {
    process.on("SIGTERM", handler);
    process.on("SIGINT", handler);
  },
};

function requiredEnv(env: NodeJS.ProcessEnv, name: string): string {
  const value = env[name];
  if (value === undefined) throw new Error(`환경 변수 ${name} 이 없다`);
  return value;
}

export async function main(host: EntrypointHost = nodeHost): Promise<number> {
  process.umask(0o077);
  // 프로필 경로는 우리 환경 값이라 이미지가 빌드 인자로 받아 넘긴다
  const profile = requiredEnv(host.env, "BROWSER_PROFILE_DIR");
  if (host.holdProfile(profile) === null) {
    console.error("browser profile is used by another container");
    return PROFILE_BUSY;
  }
  clearSingletons(profile);
  // 옮기기 전 Python 의 int() 처럼 빈 값과 숫자가 아닌 값은 거절한다. Number("") 는 0 이라 따로 본다
  const portText = requiredEnv(host.env, "BROWSER_CDP_PORT").trim();
  if (!/^\d+$/.test(portText)) throw new Error("BROWSER_CDP_PORT 가 정수가 아니다");
  const port = Number(portText);
  const named: NamedChild[] = [];
  let stopping = false;
  let stopRequested = () => {};
  const stopSignal = new Promise<void>(resolve => {
    stopRequested = resolve;
  });
  host.onStopSignal(() => {
    stopping = true;
    stopRequested();
  });
  try {
    const { child: displayChild, display } = await host.startDisplay();
    named.push(["xvfb", displayChild]);
    if (display === null) {
      console.error("virtual display did not start");
      return DISPLAY_FAILED;
    }
    // 가상 디스플레이를 기다리는 동안 끄라는 신호가 왔으면 Chromium 을 띄우지 않는다
    if (stopping) return 0;
    named.push(["chromium", host.spawn(chromiumCommand(profile, port), {
      env: { ...host.env, DISPLAY: display }, stdio: ["ignore", "ignore", "ignore"],
    })]);
    // 중계의 오류 출력은 그대로 컨테이너 로그로 둔다. 연결을 닫은 까닭의 종류만 적고 내용은 적지 않는다
    named.push(["cdp-relay", host.spawn([
      process.execPath, ...NODE_FLAGS, RELAY_SCRIPT, "--port", String(port),
      "--allow", requiredEnv(host.env, "BROWSER_BACKEND_ADDRESS"),
    ], { stdio: ["ignore", "ignore", "inherit"] })]);
    await Promise.race([stopSignal, ...named.map(([, child]) => child.exited)]);
    if (stopping) return 0;
    // 끝난 자식의 이름과 종료 코드만 남긴다. Chrome 출력은 남기지 않는다
    for (const [name, child] of named) {
      if (child.exitCode !== null) console.error(`browser child exited: ${name} code=${child.exitCode}`);
    }
    return named.map(([, child]) => child.exitCode).find(code => code !== null && code !== 0) ?? 0;
  } finally {
    await stopChildren(named);
  }
}

if (import.meta.main) {
  // 옮기기 전 Python 스크립트와 같게, 신호로 끝난 자식의 음수 코드는 하위 8비트로 내보낸다(-9 는 247)
  process.exitCode = (await main()) & 0xff;
}
