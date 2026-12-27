import {
  chromium,
  selectors as engines,
  type Browser,
  type CDPSession,
  type Dialog,
  type Page,
  type ConnectOverCDPTransport,
} from "playwright-core";
import { selectorEngine } from "../page/page-read.ts";
import { ChromiumUnreachable, DeadlineExceeded } from "./operations.ts";

import { ScreenFailure } from "./sites.ts";
import { connectBrowser, ScreenCdp } from "../stream/stream-cdp.ts";

interface Command {
  id: number;
  method: string;
  params?: Record<string, unknown>;
  sessionId?: string;
}

/** 사람이 연 확인 창과 새 창은 서비스를 멈춰도 독립적으로 사용할 수 있어야 한다. */
export function forwardCommand(message: Command): Command | null {
  if (message.method === "Page.handleJavaScriptDialog") return null;
  if (message.method !== "Target.setAutoAttach") return message;
  const children = Boolean(message.sessionId && message.params?.autoAttach);
  return {
    ...message,
    params: {
      ...message.params,
      autoAttach: children,
      waitForDebuggerOnStart: false,
      filter: children
        ? [{ type: "iframe" }, { type: "worker" }, { exclude: true }]
        : undefined,
    },
  };
}

// 연결마다 새 이름으로 등록한 선택자 엔진의 이름이다. connect 가 적는다.
const engineNames = new WeakMap<Browser, string>();
let engineCount = 0;

/** 붙지 못했을 때 다시 붙어 보기까지 쉬는 시간이다. */
export const REATTACH_MS = 1000;

// 요청이 끝나 끊기로 한 연결이다. 끊긴 사건이 오기 전까지는 붙어 있다고 답하므로 따로 적는다.
const closing = new WeakSet<Browser>();
const usable = (browser?: Browser): browser is Browser =>
  browser?.isConnected() === true && !closing.has(browser);

type SelectPage = ((
  id: string,
  signal: AbortSignal,
) => Promise<Page | null>) & { known(id: string): boolean };
const selectors = new WeakMap<Browser, SelectPage>();
// 창의 CDP 세션은 붙어 있는 동안 다시 쓴다. 호출마다 만들고 떼면 왕복이 둘 늘어난다.
const sessions = new WeakMap<Page, Promise<CDPSession>>();
const guards = new WeakMap<Page, Promise<CDPSession>>();
const guarded = new WeakMap<CDPSession, CDPSession>();

/**
 * 이동을 감시하는 세션이다. 동작의 세션은 마감에 떼지만 이것은 창이 닫힐 때까지 떼지 않는다.
 * 떼면 응답을 기다리던 이동이 어디로 넘어가는지 볼 수 없다. 렌더러가 답해야 하는 명령은 보내지 않는다. 막힌 탭에서 끝나지 않는다.
 */
export const guardSession = (session: CDPSession): CDPSession =>
  guarded.get(session) ?? session;

async function connect(port: number): Promise<Browser> {
  const deadline = AbortSignal.timeout(5000);
  let socket: WebSocket | undefined;
  const close = () => socket?.close();
  deadline.addEventListener("abort", close, { once: true });
  try {
    const base = "http://127.0.0.1:" + port;
    const response = await fetch(base + "/json/version", {
      signal: deadline,
      redirect: "error",
    });
    const endpoint = new URL((await response.json()).webSocketDebuggerUrl);
    if (
      endpoint.origin !== base.replace("http:", "ws:") ||
      !endpoint.pathname.startsWith("/devtools/browser/")
    ) {
      throw new ChromiumUnreachable("connect");
    }
    deadline.throwIfAborted();
    const ws = (socket = new WebSocket(endpoint));
    await new Promise<void>((resolve, reject) => {
      ws.onopen = () => resolve();
      ws.onerror = ws.onclose = () =>
        reject(new ChromiumUnreachable("connect"));
    });
    const transport: ConnectOverCDPTransport = {
      send(raw) {
        const message = raw as Command;
        const next = forwardCommand(message);
        if (next) ws.send(JSON.stringify(next));
        else
          queueMicrotask(() =>
            transport.onmessage?.({
              id: message.id,
              sessionId: message.sessionId,
              result: {},
            }),
          );
      },
      close,
    };
    let commandId = 0;
    const commands = new Map<number, (sessionId?: string) => void>();
    const attached = new Map<string, Page>();
    const leaving = new Map<Page, Dialog>();
    ws.onmessage = (event) => {
      const message = JSON.parse(event.data);
      if (message.id < 0) {
        commands.get(message.id)?.(message.result?.sessionId);
        commands.delete(message.id);
        return;
      }
      const forward = () => transport.onmessage?.(message);
      const page = attached.get(message.sessionId);
      if (message.method !== "Page.javascriptDialogClosed" || !page)
        return forward();
      const dialog = leaving.get(page);
      leaving.delete(page);
      if (!dialog || message.params.result) return forward();
      // 떠나기를 취소해도 Playwright 는 스스로 답한 때에만 그 이동을 잊는다. 잊지 않으면 다음 누르기가 끝나지 않을 이동을 기다린다.
      // 이 답은 forwardCommand 가 브라우저에 보내지 않는다. 닫힌 뒤에는 답할 수 없어 닫혔다는 사건보다 먼저 한다
      void dialog.dismiss().then(forward, forward);
    };
    ws.onclose = () => transport.onclose?.("closed");
    const browser = await chromium.connectOverCDP(transport, {
      noDefaults: true,
      timeout: 5000,
    });
    const context = browser.contexts()[0];
    context.on("dialog", (dialog) => {
      const page = dialog.page();
      if (page && dialog.type() === "beforeunload") leaving.set(page, dialog);
    });
    // 선택자 엔진을 격리된 실행 공간에서 돌게 등록한다(설계 DECISION19). 창에 붙기 전이어야 해서 연결 직후에 한다.
    // 연결 전에 등록해 둔 엔진은 connectOverCDP 의 기본 컨텍스트로 넘어가지 않고(playwright-core 1.65.2), 같은 이름은 두 번
    // 등록하지 못한다. 그래서 연결마다 새 이름으로 등록한다. 등록은 그때 붙어 있는 컨텍스트에 바로 간다.
    const engine = "fos" + ++engineCount;
    await engines.register(
      engine,
      { content: selectorEngine() },
      { contentScript: true },
    );
    engineNames.set(browser, engine);
    const pages = new Map<string, Page>();
    // 화면 동작은 직렬로 실행한다. 이 연결에서 직접 붙인 탭만 page 사건을 낸다.
    selectors.set(
      browser,
      Object.assign(
        async (id: string, request: AbortSignal) => {
          const known = pages.get(id);
          if (known && !known.isClosed()) return known;
          request.throwIfAborted();
          const result = Promise.withResolvers<Page | null>();
          const key = --commandId;
          const opened = (page: Page) => result.resolve(page);
          const disconnected = () =>
            result.reject(new ChromiumUnreachable("closed"));
          const abort = () => {
            closing.add(browser);
            close();
            result.reject(new DeadlineExceeded());
          };
          context.once("page", opened);
          browser.once("disconnected", disconnected);
          request.addEventListener("abort", abort, { once: true });
          let sessionId = "";
          commands.set(key, (attachedAs) => {
            if (attachedAs) sessionId = attachedAs;
            else result.resolve(null);
          });
          try {
            ws.send(
              JSON.stringify({
                id: key,
                method: "Target.attachToTarget",
                params: { targetId: id, flatten: true },
              }),
            );
            const page = await result.promise;
            if (page) {
              pages.set(id, page);
              attached.set(sessionId, page);
              page.once("close", () => {
                pages.delete(id);
                attached.delete(sessionId);
                leaving.delete(page);
              });
            }
            return page;
          } finally {
            commands.delete(key);
            request.removeEventListener("abort", abort);
            browser.off("disconnected", disconnected);
            context.off("page", opened);
          }
        },
        { known: (id: string) => pages.get(id)?.isClosed() === false },
      ),
    );
    deadline.throwIfAborted();
    return browser;
  } catch (error) {
    close();
    if (deadline.aborted || (error as Error).name === "TimeoutError")
      throw new DeadlineExceeded();
    throw new ChromiumUnreachable(
      socket?.readyState === WebSocket.CLOSED ? "closed" : "connect",
    );
  } finally {
    deadline.removeEventListener("abort", close);
  }
}

/**
 * Chromium 에 붙어 있는 Playwright 연결이다. keep 을 부르면 요청을 기다리지 않고 붙기 시작하고 끊기면 스스로 다시 붙는다.
 * 부르지 않으면 화면 동작이 올 때 붙는다. 연결 한 번은 요청의 마감과 무관하게 자기 마감(5초)까지 간다.
 */
export class BrowserConnection {
  private port: number;
  private browser?: Browser;
  private connecting?: Promise<Browser>;
  private kept = false;

  constructor(port: number) {
    this.port = port;
  }

  /** 이미 죽은 렌더러는 enable 응답 전에 Inspector.targetCrashed를 보낸다. */
  async isCrashed(id: string, signal: AbortSignal): Promise<boolean> {
    signal.throwIfAborted();
    if (!/^[A-Za-z0-9]+$/.test(id)) return false;
    return this.ask(id, ["Inspector.enable"], signal);
  }

  /**
   * 렌더러가 답할 때까지 기다린다. 같은 렌더러의 다른 창이 확인 창을 띄웠으면 마감까지 답이 없다.
   * Inspector.enable 은 렌더러가 막혀 있어도 브라우저 프로세스가 답해 이것만으로는 알 수 없다. 죽은 렌더러는 기다리지 않고 끝낸다.
   */
  async answered(id: string, signal: AbortSignal): Promise<void> {
    signal.throwIfAborted();
    await this.ask(id, ["Page.getFrameTree", "Inspector.enable"], signal);
  }

  /** Playwright 를 거치지 않는 탭의 연결이다. 요청이 끝나도 남고 부른 쪽이 닫는다. 막힌 탭에도 붙는다. */
  page(id: string): Promise<ScreenCdp> {
    return ScreenCdp.connect(
      `ws://127.0.0.1:${this.port}/devtools/page/${id}`,
      new AbortController().signal,
    );
  }

  /**
   * Playwright 를 거치지 않는 브라우저 전체의 연결이다. 마감이 와도 스스로 끊기지 않고 부른 쪽이 닫는다.
   * 멈춰 둔 창이 있을 때 먼저 끊기면 그 창이 풀려 요청이 나간다.
   */
  async whole(signal: AbortSignal): Promise<ScreenCdp> {
    signal.throwIfAborted();
    const connecting = connectBrowser(this.port, new AbortController().signal);
    const aborted = Promise.withResolvers<never>();
    const abort = () => {
      void connecting.then((cdp) => cdp.close()).catch(() => {});
      aborted.reject(new DeadlineExceeded());
    };
    signal.addEventListener("abort", abort, { once: true });
    try {
      return await Promise.race([connecting, aborted.promise]);
    } finally {
      signal.removeEventListener("abort", abort);
    }
  }

  /** 첫 명령의 답이 오면 false, 렌더러가 죽었으면 true 다. */
  private async ask(
    id: string,
    methods: string[],
    signal: AbortSignal,
  ): Promise<boolean> {
    const ws = new WebSocket(`ws://127.0.0.1:${this.port}/devtools/page/${id}`);
    const result = Promise.withResolvers<boolean>();
    const abort = () => result.reject(new DeadlineExceeded());
    const lost = () =>
      result.reject(
        this.browser?.isConnected()
          ? new ScreenFailure("page_changed")
          : new ChromiumUnreachable("closed"),
      );
    ws.onopen = () =>
      methods.forEach((method, index) =>
        ws.send(JSON.stringify({ id: index + 1, method })),
      );
    ws.onmessage = (event) => {
      const msg = JSON.parse(event.data);
      if (msg.method === "Inspector.targetCrashed") result.resolve(true);
      if (msg.id === 1 && !msg.error) result.resolve(false);
      if (msg.id === 1 && msg.error) lost();
    };
    ws.onclose = ws.onerror = lost;
    signal.addEventListener("abort", abort, { once: true });
    try {
      return await result.promise;
    } finally {
      signal.removeEventListener("abort", abort);
      ws.close();
    }
  }

  /** 이 연결이 이미 붙인 창인가. 붙인 뒤의 렌더러 종료는 연결의 사건으로 안다. */
  known(id: string): boolean {
    return (
      this.browser?.isConnected() === true &&
      selectors.get(this.browser)!.known(id)
    );
  }

  /**
   * 창과 그 창의 CDP 세션을 준다. 세션은 창에 붙어 있는 동안 다시 쓴다.
   * 진행 중인 명령을 끊어야 할 때(마감)만 drop 으로 뗀다. 다음 호출이 새 세션을 만든다.
   */
  async session(id: string, signal: AbortSignal) {
    const browser = await this.get(signal);
    const page = await selectors.get(browser)!(id, signal);
    if (!page) return null;
    const open = (known: typeof sessions) => {
      let opening = known.get(page);
      if (!opening) {
        opening = page.context().newCDPSession(page);
        known.set(page, opening);
        opening.catch(() => known.delete(page));
      }
      return opening;
    };
    const opening = open(sessions);
    const [session, guard] = await Promise.all([opening, open(guards)]);
    guarded.set(session, guard);
    const drop = async () => {
      if (sessions.get(page) === opening) sessions.delete(page);
      await session.detach().catch(() => {});
    };
    return { page, session, engine: engineNames.get(browser)!, drop };
  }

  /** 지금 Chromium 에 붙어 있는가. 준비 확인이 답한다. */
  attached(): boolean {
    return usable(this.browser);
  }

  /** 뜨자마자 붙기 시작하고, 붙지 못했거나 끊기면 다시 붙는다(설계 DECISION23). */
  keep(): void {
    this.kept = true;
    void this.attach().catch(() => {});
  }

  private attach(): Promise<Browser> {
    this.connecting ??= connect(this.port)
      .then(
        (browser) => {
          this.browser = browser;
          browser.once("disconnected", () => {
            // 끊기는 사이 새로 붙었으면 그대로 쓴다
            if (this.kept && this.browser === browser)
              void this.attach().catch(() => {});
          });
          return browser;
        },
        (error) => {
          if (this.kept)
            setTimeout(
              () => void this.attach().catch(() => {}),
              REATTACH_MS,
            ).unref();
          throw error;
        },
      )
      .finally(() => {
        this.connecting = undefined;
      });
    return this.connecting;
  }

  async get(signal: AbortSignal, wait = true): Promise<Browser> {
    if (usable(this.browser)) return this.browser;
    if (!wait || signal.aborted) throw new DeadlineExceeded();
    const aborted = Promise.withResolvers<never>();
    const abort = () => aborted.reject(new DeadlineExceeded());
    signal.addEventListener("abort", abort, { once: true });
    try {
      return await Promise.race([this.attach(), aborted.promise]);
    } finally {
      signal.removeEventListener("abort", abort);
    }
  }
}
