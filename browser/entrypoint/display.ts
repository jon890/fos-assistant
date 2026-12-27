// Chromium 을 headless 없이 띄울 가상 디스플레이(Xvfb)를 맡는다.

import { spawn } from "node:child_process";
import type { Readable } from "node:stream";
import { type Child, wrapChild } from "./child.ts";
import { SCREEN_HEIGHT, SCREEN_WIDTH } from "./constants.ts";

const DISPLAY_TIMEOUT_MS = 10_000;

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
