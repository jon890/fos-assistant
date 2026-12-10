import { chromium, type Browser, type Page, type ConnectOverCDPTransport } from "playwright-core";
import { ChromiumUnreachable, DeadlineExceeded } from "./operations.ts";

import { ScreenFailure } from "./sites.ts";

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
  return { ...message, params: { ...message.params, autoAttach: children, waitForDebuggerOnStart: false,
    filter: children ? [{ type: "iframe" }, { type: "worker" }, { exclude: true }] : undefined } };
}

type SelectPage = (id: string, signal: AbortSignal) => Promise<Page | null>;
const selectors = new WeakMap<Browser, SelectPage>();

async function connect(port: number, signal: AbortSignal): Promise<Browser> {
  const timeout = AbortSignal.timeout(5000);
  const deadline = AbortSignal.any([signal, timeout]);
  let socket: WebSocket | undefined;
  const close = () => socket?.close();
  deadline.addEventListener("abort", close, { once: true });
  try {
    const base = "http://127.0.0.1:" + port;
    const response = await fetch(base + "/json/version", { signal: deadline, redirect: "error" });
    const endpoint = new URL((await response.json()).webSocketDebuggerUrl);
    if (endpoint.origin !== base.replace("http:", "ws:") || !endpoint.pathname.startsWith("/devtools/browser/")) {
      throw new ChromiumUnreachable("connect");
    }
    deadline.throwIfAborted();
    const ws = socket = new WebSocket(endpoint);
    await new Promise<void>((resolve, reject) => {
      ws.onopen = () => resolve();
      ws.onerror = ws.onclose = () => reject(new ChromiumUnreachable("connect"));
    });
    const transport: ConnectOverCDPTransport = {
      send(raw) {
        const message = raw as Command;
        const next = forwardCommand(message);
        if (next) ws.send(JSON.stringify(next));
        else queueMicrotask(() => transport.onmessage?.({ id: message.id, sessionId: message.sessionId, result: {} }));
      },
      close,
    };
    let commandId = 0;
    const commands = new Map<number, (ok: boolean) => void>();
    ws.onmessage = event => {
      const message = JSON.parse(event.data);
      if (message.id < 0) {
        commands.get(message.id)?.(!message.error);
        commands.delete(message.id);
      } else transport.onmessage?.(message);
    };
    ws.onclose = () => transport.onclose?.("closed");
    const browser = await chromium.connectOverCDP(transport, { noDefaults: true, timeout: 5000 });
    const context = browser.contexts()[0];
    context.on("dialog", () => {});
    const pages = new Map<string, Page>();
    // 화면 동작은 직렬로 실행한다. 이 연결에서 직접 붙인 탭만 page 사건을 낸다.
    selectors.set(browser, async (id, request) => {
      const known = pages.get(id);
      if (known && !known.isClosed()) return known;
      request.throwIfAborted();
      const result = Promise.withResolvers<Page | null>();
      const key = --commandId;
      const opened = (page: Page) => result.resolve(page);
      const disconnected = () => result.reject(new ChromiumUnreachable("closed"));
      const abort = () => { close(); result.reject(new DeadlineExceeded()); };
      context.once("page", opened);
      browser.once("disconnected", disconnected);
      request.addEventListener("abort", abort, { once: true });
      commands.set(key, ok => { if (!ok) result.resolve(null); });
      try {
        ws.send(JSON.stringify({ id: key, method: "Target.attachToTarget", params: { targetId: id, flatten: true } }));
        const page = await result.promise;
        if (page) {
          pages.set(id, page);
          page.once("close", () => pages.delete(id));
        }
        return page;
      } finally {
        commands.delete(key);
        request.removeEventListener("abort", abort);
        browser.off("disconnected", disconnected);
        context.off("page", opened);
      }
    });
    deadline.throwIfAborted();
    return browser;
  } catch (error) {
    close();
    if (deadline.aborted || (error as Error).name === "TimeoutError") throw new DeadlineExceeded();
    throw new ChromiumUnreachable(socket?.readyState === WebSocket.CLOSED ? "closed" : "connect");
  } finally {
    deadline.removeEventListener("abort", close);
  }
}

/** 시작 확인은 CDP HTTP만 쓴다. 화면 동작에서 처음 연결하고 끊긴 뒤의 호출에서 다시 붙는다. */
export class BrowserConnection {
  private port: number;
  private browser?: Browser;
  private connecting?: Promise<Browser>;

  constructor(port: number) {
    this.port = port;
  }

  /** 이미 죽은 렌더러는 enable 응답 전에 Inspector.targetCrashed를 보낸다. */
  async isCrashed(id: string, signal: AbortSignal): Promise<boolean> {
    signal.throwIfAborted();
    if (!/^[A-Za-z0-9]+$/.test(id)) return false;
    const ws = new WebSocket(`ws://127.0.0.1:${this.port}/devtools/page/${id}`);
    const result = Promise.withResolvers<boolean>();
    const abort = () => result.reject(new DeadlineExceeded());
    const lost = () => result.reject(this.browser?.isConnected() ? new ScreenFailure("page_changed") : new ChromiumUnreachable("closed"));
    ws.onopen = () => ws.send(JSON.stringify({ id: 1, method: "Inspector.enable" }));
    ws.onmessage = event => {
      const msg = JSON.parse(event.data);
      if (msg.method === "Inspector.targetCrashed") result.resolve(true);
      if (msg.id === 1 && !msg.error) result.resolve(false);
      if (msg.id === 1 && msg.error) lost();
    };
    ws.onclose = ws.onerror = lost;
    signal.addEventListener("abort", abort, { once: true });
    try { return await result.promise; }
    finally {
      signal.removeEventListener("abort", abort);
      ws.close();
    }
  }

  async session(id: string, signal: AbortSignal) {
    const browser = await this.get(signal);
    const page = await selectors.get(browser)!(id, signal);
    return page ? { page, session: await page.context().newCDPSession(page) } : null;
  }

  get(signal: AbortSignal, wait = true): Promise<Browser> {
    if (this.browser?.isConnected()) return Promise.resolve(this.browser);
    if (!wait) return Promise.reject(new DeadlineExceeded());
    this.connecting ??= connect(this.port, signal).then(browser => this.browser = browser)
      .finally(() => { this.connecting = undefined; });
    return this.connecting;
  }
}
