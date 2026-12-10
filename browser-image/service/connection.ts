import { chromium, selectors as engines, type Browser, type Page, type ConnectOverCDPTransport } from "playwright-core";
import { selectorEngine } from "./page-read.ts";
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

// 연결마다 새 이름으로 등록한 선택자 엔진의 이름이다. connect 가 적는다.
const engineNames = new WeakMap<Browser, string>();
let engineCount = 0;

/** 붙지 못했을 때 다시 붙어 보기까지 쉬는 시간이다. */
export const REATTACH_MS = 1000;

type SelectPage = (id: string, signal: AbortSignal) => Promise<Page | null>;
const selectors = new WeakMap<Browser, SelectPage>();

async function connect(port: number): Promise<Browser> {
  const deadline = AbortSignal.timeout(5000);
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
    // 선택자 엔진을 격리된 실행 공간에서 돌게 등록한다(설계 DECISION19). 창에 붙기 전이어야 해서 연결 직후에 한다.
    // 연결 전에 등록해 둔 엔진은 connectOverCDP 의 기본 컨텍스트로 넘어가지 않고(playwright-core 1.65.2), 같은 이름은 두 번
    // 등록하지 못한다. 그래서 연결마다 새 이름으로 등록한다. 등록은 그때 붙어 있는 컨텍스트에 바로 간다.
    const engine = "fos" + ++engineCount;
    await engines.register(engine, { content: selectorEngine() }, { contentScript: true });
    engineNames.set(browser, engine);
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
    return page ? { page, session: await page.context().newCDPSession(page), engine: engineNames.get(browser)! } : null;
  }

  /** 지금 Chromium 에 붙어 있는가. 준비 확인이 답한다. */
  attached(): boolean {
    return this.browser?.isConnected() === true;
  }

  /** 뜨자마자 붙기 시작하고, 붙지 못했거나 끊기면 다시 붙는다(설계 DECISION23). */
  keep(): void {
    this.kept = true;
    void this.attach().catch(() => {});
  }

  private attach(): Promise<Browser> {
    this.connecting ??= connect(this.port).then(browser => {
      this.browser = browser;
      browser.once("disconnected", () => { if (this.kept) void this.attach().catch(() => {}); });
      return browser;
    }, error => {
      if (this.kept) setTimeout(() => void this.attach().catch(() => {}), REATTACH_MS).unref();
      throw error;
    }).finally(() => { this.connecting = undefined; });
    return this.connecting;
  }

  async get(signal: AbortSignal, wait = true): Promise<Browser> {
    if (this.browser?.isConnected()) return this.browser;
    if (!wait || signal.aborted) throw new DeadlineExceeded();
    const aborted = Promise.withResolvers<never>();
    const abort = () => aborted.reject(new DeadlineExceeded());
    signal.addEventListener("abort", abort, { once: true });
    try { return await Promise.race([this.attach(), aborted.promise]); }
    finally { signal.removeEventListener("abort", abort); }
  }
}
