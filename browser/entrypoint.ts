// 가상 디스플레이에 Chromium 을 headless 없이 띄우고 브라우저 서비스를 띄운다.
//
// 가상 디스플레이나 Chromium 이 끝나면 모두 멈춘다.
// 브라우저 서비스는 이 규칙에서 빼고 따로 다시 띄운다. 10분 안에 3번 죽으면 SERVICE_FAILED 로 끝난다.
// 서비스의 열쇠 파일은 Chromium 을 띄우기 전에 읽고 지운다. 결정과 근거는 docs/features/browser/browser-service/design.md 가 갖는다.
// headless 로 되돌리는 설정은 두지 않는다(ADR-20261207 / browser-image-headful).
// 이미지의 node 가 타입 제거로 바로 실행한다. 그래서 enum 처럼 타입 제거로 지울 수 없는 문법을 쓰지 않는다.

import {
  spawn,
  spawnSync,
  type ChildProcess,
  type StdioOptions,
} from "node:child_process";
import {
  closeSync,
  constants,
  fstatSync,
  lstatSync,
  openSync,
  readFileSync,
  readSync,
  renameSync,
  rmSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { constants as osConstants } from "node:os";
import { join } from "node:path";
import type { Readable } from "node:stream";
import { Dialogs } from "./service/act/dialogs.ts";
import { PRINT_FLAG, prepareFiles } from "./service/act/files.ts";

// Chrome은 정상 종료에서도 이 잠금을 남긴다. 잠금에는 앞 컨테이너의 호스트 이름이 적혀 있어,
// 지우지 않으면 다음 컨테이너의 Chrome이 다른 컴퓨터가 쓰는 프로필로 보고 종료 코드 21로 끝난다.
export const SINGLETONS = [
  "SingletonLock",
  "SingletonSocket",
  "SingletonCookie",
];
// 프로필을 쓰는 컨테이너가 쥐는 파일 잠금이다. bind mount는 호스트의 같은 파일이라 컨테이너 사이에서도 걸리고,
// 프로세스가 SIGKILL로 끝나도 커널이 풀어 준다.
export const PROFILE_LOCK = ".container-lock";
// 다른 컨테이너가 이 프로필을 쓰고 있어 시작하지 않았다.
export const PROFILE_BUSY = 75;
// 가상 디스플레이가 정한 시간 안에 준비되지 않았다.
export const DISPLAY_FAILED = 70;
// 브라우저 서비스가 10분 안에 3번 죽어 다시 띄우기를 멈췄다. Control Plane 이 이 종료 코드를 보고 줄을 FAILED 로 둔다.
export const SERVICE_FAILED = 76;
// Chromium 은 떴는데 CDP 포트를 열지 못했다. Control Plane 은 켜는 중에 끝난 컨테이너를 지우고, 다음에 쓸 때 새로 만든다.
export const CDP_FAILED = 77;
// Chromium 이 CDP 포트를 열기를 기다리는 시간과 다시 볼 때까지의 시간이다. Control Plane 이 켜기를 기다리는 시간(start-timeout)보다 짧다.
export const CDP_TIMEOUT_MS = 20_000;
export const CDP_POLL_MS = 250;
// 화면과 창의 크기다. 크기를 정하지 않으면 새 탭이 좁은(모바일) 배치로 열려 구매 단추 같은 요소를 찾지 못했다.
export const SCREEN_WIDTH = 1920;
export const SCREEN_HEIGHT = 1080;
export const WINDOW_SIZE = `${SCREEN_WIDTH},${SCREEN_HEIGHT}`;
const DISPLAY_TIMEOUT_MS = 10_000;
// 끌 때 Chromium 이 프로필을 정상 종료로 남길 시간이다. 그 뒤에 가상 디스플레이를 끈다.
// 가상 디스플레이를 먼저 끄면 Chromium 이 X 연결을 잃고 비정상 종료해 「이전 세션 이어서 열기」 가 흔들린다.
export const CHROMIUM_STOP_MS = 8_000;
// Chromium 이 닫기 요청(CDP Browser.close)에 답하기를 기다리는 시간이다. 답이 없으면 SIGTERM 을 보낸다.
// SIGTERM 은 저장하지 않은 쿠키를 버리므로, 컴퓨터가 바빠 늦는 답을 끊지 않게 넉넉히 둔다. 남은 3초는 SIGTERM 으로 끝날 시간이다.
export const CHROMIUM_CLOSE_MS = 5_000;
// 렌더러 프로세스 수의 상한이다. 운영 컨테이너는 프로세스(스레드 포함) 수 한도 512 를 받는다(값은 운영 저장소가 갖는다).
// 2026-12-08 운영에서 한도에 닿았을 때 렌더러 20개가 스레드 407개(하나에 약 20개)를 썼고, 렌더러 밖 Chromium 프로세스가 약 100개를 썼다.
// 그 100개와 시작 스크립트, Xvfb 를 빼면 렌더러에 남는 자리는 약 17개다(시작 스크립트는 node 하나에 스레드 4개로 고정이다).
// 브라우저 서비스도 node 하나이고 같은 인자와 libuv 스레드 하나로 스레드 4개를 쓴다(2026-12-09 이미지 검사에서 측정). 남는 자리가 한 개 줄 뿐이라 상한은 그대로 둔다.
// 무거운 페이지에서 렌더러 하나의 스레드가 두 배로 느는 것을 감안해 그 절반인 8 로 둔다.
// 이 값은 느슨한 상한이다. 넘으면 Chromium 이 같은 사이트의 탭끼리만 렌더러를 함께 쓰고, 사이트 격리 때문에 서로 다른 사이트의 탭은
// 여전히 렌더러를 따로 띄운다. 그래서 다른 사이트 탭이 많으면 8개를 넘을 수 있고, 켤 때 복원된 탭을 닫는 정리와 되살리기 상한이 함께 막는다.
export const RENDERER_PROCESS_LIMIT = 8;
// 브라우저 서비스의 이미지 안 경로다. Dockerfile 이 service/ 폴더를 이 자리에 둔다.
const SERVICE_SCRIPT = "/usr/local/lib/browser-service/server/server.ts";
// Control Plane 이 켜기 전에 프로필 폴더에 쓰는 열쇠 파일의 자리다.
export const SERVICE_DIR = ".fos-service";
export const SERVICE_KEY_FILE = "key";
// 열쇠 파일의 크기 상한이다. 열쇠는 32바이트의 base64 한 줄이라 이보다 훨씬 작다.
const SERVICE_KEY_LIMIT = 1024;
// 서비스가 끝나면 다시 띄우기 전에 기다리는 시간이다. 10분 안에 죽은 수가 하나면 첫 값, 둘이면 둘째 값이다.
// 셋이면 다시 띄우지 않고 SERVICE_FAILED 로 끝난다.
export const SERVICE_RESTART_DELAYS_MS = [500, 1_000];
// 살아 있음 확인의 간격, 기다리는 시간, 강제로 끝내기까지 연달아 답이 없는 횟수다.
export const SERVICE_HEALTH_INTERVAL_MS = 2_000;
export const SERVICE_HEALTH_TIMEOUT_MS = 2_000;
export const SERVICE_HEALTH_MISSES = 3;
// 이 시간 안에 이만큼 죽으면 다시 띄우기를 멈춘다. 답이 없어 강제로 끝낸 것도 센다.
export const SERVICE_DEATH_WINDOW_MS = 10 * 60 * 1000;
export const SERVICE_DEATH_LIMIT = 3;
// 서비스의 힙 상한(MB)이다. 새는 메모리가 컨테이너 한도를 채워 렌더러를 죽이기 전에 서비스가 먼저 끝나 다시 뜨게 한다.
// 2026-12-22 에 치우지 않은 쓰레기까지 든 최대 사용 힙(49.6MiB)의 두 배를 16MiB 단위로 올려 정했다. GC 뒤에 남는 힙은 최대 약 35MiB 다(2026-12-24).
// 이미지 검사가 GC 뒤에 남은 최대 힙의 두 배가 이 상한 안인지 매번 확인한다.
export const SERVICE_HEAP_MB = 112;
// node 가 켤 때 만드는 V8 작업 스레드를 하나로 줄인다. 기본값이면 node 하나가 스레드 7개, 이 값이면 4개다(2026-12-08 이미지에서 측정).
// 스레드도 컨테이너의 프로세스 수 한도를 쓴다. Dockerfile 의 ENTRYPOINT 와 HEALTHCHECK 도 같은 값을 준다.
export const NODE_FLAGS = ["--v8-pool-size=1"];
// Node 에는 flock 이 없다. 이 프로세스가 연 잠금 파일의 fd 를 자식 perl 의 fd 3 으로 넘겨 flock(2) 을 걸게 한다.
// flock 잠금은 열린 파일 설명에 붙으므로 perl 이 끝나도 이 프로세스가 fd 를 연 동안 남고, 이 프로세스가 SIGKILL 로 끝나도 커널이 푼다.
// perl 은 Debian 의 필수 패키지(perl-base)라 기반 이미지에 늘 있고, 개발 맥에도 있어 테스트가 같은 길을 탄다.
const LOCK_HELPER = [
  "perl",
  "-MFcntl=:flock",
  "-e",
  "open(my $f, '+<&=', 3) or exit 71; flock($f, LOCK_EX | LOCK_NB) or exit 75; exit 0",
];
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
  const exited = new Promise<number>((resolve) => {
    const finish = (value: number) => {
      if (code !== null) return;
      code = value;
      resolve(value);
    };
    process.once("exit", (exitCode, signal) =>
      finish(exitCode ?? -(signal ? osConstants.signals[signal] : 1)),
    );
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
  const fd = openSync(
    join(profile, PROFILE_LOCK),
    constants.O_RDWR | constants.O_CREAT | constants.O_NOFOLLOW,
    0o600,
  );
  const result = spawnSync(LOCK_HELPER[0], LOCK_HELPER.slice(1), {
    stdio: ["ignore", "ignore", "inherit", fd],
  });
  if (result.status === 0) return fd;
  closeSync(fd);
  if (result.status === LOCK_BUSY_STATUS) return null;
  throw new Error(
    `profile lock helper failed: status=${result.status} ${result.error?.message ?? ""}`.trim(),
  );
}

/** Chromium 이 처음 프로필을 만들 때 적는 언어 목록이다. 사람이 고른 적 없는 목록이다. */
const CHROMIUM_DEFAULT_LANGUAGES = "en-US,en";
const PREVIOUS_KOREAN_LANGUAGES = "ko-KR,ko";
export const KOREAN_LANGUAGES = "ko-KR,ko,en-US,en";

/**
 * 프로필 잠금을 쥔 뒤, Chromium 을 띄우기 전에 부른다. 이미 만들어진 프로필은 `--accept-lang` 대신 저장된 언어 목록을 쓰므로, 그 목록이 Chromium
 * 기본값이나 이전 이미지의 기본 목록이면 한국어 뒤에 영어를 둔다. 사람이 고른 목록, 링크, 읽지 못하는 파일은 건드리지 않는다.
 */
export function preferKorean(profile: string): void {
  const file = join(profile, "Default", "Preferences");
  try {
    if (!lstatSync(file).isFile()) return;
    const prefs = JSON.parse(readFileSync(file, "utf-8")) as {
      intl?: Record<string, unknown>;
    };
    if (typeof prefs !== "object" || prefs === null) return;
    // 버전에 따라 요청 머리의 언어를 selected_languages 나 accept_languages 에서 읽어 둘 다 맞춘다
    const keys = ["selected_languages", "accept_languages"] as const;
    const imageDefaults = [
      undefined,
      CHROMIUM_DEFAULT_LANGUAGES,
      PREVIOUS_KOREAN_LANGUAGES,
      KOREAN_LANGUAGES,
    ];
    if (
      keys.every((key) => prefs.intl?.[key] === KOREAN_LANGUAGES) ||
      keys.some((key) => !imageDefaults.includes(prefs.intl?.[key] as string))
    )
      return;
    prefs.intl = {
      ...prefs.intl,
      selected_languages: KOREAN_LANGUAGES,
      accept_languages: KOREAN_LANGUAGES,
    };
    writeFileSync(`${file}.fos-tmp`, JSON.stringify(prefs), { flag: "w" });
    renameSync(`${file}.fos-tmp`, file);
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code === "ENOENT") return;
    console.error(
      `language preference skipped: ${code ?? (error as Error).name}`,
    );
  }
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
      console.error(
        `singleton cleanup failed: ${name} ${code ?? (error as Error).name}`,
      );
    }
  }
}

/**
 * 프로필 잠금을 쥔 뒤, Chromium 을 띄우기 전에 부른다. 열쇠 파일을 링크를 따라가지 않고 읽어 지우고 그 글을 돌려준다.
 * 파일이 없거나, .fos-service 가 링크이거나, 일반 파일이 아니면 null 이다. 모양은 서비스가 확인한다.
 * 열쇠 글은 로그에 남기지 않는다.
 */
export function readServiceKey(profile: string): string | null {
  const directory = join(profile, SERVICE_DIR);
  try {
    if (!lstatSync(directory).isDirectory()) {
      console.error("browser service key skipped kind=not_directory");
      return null;
    }
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return null;
    console.error(
      `browser service key skipped kind=${(error as NodeJS.ErrnoException).code ?? (error as Error).name}`,
    );
    return null;
  }
  const file = join(directory, SERVICE_KEY_FILE);
  let text: string | null = null;
  try {
    const fd = openSync(
      file,
      constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK,
    );
    try {
      const stat = fstatSync(fd);
      if (stat.isFile() && stat.size <= SERVICE_KEY_LIMIT) {
        const buffer = Buffer.alloc(SERVICE_KEY_LIMIT);
        const length = readSync(fd, buffer, 0, SERVICE_KEY_LIMIT, 0);
        text = buffer.subarray(0, length).toString("latin1");
      } else {
        console.error("browser service key skipped kind=not_file");
      }
    } finally {
      closeSync(fd);
    }
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code === "ENOENT") return null;
    console.error(
      `browser service key read failed kind=${code ?? (error as Error).name}`,
    );
  }
  // 읽었든 못 읽었든 지운다. 링크이면 링크만 지운다
  try {
    unlinkSync(file);
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code !== "ENOENT")
      console.error(
        `browser service key cleanup failed kind=${code ?? (error as Error).name}`,
      );
  }
  return text;
}

/** 앞 이미지의 서비스가 프로필에 쌓은 동작 기록 폴더를 지운다. 지금 서비스는 파일에 남기지 않는다. .fos-service 가 링크이면 건드리지 않고, 기록 폴더가 링크이면 링크만 지운다. */
export function removeOldLogs(profile: string): void {
  const directory = join(profile, SERVICE_DIR);
  try {
    if (!lstatSync(directory).isDirectory()) return;
    rmSync(join(directory, "log"), { recursive: true, force: true });
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return;
    console.error(
      `old browser service log cleanup failed kind=${(error as NodeJS.ErrnoException).code ?? (error as Error).name}`,
    );
  }
}

/** 가상 디스플레이 명령. 번호는 Xvfb 가 빈 것을 골라 준비가 끝나면 readyFd 에 적는다. TCP 로는 받지 않는다. */
export function xvfbCommand(readyFd: number): string[] {
  return [
    "Xvfb",
    "-displayfd",
    String(readyFd),
    "-screen",
    "0",
    `${SCREEN_WIDTH}x${SCREEN_HEIGHT}x24`,
    "-nolisten",
    "tcp",
  ];
}

/** Xvfb 가 적은 디스플레이 번호를 읽어 `:<번호>` 로 돌려준다. 그 전에 끝나거나 시간이 지나면 null 이다. */
export function waitDisplay(
  ready: Readable,
  child: Child,
  timeoutMs: number,
): Promise<string | null> {
  return new Promise((resolve) => {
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
export async function startDisplay(): Promise<{
  child: Child;
  display: string | null;
}> {
  const process = spawn("Xvfb", xvfbCommand(3).slice(1), {
    stdio: ["ignore", "ignore", "ignore", "pipe"],
  });
  const child = wrapChild(process);
  const ready = process.stdio[3] as Readable;
  try {
    return {
      child,
      display: await waitDisplay(ready, child, DISPLAY_TIMEOUT_MS),
    };
  } finally {
    ready.destroy();
  }
}

/** Chromium 실행 인자. headless 와 User-Agent 덮어쓰기 없이 실제 창으로 띄워 식별을 사실대로 둔다. */
export function chromiumCommand(profile: string, port: number): string[] {
  return [
    "chromium",
    "--no-sandbox",
    `--user-data-dir=${profile}`,
    "--window-position=0,0",
    `--window-size=${WINDOW_SIZE}`,
    // 그래픽 장치가 없는 가상 디스플레이에서는 WebGL 이 꺼진다. WebGL 만 headless 때처럼 SwiftShader 로 그린다.
    // --use-angle=swiftshader 는 화면 합성까지 SwiftShader 로 돌려 같은 페이지에서 CPU 를 약 5배 썼다(2026-12-07 측정)
    "--enable-unsafe-swiftshader",
    `--renderer-process-limit=${RENDERER_PROCESS_LIMIT}`,
    "--remote-debugging-address=127.0.0.1",
    `--remote-debugging-port=${port + 1}`,
    "--no-first-run",
    "--no-default-browser-check",
    "--disable-background-networking",
    "--disable-sync",
    "--disable-component-update",
    "--password-store=basic",
    // 가족이 쓰는 브라우저라 사이트가 한국어 화면과 보안문자 물음을 보이게 한다. 이미지의 기본 언어(영어)면 네이버가 영어 물음을 냈다(2026-12-15 로컬 실측)
    "--lang=ko-KR",
    `--accept-lang=${KOREAN_LANGUAGES}`,
    PRINT_FLAG,
    "about:blank",
  ];
}

/**
 * 그 포트에서 연결을 받는 프로세스가 있는가. 접속해서 확인하지 않고 커널의 소켓 목록(`/proc/net/tcp`)을 본다.
 * 닫힌 포트에 되풀이해 접속하면 커널이 그 포트를 접속의 출발 포트로 줄 수 있고, 그러면 접속이 자기 자신에게 붙어 Chromium 이 포트를 열지 못한다.
 * 목록을 읽지 못하면 살아 있는 브라우저를 끄지 않으려고 true 로 본다.
 */
export function listening(port: number): boolean {
  let table: string;
  try {
    table = readFileSync("/proc/net/tcp", "utf8");
  } catch {
    return true;
  }
  const suffix = ":" + port.toString(16).toUpperCase().padStart(4, "0");
  return table.split("\n").some((line) => {
    const [, local, , state] = line.trim().split(/\s+/);
    // 0A 는 LISTEN 이다
    return state === "0A" && local.endsWith(suffix);
  });
}

/** Chromium 이 정한 시간 안에 CDP 포트를 열지 못하면 끝난다. 열었거나 끄는 중이면 끝나지 않는다. */
async function cdpMissing(
  host: EntrypointHost,
  cdpPort: number,
  ended: () => boolean,
): Promise<void> {
  const until = host.now() + CDP_TIMEOUT_MS;
  while (!ended() && !host.listening(cdpPort)) {
    if (host.now() >= until) return;
    await host.sleep(CDP_POLL_MS);
  }
  await new Promise(() => {});
}

/** promise 가 ms 안에 끝나면 true 다. 기다린 타이머는 지워 프로세스가 끝나는 것을 막지 않는다. */
async function settlesWithin(
  promise: Promise<unknown>,
  ms: number,
): Promise<boolean> {
  let timer: NodeJS.Timeout | undefined;
  const timeout = new Promise<false>((resolve) => {
    timer = setTimeout(() => resolve(false), ms);
  });
  try {
    return await Promise.race([promise.then(() => true), timeout]);
  } finally {
    clearTimeout(timer);
  }
}

/** 브라우저 서비스의 실행 명령이다. 열쇠는 인자와 환경 변수에 넣지 않고 fd 3 의 파이프로 넘긴다. */
export function serviceCommand(port: number, allowed: string): string[] {
  return [
    process.execPath,
    ...NODE_FLAGS,
    `--max-old-space-size=${SERVICE_HEAP_MB}`,
    SERVICE_SCRIPT,
    "--port",
    String(port + 2),
    "--cdp-port",
    String(port + 1),
    "--allow",
    allowed,
  ];
}

/** 서비스의 환경 변수다. 파일 작업에 쓰는 libuv 스레드를 하나로 줄인다. */
export function serviceEnv(env: NodeJS.ProcessEnv): NodeJS.ProcessEnv {
  return { ...env, UV_THREADPOOL_SIZE: "1" };
}

/** 브라우저 서비스를 띄우고, 끝나거나 답하지 않으면 다시 띄운다. 거듭 죽으면 failed 가 끝난다. */
export class ServiceSupervisor {
  private readonly dialogs?: Dialogs;
  private readonly host: EntrypointHost;
  private readonly command: string[];
  private readonly key: string | null;
  private readonly port: number;
  private child: Child | null = null;
  private stopped = false;
  private deaths: number[] = [];
  /** 10분 안에 3번 죽어 다시 띄우기를 멈추면 끝난다. 끄면 끝나지 않는다. */
  readonly failed: Promise<void>;

  constructor(
    host: EntrypointHost,
    command: string[],
    key: string | null,
    servicePort: number,
  ) {
    this.host = host;
    this.command = command;
    this.key = key;
    this.port = servicePort;
    this.dialogs = host.startDialogs?.(key, servicePort - 1);
    this.failed = this.loop();
  }

  private async loop(): Promise<void> {
    for (let restarted = false; !this.stopped; restarted = true) {
      const child = this.host.spawnService(
        // 다시 뜬 서비스는 앞 서비스가 받은 값을 모른다(service/page/typed-codes.ts)
        restarted ? [...this.command, "--restarted"] : this.command,
        { env: serviceEnv(this.host.env), dialogs: this.dialogs },
        this.key,
      );
      this.child = child;
      void this.watch(child);
      const code = await child.exited;
      if (this.stopped) break;
      console.error(`browser child exited: browser-service code=${code}`);
      const now = this.host.now();
      this.deaths = [...this.deaths, now].filter(
        (at) => now - at < SERVICE_DEATH_WINDOW_MS,
      );
      if (this.deaths.length >= SERVICE_DEATH_LIMIT) {
        console.error(
          `browser service failed repeatedly count=${this.deaths.length}`,
        );
        return;
      }
      await this.host.sleep(
        SERVICE_RESTART_DELAYS_MS[
          Math.min(this.deaths.length, SERVICE_RESTART_DELAYS_MS.length) - 1
        ],
      );
    }
    // 끈 경우에는 끝나지 않는다
    await new Promise(() => {});
  }

  /** 살아 있음 확인이 연달아 답하지 않으면 강제로 끝낸다. 그 종료도 죽은 것으로 센다. */
  private async watch(child: Child): Promise<void> {
    let misses = 0;
    while (!this.stopped && child.exitCode === null) {
      await this.host.sleep(SERVICE_HEALTH_INTERVAL_MS);
      if (this.stopped || child.exitCode !== null) return;
      misses = (await this.host.serviceHealthy(
        this.port,
        SERVICE_HEALTH_TIMEOUT_MS,
      ))
        ? 0
        : misses + 1;
      if (
        misses >= SERVICE_HEALTH_MISSES &&
        child.exitCode === null &&
        !this.stopped
      ) {
        console.error(`browser service unresponsive misses=${misses}`);
        child.kill();
        return;
      }
    }
  }

  /** 다시 띄우기를 멈추고 지금 서비스를 끈다. */
  async stop(): Promise<void> {
    this.dialogs?.close();
    this.stopped = true;
    if (this.child !== null)
      await stopChildren([["browser-service", this.child]]);
  }
}

/**
 * CDP 로 Chromium 에게 스스로 닫으라고 요청한다. 요청을 받았다고 답하면 true 다.
 * SIGTERM 으로 끄면 Chromium 이 종료 코드 0 으로 끝나도 아직 저장하지 않은 쿠키(약 30초마다 저장한다)를 버린다(2026-12-25 이미지에서 측정).
 */
export async function closeChromium(
  cdpPort: number,
  timeoutMs = CHROMIUM_CLOSE_MS,
): Promise<boolean> {
  const signal = AbortSignal.timeout(timeoutMs);
  let socket: WebSocket | undefined;
  try {
    const response = await fetch(`http://127.0.0.1:${cdpPort}/json/version`, {
      signal,
    });
    const { webSocketDebuggerUrl } = (await response.json()) as {
      webSocketDebuggerUrl: string;
    };
    const opened = new WebSocket(webSocketDebuggerUrl);
    socket = opened;
    return await new Promise<boolean>((resolve) => {
      signal.addEventListener("abort", () => resolve(false));
      opened.onopen = () =>
        opened.send(JSON.stringify({ id: 1, method: "Browser.close" }));
      opened.onmessage = ({ data }) => {
        const answer = JSON.parse(String(data)) as {
          id?: number;
          error?: unknown;
        };
        if (answer.id === 1) resolve(answer.error === undefined);
      };
      opened.onerror = () => resolve(false);
      opened.onclose = () => resolve(false);
    });
  } catch {
    return false;
  } finally {
    socket?.close();
  }
}

/** Chromium 에게 닫으라고 요청하고 프로필을 저장하고 끝나기를 기다린다. 답이 없으면 SIGTERM, 모두 합쳐 stopMs 가 지나면 SIGKILL 로 끝낸다. */
export async function stopChromium(
  child: Child,
  close: () => Promise<boolean>,
  stopMs = CHROMIUM_STOP_MS,
): Promise<void> {
  if (child.exitCode !== null) return;
  const requested = close().then((accepted) => {
    if (!accepted && child.exitCode === null) {
      console.error("browser close request was not answered");
      child.terminate();
    }
  });
  if (!(await settlesWithin(child.exited, stopMs))) {
    child.kill();
    await child.exited;
  }
  await requested;
}

/** 자식을 준 순서대로 끈다. 끝나지 않으면 강제로 끝낸다. Chromium 은 stopChromium 이 먼저 끈다. */
export async function stopChildren(
  named: NamedChild[],
  stopMs = CHROMIUM_STOP_MS,
): Promise<void> {
  for (const [, child] of named) {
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
  startDialogs?(key: string | null, port: number): Dialogs | undefined;
  startDisplay(): Promise<{ child: Child; display: string | null }>;
  spawn(
    command: string[],
    options: { env?: NodeJS.ProcessEnv; stdio: StdioOptions },
  ): Child;
  /** 서비스를 띄우고 열쇠 글을 fd 3 의 파이프로 넘긴 뒤 닫는다. 열쇠가 없으면 바로 닫는다. */
  spawnService(
    command: string[],
    options: { env: NodeJS.ProcessEnv; dialogs?: Dialogs },
    key: string | null,
  ): Child;
  /** Chromium 에게 닫으라고 요청한다. 요청을 받았다고 답하면 true 다. */
  closeChromium(cdpPort: number): Promise<boolean>;
  /** 그 포트에서 연결을 받는 프로세스가 있으면 true 다. */
  listening(port: number): boolean;
  /** loopback 의 살아 있음 확인이 시간 안에 답하면 true 다. */
  serviceHealthy(port: number, timeoutMs: number): Promise<boolean>;
  now(): number;
  sleep(ms: number): Promise<void>;
  holdProfile(profile: string): number | null;
  onStopSignal(handler: () => void): void;
}

export const nodeHost: EntrypointHost = {
  env: process.env,
  startDialogs: Dialogs.start,
  startDisplay,
  holdProfile,
  closeChromium,
  listening,
  spawn: (command, options) =>
    wrapChild(spawn(command[0], command.slice(1), options)),
  spawnService: (command, options, key) => {
    // 서비스의 오류 출력은 컨테이너 로그로 둔다. 거절과 실패의 종류만 적고 내용은 적지 않는다
    const service = spawn(command[0], command.slice(1), {
      env: options.env,
      stdio: [
        "ignore",
        "ignore",
        "inherit",
        "pipe",
        options.dialogs ? "ipc" : "ignore",
      ],
    });
    options.dialogs?.bind(service);
    const pipe = service.stdio[3] as NodeJS.WritableStream & {
      on(event: "error", listener: () => void): void;
    };
    // 서비스가 먼저 끝나 파이프가 닫혀도 시작 스크립트는 멈추지 않는다
    pipe.on("error", () => {});
    pipe.end(key ?? "");
    return wrapChild(service);
  },
  serviceHealthy: async (port, timeoutMs) => {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/health`, {
        signal: AbortSignal.timeout(timeoutMs),
      });
      await response.arrayBuffer();
      return response.ok;
    } catch {
      return false;
    }
  },
  now: () => Date.now(),
  sleep: (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
  onStopSignal: (handler) => {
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
  // 새 프로필에도 설정 파일을 만들므로, 언어를 정하는 preferKorean 보다 먼저 부른다
  prepareFiles(profile);
  preferKorean(profile);
  // 열쇠 파일은 Chromium 이 뜨기 전에 지운다. 그 뒤 열쇠는 이 프로세스와 서비스의 메모리에만 있다
  const serviceKey = readServiceKey(profile);
  removeOldLogs(profile);
  // 옮기기 전 Python 의 int() 처럼 빈 값과 숫자가 아닌 값은 거절한다. Number("") 는 0 이라 따로 본다
  const portText = requiredEnv(host.env, "BROWSER_CDP_PORT").trim();
  if (!/^\d+$/.test(portText))
    throw new Error("BROWSER_CDP_PORT 가 정수가 아니다");
  const port = Number(portText);
  const named: NamedChild[] = [];
  let chromium: Child | null = null;
  let supervisor: ServiceSupervisor | null = null;
  let stopping = false;
  let ended = false;
  let stopRequested = () => {};
  const stopSignal = new Promise<void>((resolve) => {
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
    chromium = host.spawn(chromiumCommand(profile, port), {
      env: { ...host.env, DISPLAY: display },
      stdio: ["ignore", "ignore", "ignore"],
    });
    named.push(["chromium", chromium]);
    const backend = requiredEnv(host.env, "BROWSER_BACKEND_ADDRESS");
    supervisor = new ServiceSupervisor(
      host,
      serviceCommand(port, backend),
      serviceKey,
      port + 2,
    );
    let serviceFailed = false;
    let cdpFailed = false;
    await Promise.race([
      stopSignal,
      ...named.map(([, child]) => child.exited),
      supervisor.failed.then(() => {
        serviceFailed = true;
      }),
      // Chromium 은 CDP 포트를 열지 못해도 끝나지 않고 다시 열어 보지도 않는다
      cdpMissing(host, port + 1, () => ended).then(() => {
        cdpFailed = true;
      }),
    ]);
    if (stopping) return 0;
    if (serviceFailed) return SERVICE_FAILED;
    if (cdpFailed) {
      console.error("browser cdp port did not open");
      return CDP_FAILED;
    }
    // 끝난 자식의 이름과 종료 코드만 남긴다. Chrome 출력은 남기지 않는다
    for (const [name, child] of named) {
      if (child.exitCode !== null)
        console.error(`browser child exited: ${name} code=${child.exitCode}`);
    }
    return (
      named
        .map(([, child]) => child.exitCode)
        .find((code) => code !== null && code !== 0) ?? 0
    );
  } finally {
    ended = true;
    // Chromium 을 먼저 끄고, 서비스, 나머지 순서로 끈다
    if (chromium !== null)
      await stopChromium(chromium, () => host.closeChromium(port + 1));
    await supervisor?.stop();
    await stopChildren(named.filter(([name]) => name !== "chromium"));
  }
}

if (import.meta.main) {
  // 옮기기 전 Python 스크립트와 같게, 신호로 끝난 자식의 음수 코드는 하위 8비트로 내보낸다(-9 는 247)
  process.exitCode = (await main()) & 0xff;
}
