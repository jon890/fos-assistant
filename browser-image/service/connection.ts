import { chromium, type Browser, type ConnectOverCDPTransport } from "playwright-core";
import { ChromiumUnreachable, DeadlineExceeded } from "./operations.ts";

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
  return { ...message, params: { ...message.params, waitForDebuggerOnStart: false } };
}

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
    ws.onmessage = event => transport.onmessage?.(JSON.parse(event.data));
    ws.onclose = () => transport.onclose?.("closed");
    const browser = await chromium.connectOverCDP(transport, { noDefaults: true, timeout: 5000 });
    browser.contexts()[0].on("dialog", () => {});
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

  get(signal: AbortSignal, wait = true): Promise<Browser> {
    if (this.browser?.isConnected()) return Promise.resolve(this.browser);
    if (!wait) return Promise.reject(new DeadlineExceeded());
    this.connecting ??= connect(this.port, signal).then(browser => this.browser = browser)
      .finally(() => { this.connecting = undefined; });
    return this.connecting;
  }
}
