import { join } from "node:path";
import * as React from "react";
import { loadScreenModule } from "./avatar-sheet.ts";

/**
 * 대화 화면의 hook 을 브라우저 없이 한 번 부른다. 다시 그리지는 않는다. 상태를 바꾸는 함수는 부르는 테스트가 넘긴 대역이 받는다.
 * 화면이 어떻게 그려지는지는 브라우저 테스트가 본다.
 */

type Effect = () => void | (() => void);

/** hook 이 등록한 effect 다. 순서대로 쌓이고, 테스트가 골라 부른다. */
export const effects: Effect[] = [];

const HOOK_REACT = {
  ...React,
  useRef: <T>(value: T) => ({ current: value }),
  useState: <T>(value: T | (() => T)) => [
    typeof value === "function" ? (value as () => T)() : value,
    () => {},
  ],
  useEffect: (effect: Effect) => void effects.push(effect),
  useLayoutEffect: () => {},
};

/** `src/components/chat` 의 파일 하나를 읽는다. `stubs` 는 이름으로 바꿔 넣을 모듈이다. */
export function loadChatHook<T>(
  name: string,
  stubs: Record<string, unknown> = {},
): T {
  return loadScreenModule<T>(
    join(import.meta.dirname, "../../src/components/chat", name),
    { react: HOOK_REACT, ...stubs },
  );
}

/** 이 테스트가 넘기지 않은 것은 아무 일도 하지 않는 함수로 둔다. */
export function withNoops<T extends object>(given: T): T {
  return new Proxy(given, {
    get: (target, key) =>
      key in target ? Reflect.get(target, key) : () => undefined,
  });
}

/** 화면이 부르는 요청을 주소로 받아 답한다. 테스트가 끝나면 원래 `fetch` 로 돌린다. */
export function answerFetch(
  t: { after(fn: () => void): void },
  answer: (path: string, init?: RequestInit) => Promise<Response> | Response,
): string[] {
  const original = globalThis.fetch;
  const asked: string[] = [];
  globalThis.fetch = async (input, init) => {
    const path = String(input);
    asked.push(`${init?.method ?? "GET"} ${path}`);
    return answer(path, init);
  };
  t.after(() => {
    globalThis.fetch = original;
  });
  return asked;
}

/**
 * 화면의 타이머를 기다리지 않고 차례로 돌린다. 건 간격을 모아 돌려준다. 테스트 파일마다 프로세스가 따로라 되돌리지 않는다.
 */
export function skipTimers(): number[] {
  const waits: number[] = [];
  const scope = globalThis as unknown as Record<string, unknown>;
  scope.window = {
    setTimeout: (run: () => void, ms: number) => {
      waits.push(ms);
      return setImmediate(run);
    },
    clearTimeout: (timer: NodeJS.Immediate | undefined) =>
      clearImmediate(timer),
  };
  scope.document = {
    hidden: false,
    addEventListener() {},
    removeEventListener() {},
  };
  return waits;
}

/** 조건이 맞을 때까지 이벤트 루프를 돌린다. 끝내 맞지 않으면 실패한다. */
export async function settleUntil(
  ready: () => boolean,
  message: string,
): Promise<void> {
  for (let turn = 0; turn < 2_000; turn += 1) {
    if (ready()) return;
    await new Promise((done) => setImmediate(done));
  }
  throw new Error(message);
}
