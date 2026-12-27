// Chromium 의 실행 인자, CDP 포트가 열렸는지 보는 일, 안전하게 끄는 일을 맡는다.

import { readFileSync } from "node:fs";
import { PRINT_FLAG } from "../service/act/files.ts";
import { type Child, settlesWithin } from "./child.ts";
import {
  CHROMIUM_STOP_MS,
  KOREAN_LANGUAGES,
  SCREEN_HEIGHT,
  SCREEN_WIDTH,
} from "./constants.ts";
import type { EntrypointHost } from "./host.ts";

// Chromium 이 CDP 포트를 열기를 기다리는 시간과 다시 볼 때까지의 시간이다. Control Plane 이 켜기를 기다리는 시간(start-timeout)보다 짧다.
const CDP_TIMEOUT_MS = 20_000;
const CDP_POLL_MS = 250;

// Chromium 이 닫기 요청(CDP Browser.close)에 답하기를 기다리는 시간이다. 답이 없으면 SIGTERM 을 보낸다.
// SIGTERM 은 저장하지 않은 쿠키를 버리므로, 컴퓨터가 바빠 늦는 답을 끊지 않게 넉넉히 둔다. 남은 3초는 SIGTERM 으로 끝날 시간이다.
const CHROMIUM_CLOSE_MS = 5_000;

// 렌더러 프로세스 수의 상한이다. 운영 컨테이너는 프로세스(스레드 포함) 수 한도 512 를 받는다(값은 운영 저장소가 갖는다).
// 2026-12-08 운영에서 한도에 닿았을 때 렌더러 20개가 스레드 407개(하나에 약 20개)를 썼고, 렌더러 밖 Chromium 프로세스가 약 100개를 썼다.
// 그 100개와 시작 스크립트, Xvfb 를 빼면 렌더러에 남는 자리는 약 17개다(시작 스크립트는 node 하나에 스레드 4개로 고정이다).
// 브라우저 서비스도 node 하나이고 같은 인자와 libuv 스레드 하나로 스레드 4개를 쓴다(2026-12-09 이미지 검사에서 측정). 남는 자리가 한 개 줄 뿐이라 상한은 그대로 둔다.
// 무거운 페이지에서 렌더러 하나의 스레드가 두 배로 느는 것을 감안해 그 절반인 8 로 둔다.
// 이 값은 느슨한 상한이다. 넘으면 Chromium 이 같은 사이트의 탭끼리만 렌더러를 함께 쓰고, 사이트 격리 때문에 서로 다른 사이트의 탭은
// 여전히 렌더러를 따로 띄운다. 그래서 다른 사이트 탭이 많으면 8개를 넘을 수 있고, 켤 때 복원된 탭을 닫는 정리와 되살리기 상한이 함께 막는다.
const RENDERER_PROCESS_LIMIT = 8;

/** Chromium 실행 인자. headless 와 User-Agent 덮어쓰기 없이 실제 창으로 띄워 식별을 사실대로 둔다. */
export function chromiumCommand(profile: string, port: number): string[] {
  return [
    "chromium",
    "--no-sandbox",
    `--user-data-dir=${profile}`,
    "--window-position=0,0",
    `--window-size=${SCREEN_WIDTH},${SCREEN_HEIGHT}`,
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
export async function cdpMissing(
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
