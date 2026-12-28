import WebSocket from "ws";
import { once } from "node:events";
import { STREAM } from "../server/protocol.ts";
import { BLANK } from "../server/operations.ts";
import type { BrowserWindows } from "../server/windows.ts";

type Params = Record<string, unknown>;
type Target = {
  targetId: string;
  type: string;
  title: string;
  url: string;
  openerId?: string;
};
type FrameTree = { frame: { id: string }; childFrames?: FrameTree[] };
type Reply = {
  frameTree?: FrameTree;
  executionContextId?: number;
  targetInfos: Target[];
  entries: { id: number; url: string }[];
  currentIndex: number;
};
/** session 은 끼운 프레임처럼 이 연결에 딸려 붙은 대상의 번호다. */
export type Command = (
  method: string,
  params?: Params,
  session?: string,
) => Promise<Reply>;

export class ScreenCdp {
  private socket: WebSocket;
  private id = 0;
  private pending = new Map<
    number,
    ReturnType<typeof Promise.withResolvers<Reply>> & { sessionId?: string }
  >();
  event: (method: string, params: Params, session?: string) => void = () => {};
  lost: () => void = () => {};
  private constructor(url: string, signal: AbortSignal) {
    const socket = (this.socket = new WebSocket(url, {
      perMessageDeflate: false,
    }));
    const abort = () => this.close();
    signal.addEventListener("abort", abort, { once: true });
    socket.on("error", () => socket.terminate());
    socket.once("close", () => {
      signal.removeEventListener("abort", abort);
      for (const job of this.pending.values())
        job.reject(new Error("disconnected"));
      this.pending.clear();
      this.lost();
    });
    socket.on("message", (bytes) => {
      // 탭 탐색과 확인 창 구독도 이 콜백에서 돈다. 파싱이나 사건 처리 실패는 이 연결에만 가둔다.
      try {
        const { id, method, params, sessionId, error, result } = JSON.parse(
          bytes.toString(),
        );
        if (method) this.event(method, params, sessionId);
        else {
          const job = this.pending.get(id);
          this.pending.delete(id);
          if (error) job?.reject(new Error("cdp"));
          else job?.resolve(result);
        }
      } catch {
        // close 사건이 대기 중인 명령을 거절하고 구독자에게 연결 끊김을 알린다.
        socket.terminate();
      }
    });
  }
  static async connect(url: string, signal: AbortSignal) {
    signal.throwIfAborted();
    const cdp = new ScreenCdp(url, signal);
    try {
      await once(cdp.socket, "open", {
        signal: AbortSignal.any([signal, AbortSignal.timeout(3000)]),
      });
      return cdp;
    } catch (error) {
      cdp.close();
      throw error;
    }
  }
  send: Command = (method, params = {}, sessionId) => {
    if (
      this.socket.readyState !== WebSocket.OPEN ||
      this.pending.size >= STREAM.queue * 2
    )
      return Promise.reject(new Error("unavailable"));
    const job = { ...Promise.withResolvers<Reply>(), sessionId };
    const id = ++this.id;
    this.pending.set(id, job);
    this.socket.send(JSON.stringify({ id, method, params, sessionId }));
    return job.promise;
  };
  /** 사라진 세션에 보낸 명령을 끝낸다. Chromium 은 그 답을 주지 않는다. 두면 쌓여서 다음 명령을 보내지 못한다. */
  forget(sessionId: string) {
    for (const [id, job] of this.pending)
      if (job.sessionId === sessionId) {
        this.pending.delete(id);
        job.reject(new Error("detached"));
      }
  }
  close() {
    this.lost = () => {};
    this.event = () => {};
    if (this.socket.readyState === WebSocket.OPEN) this.socket.close();
    else if (this.socket.readyState === WebSocket.CONNECTING)
      this.socket.terminate();
  }
}

export async function connectBrowser(port: number, signal: AbortSignal) {
  const base = "127.0.0.1:" + port;
  const response = await fetch("http://" + base + "/json/version", {
    signal,
    redirect: "error",
  });
  const endpoint = new URL((await response.json()).webSocketDebuggerUrl);
  if (
    endpoint.origin !== "ws://" + base ||
    !endpoint.pathname.startsWith("/devtools/browser/")
  )
    throw new Error("endpoint");
  return ScreenCdp.connect(endpoint.href, signal);
}

// Playwright 가 확인 창을 기다리는 동안에도 부모 관계를 확인한다. 목록 사이에 생긴 탭은 다음 조회에서 고른다.
export async function currentScreen(
  port: number,
  windows: BrowserWindows,
  signal: AbortSignal,
) {
  const browser = await connectBrowser(port, signal);
  try {
    const pages = await windows.cdp.pages(signal);
    const { targetInfos } = await browser.send("Target.getTargets");
    signal.throwIfAborted();
    const targets = new Map(
      targetInfos
        .filter(
          (t) =>
            t.type === "page" &&
            typeof t.url === "string" &&
            typeof t.title === "string",
        )
        .map((t) => [t.targetId, t]),
    );
    if (pages.some((p) => !targets.has(p.id))) throw new Error("changed");
    const parents = new Map(
      targetInfos
        .filter((t) => t.openerId)
        .map((t) => [t.targetId, t.openerId!]),
    );
    const { currentTabId, tabs } = windows.order.snapshot(
      pages,
      parents,
      windows.hiddenPages(pages),
    );
    if (!currentTabId) {
      if (targets.size !== pages.length) throw new Error("changed");
      await windows.cdp.create(BLANK, signal);
      return null;
    }
    // 다른 탭의 창에 막힌 탭은 그림도 입력도 멈춘다. 그 창에 답할 수 있게 창이 뜬 탭을 보여 준다
    const found = windows.blocked.asking(currentTabId);
    const asking = tabs.some(({ id }) => id === found);
    const tabId = asking ? found! : currentTabId;
    const tab = targets.get(tabId)!;
    const openerTabIds = windows.order.ancestors(tabId);
    return {
      tabId,
      url: tab.url,
      title: tab.title,
      popup: openerTabIds.length > 0,
      openerTabIds,
      asking,
    };
  } finally {
    browser.close();
  }
}
