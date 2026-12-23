// 로컬 슬롯의 web 에 Google 없이 들어가는 로그인 쿠키를 만든다. 부르는 쪽은 local-stack.ts 의 open 이다.
// next-auth 와 Playwright 는 web 의 의존성을 쓴다. 쿠키 값과 비밀값은 출력하지 않는다.
import { chmodSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

import { SOURCE_ROOT, type Slot } from "./config.ts";

/** 세션이 살아 있는 시간이다. 검증 한 번보다 넉넉하게 둔다. */
const MAX_AGE_SECONDS = 6 * 3600;

/**
 * 열 주소를 정한다. 이 슬롯 web 의 localhost 만 받는다. 운영 주소나 다른 포트는 거절한다.
 * 경로(`/...`)는 localhost 주소에 붙인다.
 */
export function sessionTarget(
  input: string | undefined,
  webPort: number,
): string {
  const origin = `http://localhost:${webPort}`;
  const url = new URL(input ?? "/", origin);
  if (url.origin !== origin || url.username || url.password)
    throw new Error(
      `open 은 이 슬롯의 ${origin} 만 연다. 운영 주소나 다른 주소로는 쓸 수 없다`,
    );
  return url.href;
}

/** 로그인 상태 파일의 자리다. 슬롯의 실행 폴더에 두고 down 이 지운다. */
export function sessionStateFile(runDir: string): string {
  return join(runDir, "web-session.json");
}

/** web 의 의존성에서 모듈을 읽는다. */
async function fromWeb<T>(name: string): Promise<T> {
  let resolved: string;
  try {
    resolved = createRequire(join(SOURCE_ROOT, "web/package.json")).resolve(
      name,
    );
  } catch {
    throw new Error(
      `web 의존성 ${name} 이 없다. pnpm --dir web install --frozen-lockfile 을 먼저 돌린다`,
    );
  }
  return (await import(pathToFileURL(resolved).href)) as T;
}

/** next-auth/jwt 에서 쓰는 만큼이다. */
type NextAuthJwt = {
  encode: (options: {
    token: Record<string, string>;
    secret: string;
    salt: string;
    maxAge: number;
  }) => Promise<string>;
};

/** Playwright 에서 쓰는 만큼이다. CommonJS 라 import 하면 default 아래에 담길 수 있다. */
type Page = {
  goto: (url: string) => Promise<unknown>;
  once: (event: "close", listener: () => void) => void;
};
type Browser = {
  newContext: (options: {
    storageState: string;
    viewport: null;
  }) => Promise<{ newPage: () => Promise<Page> }>;
  once: (event: "disconnected", listener: () => void) => void;
  close: () => Promise<void>;
};
type Chromium = {
  launch: (options: { headless: boolean }) => Promise<Browser>;
};
type Playwright = { chromium?: Chromium; default?: { chromium: Chromium } };

/** 쿠키 이름은 web/src/auth.ts 와 compose 의 AUTH_COOKIE_PREFIX 규칙을 따른다. */
export function sessionCookieName(slot: Pick<Slot, "index" | "name">): string {
  return `${slot.index === 0 ? "authjs" : `authjs-${slot.name}`}.session-token`;
}

/**
 * 그 사용자의 로그인 쿠키를 담은 Playwright storageState 파일을 소유자만 읽게 쓰고 그 경로를 돌려준다.
 */
export async function writeSessionState(options: {
  runDir: string;
  secret: string;
  slot: Pick<Slot, "index" | "name">;
  email: string;
}): Promise<string> {
  const { encode } = await fromWeb<NextAuthJwt>("next-auth/jwt");
  const name = sessionCookieName(options.slot);
  const value = await encode({
    token: {
      sub: options.email,
      email: options.email,
      name: options.email.split("@")[0],
    },
    secret: options.secret,
    salt: name,
    maxAge: MAX_AGE_SECONDS,
  });
  const state = {
    cookies: [
      {
        name,
        value,
        domain: "localhost",
        path: "/",
        expires: Math.floor(Date.now() / 1000) + MAX_AGE_SECONDS,
        httpOnly: true,
        secure: false,
        sameSite: "Lax",
      },
    ],
    origins: [],
  };
  const file = sessionStateFile(options.runDir);
  mkdirSync(options.runDir, { recursive: true });
  // 이미 있는 파일은 mode 가 바뀌지 않으므로 지우고 쓴다
  rmSync(file, { force: true });
  writeFileSync(file, JSON.stringify(state), { mode: 0o600 });
  chmodSync(file, 0o600);
  return file;
}

/** 로그인 상태를 넣은 브라우저 창을 열고 닫힐 때까지 기다린다. */
export async function openSession(file: string, url: string): Promise<void> {
  const playwright = await fromWeb<Playwright>("@playwright/test");
  const chromium = playwright.chromium ?? playwright.default!.chromium;
  const browser = await chromium.launch({ headless: false });
  const context = await browser.newContext({
    storageState: file,
    viewport: null,
  });
  const page = await context.newPage();
  const closed = new Promise<void>((resolve) => {
    page.once("close", () => resolve());
    browser.once("disconnected", () => resolve());
  });
  await page.goto(url);
  await closed;
  await browser.close();
}
