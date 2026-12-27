// 시작 스크립트가 바깥 세계(프로세스, 시계, 포트)와 닿는 곳이다.

import { spawn, type StdioOptions } from "node:child_process";
import { Dialogs } from "../service/act/dialogs.ts";
import { type Child, wrapChild } from "./child.ts";
import { closeChromium, listening } from "./chromium.ts";
import { startDisplay } from "./display.ts";
import { holdProfile } from "./profile.ts";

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
