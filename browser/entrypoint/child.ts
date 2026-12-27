// 자식 프로세스를 감싸고 끄는 일을 맡는다.

import type { ChildProcess } from "node:child_process";
import { constants as osConstants } from "node:os";
import { CHROMIUM_STOP_MS } from "./constants.ts";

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

/** promise 가 ms 안에 끝나면 true 다. 기다린 타이머는 지워 프로세스가 끝나는 것을 막지 않는다. */
export async function settlesWithin(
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
