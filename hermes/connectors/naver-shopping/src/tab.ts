import { CdpSession, httpJson, wsUrlFor } from "./cdp.ts";
import { classifyPage, humanStepError, naverHost } from "./classify.ts";
import { ToolError } from "./errors.ts";
import { GLOBAL_OBJECT, PAGE_PROBE, READY_STATE } from "./expressions.ts";
import { isStoreApi } from "./store-api.ts";

export type TabOptions = {
  /** 탭 열기부터 꺼내기까지의 전체 제한 시간. */
  timeoutMs?: number;
  /** 준비 상태를 다시 묻는 간격. */
  pollMs?: number;
  /** 옵션 드롭다운을 연 뒤 옵션이 실리기를 기다리는 시간. */
  optionWaitMs?: number;
  /** 상품 화면이 따로 부르는 요청의 응답(`Page.response`)을 기다리는 시간. */
  apiWaitMs?: number;
  /** 새 탭 대신 붙을, 앞서 사람에게 넘기며 남긴 탭이다. 승인한 채우기를 이어 갈 때만 준다. 없으면 `NAVER_SHOPPING_TAB_GONE` 이다. */
  tab?: string;
  /**
   * 거짓이면 탭에 화면 크기(`VIEWPORT`)를 걸지 않는다. 주문서 채우기만 준다.
   * 채우기의 「구매하기」 뒤 층과 주문서는 넓은 화면에서 재지 않아 그 동작을 바꾸지 않으려는 것이다.
   */
  wide?: boolean;
};

/**
 * 플러그인이 여는 탭의 화면 크기. 일반적인 FHD 화면이다(사용자 결정 2026-12-01).
 * 따로 정하지 않은 새 탭은 780px 폭이었고, 1024px 이하에서 상품 화면은 옵션 칸이 없는 좁은 모양이 된다(2026-12-01 실측).
 * 「내 브라우저」 화면 공유는 플러그인이 쥔 탭에는 크기를 보내지 않는다(`BrowserScreenSession` 의 쥔 탭 처리).
 */
export const VIEWPORT = {
  width: 1920,
  height: 1080,
  deviceScaleFactor: 1,
  mobile: false,
} as const;

/** 받아 둔 응답 하나. 본문은 부를 때 `Network.getResponseBody` 로 받는다. */
type Captured = { url: string; status: number; done: boolean };

/** 응답 본문을 다시 묻는 간격. */
const RESPONSE_POLL_MS = 50;

const DEFAULT_TIMEOUT_MS = 45_000;
const DEFAULT_POLL_MS = 250;
const DEFAULT_OPTION_WAIT_MS = 5_000;
const DEFAULT_API_WAIT_MS = 5_000;

/**
 * 사람에게 넘기며 남긴 탭이다. 이 MCP 서버 프로세스의 메모리에만 있다.
 * 다음 탭 열기가 새 탭을 열기 전에 모두 닫는다. 다음 호출은 「다 했어요」 뒤의 새 turn 에서 오므로 사람의 일은 끝났다고 본다.
 * 프로세스가 다시 뜨면 목록이 사라지고, 그 탭은 사람이 닫을 때까지 남는다.
 */
const leftTabs = new Set<string>();

/** 테스트가 앞 테스트의 남긴 탭을 지운다. */
export function forgetLeftTabs() {
  leftTabs.clear();
}

/** 앞서 남긴 탭을 닫는다. 닫지 못해도 읽기는 잇는다. 사람이 이미 닫은 탭일 수 있다. */
async function closeLeftTabs(cdpUrl: string) {
  const tabs = [...leftTabs];
  leftTabs.clear();
  for (const id of tabs)
    await httpJson(cdpUrl, `/json/close/${encodeURIComponent(id)}`).catch(
      () => {},
    );
}

/** 탭 하나에 붙은 연결이다. 식은 `expressions.ts` 의 상수만 싣는다. */
export type Page = {
  readonly id: string;
  /** 상수 식 하나를 부르고 값을 돌려준다. */
  evaluate(source: string): Promise<unknown>;
  /** 상수 함수 선언 하나를 인자 값과 함께 부른다. 인자는 값으로만 넘어가 식을 정하지 못한다. */
  call(declaration: string, args: unknown[]): Promise<unknown>;
  /** 전체 제한 시간에서 남은 밀리초. 넘었으면 일시 장애로 던진다. */
  remaining(): number;
  /** 옵션 드롭다운을 연 뒤 옵션이 실리기를 기다리는 시간. */
  readonly optionWaitMs: number;
  /** 상품 화면이 따로 부르는 요청의 응답을 기다리는 시간. */
  readonly apiWaitMs: number;
  /**
   * 이 탭이 받은 응답 가운데 `want` 가 고른 주소의 본문 글. 다 받은 것 가운데 마지막 것이다.
   * `waitMs` 안에 오지 않거나 본문을 받지 못하면 `null` 이다. `watchResponses` 를 이동 전에 불러야 받는다.
   */
  response(want: (url: URL) => boolean, waitMs: number): Promise<string | null>;
  /** 탭에 화면 크기(`VIEWPORT`)를 건다. 걸지 못해도 읽기는 잇고, 좁은 모양이면 옵션 진단이 화면 모양을 남긴다. */
  setViewport(): Promise<void>;
  /** 응답 받기를 켠다. `keepUrl` 이 고른 주소의 응답만 기억한다. */
  watchResponses(keepUrl: (url: URL) => boolean): Promise<void>;
  /** 정상으로 끝나도 이 탭을 닫지 않는다. 주문서 탭처럼 사람에게 남길 때 부른다. */
  keep(): void;
  /** 그 탭을 주소로 옮긴다. 이동 응답의 망 오류 글이 있으면 `errorText` 로 준다. */
  navigate(url: string): Promise<{ errorText?: unknown } | undefined>;
  /** 붙은 연결을 닫는다. 탭은 닫지 않는다. */
  close(): void;
};

/** 브라우저 대상 하나에 붙는다. 대화상자를 닫기로 넘기는 처리기를 먼저 걸고 `Page.enable` 을 켠다. 우리가 연 탭만 붙는다. */
export async function attachPage(
  cdpUrl: string,
  target: { id: string; webSocketDebuggerUrl: string },
  remaining: () => number,
  onKeep: () => void = () => {},
  optionWaitMs = DEFAULT_OPTION_WAIT_MS,
  apiWaitMs = DEFAULT_API_WAIT_MS,
): Promise<Page> {
  const session = await CdpSession.connect(
    wsUrlFor(cdpUrl, target.webSocketDebuggerUrl),
    remaining(),
  );
  session.onEvent("Page.javascriptDialogOpening", () => {
    session
      .send("Page.handleJavaScriptDialog", { accept: false })
      .catch(() => {});
  });
  try {
    await session.send("Page.enable", {}, remaining());
  } catch (error) {
    session.close();
    throw error;
  }
  const evaluate = async (source: string) => {
    const { result } = await session.send<{ result?: { value?: unknown } }>(
      "Runtime.evaluate",
      { expression: source, returnByValue: true },
      remaining(),
    );
    return result?.value;
  };
  const captured = new Map<string, Captured>();
  let keepUrl: (url: URL) => boolean = () => false;
  session.onEvent("Network.responseReceived", (event) => {
    const raw = event?.response?.url;
    if (typeof event?.requestId !== "string" || typeof raw !== "string") return;
    let url: URL;
    try {
      url = new URL(raw);
    } catch {
      return;
    }
    if (!keepUrl(url)) return;
    captured.set(event.requestId, {
      url: raw,
      status: Number(event.response.status),
      done: false,
    });
  });
  session.onEvent("Network.loadingFinished", (event) => {
    const seen = captured.get(event?.requestId);
    if (seen) seen.done = true;
  });
  session.onEvent("Network.loadingFailed", (event) => {
    captured.delete(event?.requestId);
  });
  return {
    id: target.id,
    evaluate,
    async setViewport() {
      try {
        await session.send(
          "Emulation.setDeviceMetricsOverride",
          { ...VIEWPORT },
          remaining(),
        );
      } catch (error) {
        if (error instanceof ToolError && error.handoff) throw error;
      }
    },
    async watchResponses(keep) {
      keepUrl = keep;
      await session.send("Network.enable", {}, remaining());
    },
    async response(want, waitMs) {
      const until = Date.now() + Math.min(waitMs, remaining());
      while (true) {
        const found = [...captured]
          .filter(
            ([, seen]) =>
              seen.done && seen.status === 200 && want(new URL(seen.url)),
          )
          .at(-1);
        if (found) {
          try {
            const body = await session.send<{
              body?: unknown;
              base64Encoded?: unknown;
            }>("Network.getResponseBody", { requestId: found[0] }, remaining());
            if (typeof body?.body !== "string") return null;
            return body.base64Encoded === true
              ? Buffer.from(body.body, "base64").toString("utf8")
              : body.body;
          } catch (error) {
            // 사람이 브라우저를 넘겨받았으면 그대로 넘긴다. 본문이 이미 버려진 응답은 받지 못한 것으로 본다.
            if (error instanceof ToolError && error.handoff) throw error;
            return null;
          }
        }
        if (Date.now() >= until) return null;
        await Bun.sleep(
          Math.min(RESPONSE_POLL_MS, Math.max(1, until - Date.now())),
        );
      }
    },
    async call(declaration, args) {
      // 함수 선언을 부를 대상은 페이지의 전역 객체다. 이동하면 객체 id 가 바뀌어 부를 때마다 새로 받는다.
      const global = await session.send<{ result?: { objectId?: unknown } }>(
        "Runtime.evaluate",
        { expression: GLOBAL_OBJECT },
        remaining(),
      );
      const objectId = global.result?.objectId;
      if (typeof objectId !== "string")
        throw new ToolError("NAVER_SHOPPING_UNAVAILABLE");
      const { result } = await session.send<{ result?: { value?: unknown } }>(
        "Runtime.callFunctionOn",
        {
          functionDeclaration: declaration,
          objectId,
          arguments: args.map((value) => ({ value })),
          returnByValue: true,
        },
        remaining(),
      );
      return result?.value;
    },
    navigate: (url) => session.send("Page.navigate", { url }, remaining()),
    remaining,
    optionWaitMs,
    apiWaitMs,
    keep: onKeep,
    close: () => session.close(),
  };
}

/** `document.readyState` 가 `complete` 가 될 때까지 묻는다. */
export async function waitReady(page: Page, pollMs: number) {
  while ((await page.evaluate(READY_STATE)) !== "complete")
    await Bun.sleep(Math.min(pollMs, page.remaining()));
}

/**
 * 새 탭 하나에서 주소를 열고 `work` 를 부른다. 읽기 도구는 아래 `readInTab` 으로 부른다.
 *
 * 순서는 빈 탭 열기, 붙기, 대화상자 처리기와 `Page.enable`, `Page.navigate`, 준비 상태, 화면 분류, `work` 다.
 * 처리기를 이동 전에 걸어 이동 중에 뜬 `alert`, `confirm` 도 닫기로 넘긴다. 이 탭은 사람이 쓰는 탭이 아니다.
 * 로그인·캡차·기기 인증 화면이면 아무것도 누르지 않고 그 탭을 남긴 채 그 종류의 넘기기 결과(`isError` 없음)로 끝난다. 사람이 그 탭에서 푼다.
 * 최종 주소가 네이버가 아니거나 `work` 가 `NAVER_SHOPPING_PAGE_CHANGED` 를 내면(예상 밖 화면) 읽기를 멈추고 그 탭을 남긴 채
 * `unexpected_page` 넘기기로 끝난다. 사람이 그 화면을 보고 판단한다. 그래서 `work` 는 탭을 닫기 전에 부른다.
 * 그 밖의 결과는 성공이든 실패든 그 탭을 닫는다. `work` 가 `page.keep()` 을 불렀으면 정상으로 끝나도 남긴다.
 * 다른 탭은 읽지 않고, 앞서 사람에게 넘기며 남긴 탭만 먼저 닫는다.
 * 남긴 탭은 결과의 `handoff` 칸에 싣는다. 전체 제한 시간을 넘긴 실패는 탭을 닫고 일시 장애다.
 * `options.tab` 을 주면 빈 탭 대신 그 남긴 탭에 붙어 같은 순서로 돈다. 승인한 채우기를 이어 갈 때다. 탭의 규칙은 새 탭과 같다.
 */
export async function workInTab<T>(
  cdpUrl: string,
  url: string,
  work: (page: Page) => Promise<T>,
  options: TabOptions = {},
): Promise<T> {
  const deadline = Date.now() + (options.timeoutMs ?? DEFAULT_TIMEOUT_MS);
  const remaining = () => {
    const left = deadline - Date.now();
    if (left <= 0) throw new ToolError("NAVER_SHOPPING_UNAVAILABLE");
    return left;
  };
  const pollMs = options.pollMs ?? DEFAULT_POLL_MS;
  // 이어 갈 탭은 앞서 남긴 탭이지만 닫지 않는다. 그 밖의 남긴 탭만 닫는다.
  if (options.tab) leftTabs.delete(options.tab);
  await closeLeftTabs(cdpUrl);
  const target = options.tab
    ? await keptTab(cdpUrl, options.tab, remaining())
    : ((await httpJson(cdpUrl, "/json/new?about:blank", {
        method: "PUT",
        timeoutMs: remaining(),
      })) as {
        id?: unknown;
        webSocketDebuggerUrl?: unknown;
      } | null);
  const targetId = typeof target?.id === "string" ? target.id : "";
  if (!targetId || typeof target?.webSocketDebuggerUrl !== "string")
    throw new ToolError("NAVER_SHOPPING_BROWSER_UNREACHABLE");
  let keepTab = false;
  let handedOff = false;
  let page: Page | null = null;
  try {
    page = await attachPage(
      cdpUrl,
      { id: targetId, webSocketDebuggerUrl: target.webSocketDebuggerUrl },
      remaining,
      () => {
        keepTab = true;
      },
      options.optionWaitMs,
      options.apiWaitMs,
    );
    if (options.wide !== false) await page.setViewport();
    await page.watchResponses(isStoreApi);
    const nav = await page.navigate(url);
    // 이동 자체가 실패하면(망 오류) Chrome 오류 화면도 준비 상태가 된다. 화면 바뀜이 아니라 일시 장애로 답한다.
    if (nav?.errorText) throw new ToolError("NAVER_SHOPPING_UNAVAILABLE");
    await waitReady(page, pollMs);
    const probe = ((await page.evaluate(PAGE_PROBE)) ?? {}) as {
      href?: unknown;
    };
    const kind = classifyPage(probe);
    const human = humanStepError(kind);
    if (human !== null && kind !== "ok") {
      handedOff = true;
      leftTabs.add(targetId);
      throw new ToolError(human, { need: kind, tab: targetId });
    }
    if (!naverHost(probe.href))
      throw new ToolError("NAVER_SHOPPING_PAGE_CHANGED");
    return await work(page);
  } catch (error) {
    if (handedOff) throw error;
    // `work` 가 이 탭을 사람에게 넘겼다(채우기의 로그인 확인). 그 탭을 남긴다
    if (error instanceof ToolError && error.handoff?.tab === targetId) {
      handedOff = true;
      leftTabs.add(targetId);
      throw error;
    }
    // 사람이 브라우저를 넘겨받아 중계가 닫았다. 그 탭은 사람의 것이라 닫지 않고 남긴다(닫기도 거절된다)
    if (error instanceof ToolError && error.handoff?.need === "human_browser") {
      handedOff = true;
      leftTabs.add(targetId);
      throw new ToolError(error.code, { need: "human_browser", tab: targetId });
    }
    if (Date.now() >= deadline) {
      keepTab = false;
      throw new ToolError("NAVER_SHOPPING_UNAVAILABLE");
    }
    if (
      error instanceof ToolError &&
      error.code === "NAVER_SHOPPING_PAGE_CHANGED" &&
      !error.handoff
    ) {
      handedOff = true;
      leftTabs.add(targetId);
      throw new ToolError(error.code, {
        need: "unexpected_page",
        tab: targetId,
      });
    }
    keepTab = false;
    throw error;
  } finally {
    page?.close();
    if (!keepTab && !handedOff)
      await httpJson(
        cdpUrl,
        `/json/close/${encodeURIComponent(targetId)}`,
      ).catch(() => {});
  }
}

/** 앞서 남긴 탭을 목록에서 찾는다. 사람이 닫았거나 브라우저가 다시 켜져 없으면 `NAVER_SHOPPING_TAB_GONE` 이다. */
async function keptTab(cdpUrl: string, id: string, timeoutMs: number) {
  const found = (await listTabs(cdpUrl, timeoutMs)).find(
    (tab) => tab.id === id,
  );
  if (!found) throw new ToolError("NAVER_SHOPPING_TAB_GONE");
  return found;
}

/**
 * 새 탭 하나에서 주소를 열고 고정 식 하나로 상태 JSON 글을 꺼내 `parse` 로 읽는다. 탭의 규칙은 `workInTab` 이 갖는다.
 * `parse` 는 탭이 열린 채 불리고 둘째 인자로 그 탭을 받는다. 상품 읽기가 옵션 드롭다운을 한 번 열 때 쓴다.
 */
export function readInTab<T>(
  cdpUrl: string,
  url: string,
  expression: string,
  parse: (raw: unknown, page?: Page) => T | Promise<T>,
  options: TabOptions = {},
): Promise<T> {
  return workInTab(
    cdpUrl,
    url,
    async (page) => parse(await page.evaluate(expression), page),
    options,
  );
}

/** 브라우저의 탭 목록(`/json/list` 의 `page`). 채우기가 「바로구매」 뒤 새로 열린 탭을 가릴 때만 쓴다. 탭 글은 읽지 않는다. */
export async function listTabs(cdpUrl: string, timeoutMs: number) {
  const listed = await httpJson(cdpUrl, "/json/list", { timeoutMs });
  return (Array.isArray(listed) ? listed : [])
    .filter(
      (item) =>
        item?.type === "page" &&
        typeof item.id === "string" &&
        typeof item.webSocketDebuggerUrl === "string",
    )
    .map((item) => ({
      id: item.id as string,
      url: typeof item.url === "string" ? (item.url as string) : "",
      webSocketDebuggerUrl: item.webSocketDebuggerUrl as string,
    }));
}

/** 우리가 연 탭 하나를 닫는다. 닫지 못해도 결과는 그대로 둔다. */
export async function closeTab(cdpUrl: string, id: string) {
  await httpJson(cdpUrl, `/json/close/${encodeURIComponent(id)}`).catch(
    () => {},
  );
}
