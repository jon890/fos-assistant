// 시작 스크립트의 테스트가 함께 쓰는 자식 프로세스 대역과, 대역으로 main 을 돌리는 도우미다.

import assert from "node:assert/strict";
import type { StdioOptions } from "node:child_process";
import { closeSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { TestContext } from "node:test";
import { main } from "../../entrypoint.ts";
import type { Child } from "../../entrypoint/child.ts";
import type { EntrypointHost } from "../../entrypoint/host.ts";
import { holdProfile } from "../../entrypoint/profile.ts";

export function tempDir(t: TestContext): string {
  const directory = mkdtempSync(join(tmpdir(), "browser-entrypoint-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  return directory;
}

/** console.error 를 잠시 모은다. 테스트 출력에 섞이지 않게 한다. */
export function captureStderr(t: TestContext): string[] {
  const lines: string[] = [];
  t.mock.method(console, "error", (line: string) => lines.push(line));
  return lines;
}

/** 자식 프로세스 대역이다. 끈 순서를 함께 기록한다. */
export class FakeChild implements Child {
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

/** main 을 부르고 테스트 프로세스의 umask 를 되돌린다. 잡은 프로필 잠금 fd 는 테스트가 끝나면 닫는다. */
export async function callMain(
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

/** entrypoint 를 대역 자식들로 실행해 종료 코드, 시작한 명령, 끈 순서를 돌려준다. */
export async function runMain(t: TestContext, options: RunOptions = {}) {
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
        slept += 40_000;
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
      // 250 은 CDP 확인이라 시각을 앞으로 보낸다. 500 과 1_000 은 다시 띄우기, 2_000 은 살아 있음 확인이다.
      // 그 밖은 CDP 확인 간격을 바꾼 경우라 시각이 멈춰 테스트가 끝나지 않는다. 바로 실패시킨다.
      if (ms === 250) slept += ms;
      else if (ms === 500 || ms === 1_000) sleeps.push(ms);
      else if (ms !== 2_000) {
        assert.fail(
          `시작 스크립트가 모르는 간격 ${ms}ms 를 쉬었습니다. CDP 확인 간격이면 시각을 앞으로 보내야 합니다`,
        );
      }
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
