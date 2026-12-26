// 준비 확인과 켠 직후의 탭 정리다. Chromium 에는 컨테이너 안 loopback CDP 의 HTTP 주소로만 닿는다.
// 화면 동작이 쓰는 Playwright 연결은 connection.ts 가 갖고, 준비 확인은 그 연결이 붙어 있는지만 답에 더한다.

import { OPERATIONS, SERVICE_NAME } from "./protocol.ts";

/** Chromium 의 loopback CDP 에 닿지 못했다. kind 는 오류의 종류이고 주소와 메시지는 담지 않는다. */
export class ChromiumUnreachable extends Error {
  readonly kind: string;

  constructor(kind: string) {
    super("chromium unreachable");
    this.kind = kind;
  }
}

/** 마감이 지나 멈췄다. */
export class DeadlineExceeded extends Error {
  constructor() {
    super("deadline exceeded");
  }
}

export interface CdpPage {
  id: string;
  url: string;
}

/** loopback CDP 의 HTTP 주소다. 테스트가 대역으로 바꾼다. */
export interface CdpHttp {
  version(signal: AbortSignal): Promise<void>;
  pages(signal: AbortSignal): Promise<CdpPage[]>;
  create(url: string, signal: AbortSignal): Promise<CdpPage>;
  /** false 면 사이트의 창이 떠 있어 닫지 않고 남겼다(dialogs.ts 의 safeClose). */
  close(id: string, signal: AbortSignal): Promise<void | false>;
}

const TARGET_ID = /^[A-Za-z0-9]+$/;

function failureKind(error: unknown): string {
  const cause = (error as { cause?: NodeJS.ErrnoException }).cause;
  return cause?.code ?? (error as Error).name ?? "Error";
}

/** fetch 로 부르는 CDP 의 HTTP 주소다. 마감으로 멈추면 DeadlineExceeded, 그 밖의 실패는 ChromiumUnreachable 이다. */
export function cdpHttp(port: number): CdpHttp {
  const base = `http://127.0.0.1:${port}`;
  async function call(
    path: string,
    method: string,
    signal: AbortSignal,
  ): Promise<unknown> {
    let response: Response;
    try {
      response = await fetch(base + path, { method, signal });
    } catch (error) {
      if (signal.aborted) throw new DeadlineExceeded();
      throw new ChromiumUnreachable(failureKind(error));
    }
    const text = await response.text().catch(() => {
      if (signal.aborted) throw new DeadlineExceeded();
      throw new ChromiumUnreachable("body");
    });
    if (!response.ok) throw new ChromiumUnreachable(`http_${response.status}`);
    if (text.trim() === "") return null;
    try {
      return JSON.parse(text);
    } catch {
      // close 는 JSON 이 아닌 글로 답한다
      return null;
    }
  }
  const page = (value: unknown): CdpPage => {
    const item = value as { id?: unknown; url?: unknown };
    if (typeof item?.id !== "string" || !TARGET_ID.test(item.id))
      throw new ChromiumUnreachable("bad_target");
    return { id: item.id, url: typeof item.url === "string" ? item.url : "" };
  };
  return {
    version: async (signal) =>
      void (await call("/json/version", "GET", signal)),
    pages: async (signal) => {
      const body = await call("/json/list", "GET", signal);
      if (!Array.isArray(body)) throw new ChromiumUnreachable("bad_list");
      return body
        .filter(
          (item) =>
            item?.type === "page" &&
            typeof item.id === "string" &&
            TARGET_ID.test(item.id) &&
            // 인쇄를 저장하는 동안 잠깐 생기는 브라우저 자체 화면이다. 지금 화면으로 고르지 않는다
            !String(item.url).startsWith("chrome://print"),
        )
        .map(page);
    },
    create: async (url, signal) =>
      page(
        await call(
          `/json/new?${encodeURIComponent(url).replaceAll("+", "%20")}`,
          "PUT",
          signal,
        ),
      ),
    close: async (id, signal) => {
      if (!TARGET_ID.test(id)) throw new ChromiumUnreachable("bad_target");
      await call(`/json/close/${id}`, "GET", signal);
    },
  };
}

export interface ReadyResult {
  service: string;
  operations: string[];
  chromium: boolean;
  /** Playwright 연결이 Chromium 에 붙어 있는가. 켜기가 이것이 참이 될 때까지 기다린다. */
  attached: boolean;
  /** 이미지를 빌드한 commit(40자리 소문자 16진수). 이미지의 SOURCE_COMMIT 이 없거나 모양이 틀리면 null 이다. */
  commit: string | null;
}

const COMMIT = /^[0-9a-f]{40}$/;

/** 이미지의 SOURCE_COMMIT 환경 값을 ready 가 알릴 값으로 고른다. 없거나 모양이 틀리면 null 이다. */
export function sourceCommit(value: string | undefined): string | null {
  return value !== undefined && COMMIT.test(value) ? value : null;
}

/**
 * 서비스의 이름표, 가진 동작의 목록, Chromium 의 loopback CDP 가 답하는지, Playwright 연결이 붙어 있는지, 이미지의 commit 을 돌려준다.
 * Control Plane 이 commit 을 기대 commit 과 비교해 옛 이미지의 브라우저를 껐다 켠다.
 */
export async function ready(
  cdp: CdpHttp,
  signal: AbortSignal,
  attached: () => boolean = () => false,
  commit: string | null = null,
): Promise<ReadyResult> {
  let chromium = true;
  try {
    await cdp.version(signal);
  } catch (error) {
    if (error instanceof DeadlineExceeded) throw error;
    chromium = false;
  }
  return {
    service: SERVICE_NAME,
    operations: Object.keys(OPERATIONS),
    chromium,
    attached: attached(),
    commit,
  };
}

/** 남길 빈 화면의 주소다. 이미지가 Chromium 을 이 주소로 띄운다. */
export const BLANK = "about:blank";
/** 탭 목록을 보는 횟수와 그 사이 쉬는 시간이다. 복원이 CDP 가 답한 뒤에도 이어질 수 있어 여러 번 본다. */
export const TRIM_ROUNDS = 3;
export const TRIM_GAP_MS = 500;

function pause(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) return reject(new DeadlineExceeded());
    const timer = setTimeout(() => {
      signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    const onAbort = () => {
      clearTimeout(timer);
      reject(new DeadlineExceeded());
    };
    signal.addEventListener("abort", onAbort, { once: true });
  });
}

/**
 * 켠 직후 빈 화면 하나만 남기고 복원된 탭을 닫는다. 빈 화면이 없으면 하나 만든다.
 * 규칙은 옮기기 전 Control Plane 의 RestoredTabCleanup 그대로다. 닫은 탭의 수만 돌려주고 주소는 돌려주지 않는다.
 */
export async function trimStartup(
  cdp: CdpHttp,
  signal: AbortSignal,
  gapMs = TRIM_GAP_MS,
): Promise<{ closed: number }> {
  let closed = 0;
  for (let round = 0; round < TRIM_ROUNDS; round++) {
    if (round > 0) await pause(gapMs, signal);
    const pages = await cdp.pages(signal);
    const keep =
      pages.find((page) => page.url === BLANK)?.id ??
      (await cdp.create(BLANK, signal)).id;
    for (const page of pages) {
      if (page.id === keep) continue;
      if ((await cdp.close(page.id, signal)) !== false) closed++;
    }
  }
  return { closed };
}
