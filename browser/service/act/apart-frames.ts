// 창 하나에서 세션이 따로인 끼워진 화면을 첫 문서부터 검사한다. 그런 화면이 보내는 문서 요청은 창의 세션에 오지 않는다.
//
// 목록을 물어 하나씩 붙으면 묻는 사이와 누른 뒤에 뜬 화면을 놓친다. 그래서 새 창(opened-window.ts)처럼 자동 붙이기로 멈춘 채 받아 검사를 건
// 뒤에 푼다. 검사는 브라우저가 켜므로 화면이 멈춰 있어도 켜진다. 자동 붙이기의 답은 렌더러를 거쳐 오므로 기다리지 않는다. 이미
// 있던 화면의 사건은 그 뒤에 보낸 명령의 답보다 먼저 온다.
// 연결은 창이 닫힐 때까지 둔다. 끊으면 응답을 기다리던 이동이 어디로 넘어가는지 볼 수 없다. 검사하지 않는 동안 창에 새로 뜨는 화면은 멈추지 않고,
// 끼운 화면 안에 뜨는 것은 받는 대로 푼다.

import { EventEmitter } from "node:events";
import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession } from "playwright-core";
import { within } from "../page/photo-check.ts";
import type { ScreenCdp } from "../stream/stream-cdp.ts";

/** 그 화면에 검사를 건다. 걸지 못하면 던진다. */
type Cover = (own: CDPSession) => Promise<void>;

/** 끝나기를 기다리는 요청의 종류다. 문서는 이동으로 따로 보고, 계속 열어 두는 연결과 그림은 기다리지 않는다. */
export const ASKED = ["XHR", "Fetch", "Script"];

/** 누르기가 옮긴 화면 하나다. */
interface Followed {
  /** 볼 것이 있는 문서인가. 빈 화면은 기다리지 않는다. */
  counts: boolean;
  loading: boolean;
  /** 끝나지 않은 요청이다. */
  busy: Set<string>;
  /** 마지막으로 움직인 때다. */
  at: number;
}

/**
 * 누르기 하나가 띄우거나 옮긴 끼워진 화면이다. 다 뜬 문서도 스스로 다시 옮겨 갈 수 있어 화면마다 조용해질 때까지 지켜본다.
 * 렌더러가 어디든 이동은 Page.frameRequestedNavigation 으로 시작해, 내려받기나 끊긴 이동도 Page.frameStoppedLoading 으로
 * 끝난다(2026-12-28 실측).
 */
export class FollowedFrames {
  private readonly top: string;
  private readonly frames = new Map<string, Followed>();
  private open = true;
  private left = false;

  constructor(top: string) {
    this.top = top;
  }

  /** 화면을 더 받지 않는다. 화면이 스스로 띄우는 광고까지 기다리지 않게 한다. 지켜보는 화면이 끼운 화면은 받는다. */
  close(): void {
    this.open = false;
  }

  /** 아직 뜨거나 요청을 기다리거나 quiet(ms) 안에 움직인 화면이 있는가. 최상위 문서가 옮겨 갔으면 거짓이다. */
  moving(quiet: number): boolean {
    const since = performance.now() - quiet;
    return (
      !this.left &&
      [...this.frames.values()].some(
        ({ loading, busy, at }) => loading || busy.size > 0 || at > since,
      )
    );
  }

  event(method: string, params: Record<string, unknown>): void {
    const id = String(params.frameId);
    const request = String(params.requestId);
    switch (method) {
      case "Page.frameAttached":
        if (this.frames.has(String(params.parentFrameId))) this.add(id);
        break;
      case "Page.frameRequestedNavigation": {
        const frame = params.disposition === "currentTab" && this.frame(id);
        if (!frame) break;
        frame.counts = params.url !== "about:blank";
        if (frame.counts) frame.at = performance.now();
        break;
      }
      case "Page.frameStartedLoading": {
        const frame = this.frame(id);
        if (frame) frame.loading = frame.counts;
        break;
      }
      case "Page.frameStoppedLoading": {
        const frame = this.frames.get(id);
        if (!frame?.loading) break;
        frame.loading = false;
        frame.at = performance.now();
        break;
      }
      case "Page.frameNavigated": {
        const { id: moved } = params.frame as { id: string };
        if (moved === this.top) this.left = true;
        // 앞 문서의 요청은 끝을 알려 오지 않을 수 있다
        this.frames.get(moved)?.busy.clear();
        break;
      }
      case "Page.frameDetached":
        // 렌더러만 옮긴 화면(swap)은 그대로 있다
        if (params.reason === "remove") this.frames.delete(id);
        break;
      case "Network.requestWillBeSent":
        if (ASKED.includes(String(params.type)))
          this.frames.get(id)?.busy.add(request);
        break;
      case "Network.loadingFinished":
      case "Network.loadingFailed":
        for (const frame of this.frames.values())
          if (frame.busy.delete(request)) frame.at = performance.now();
    }
  }

  private frame(id: string): Followed | undefined {
    return (
      this.frames.get(id) ??
      (this.open && id !== this.top ? this.add(id) : undefined)
    );
  }

  private add(id: string): Followed {
    const frame = {
      counts: true,
      loading: false,
      busy: new Set<string>(),
      at: -Infinity,
    };
    this.frames.set(id, frame);
    return frame;
  }
}

/** 세션이 따로인 화면 하나다. */
interface Apart {
  id: string;
  /** 이 화면을 끼운 화면의 세션이다. 창이 바로 끼웠으면 없다. */
  parent?: string;
  session: CDPSession;
  waiting: boolean;
  /** 지금 검사를 거는 일이다. 걸지 못하면 실패한다. */
  covering?: Promise<unknown>;
}

export class ApartFrames {
  private readonly cdp: ScreenCdp;
  private readonly frames = new Map<string, Apart>();
  private cover?: Cover;
  private top = "";
  private followed?: FollowedFrames;
  /** 아직 답하지 않은 물음이다. 창의 것은 빈 이름에 둔다. */
  private readonly asking = new Map<string, Promise<unknown>>();

  constructor(cdp: ScreenCdp, lost: () => void) {
    this.cdp = cdp;
    cdp.lost = () => {
      this.frames.clear();
      lost();
    };
    cdp.event = (method, params, session) => {
      this.followed?.event(method, params);
      const id = String(params.sessionId);
      if (method === "Target.attachedToTarget") {
        const send = (name: string, more?: object) =>
          cdp.send(name, more as Record<string, unknown>, id);
        const own = Object.assign(new EventEmitter(), { send });
        this.take({
          id,
          parent: session,
          session: own as unknown as CDPSession,
          waiting: params.waitingForDebugger === true,
        });
      } else if (method === "Target.detachedFromTarget") this.drop(id);
      else if (session)
        (this.frames.get(session)?.session as unknown as EventEmitter)?.emit(
          method,
          params,
        );
    };
    this.listen();
  }

  /** 이동과 요청의 사건을 켠다. 켠 채로 둔다. 렌더러가 답해야 켜지므로 답을 기다리지 않는다. */
  private listen(session?: string): void {
    void this.cdp.send("Page.enable", {}, session).catch(() => {});
    const none = { maxTotalBufferSize: 0, maxPostDataSize: 0 };
    void this.cdp.send("Network.enable", none, session).catch(() => {});
  }

  /** 지금 있는 화면마다 그 화면의 세션이다. */
  get sessions(): CDPSession[] {
    return [...this.frames.values()].map(({ session }) => session);
  }

  /** 지금 있는 화면과 앞으로 뜨는 화면에 모두 검사를 건다. 하나라도 걸지 못하면 던진다. */
  async watch(cover: Cover, top: string): Promise<void> {
    this.cover = cover;
    this.top = top;
    for (const frame of this.frames.values()) this.take(frame);
    this.attach(true);
    await this.ready();
  }

  /** 지금 있는 화면에 검사가 모두 걸릴 때까지 기다린다. 그 뒤에 뜨는 화면은 걸릴 때까지 멈춰 있다. 연결이 끊겼으면 던진다. */
  async ready(): Promise<void> {
    await within(this.cdp.send("Target.getTargetInfo"));
    await within(this.settled());
  }

  /** 지금부터 끼워진 화면이 시작하는 이동을 지켜본다. 앞의 것은 그만둔다. */
  follow(): FollowedFrames {
    return (this.followed = new FollowedFrames(this.top));
  }

  /**
   * 창과 끼워진 화면의 렌더러가 답할 때까지 ms 안에서 기다린다. 렌더러는 이동이나 요청을 시작한다는 사건을 이 답보다 먼저 보낸다.
   * 앞서 물은 것에 아직 답하지 않은 끼워진 화면은 멈춘 것으로 보고 뺀다. 다시 묻지도 않는다. 물음이 쌓이면 연결이 다음 명령을 받지 않는다.
   */
  async answers(ms: number): Promise<void> {
    const asked = ["", ...this.frames.keys()]
      .filter((id) => id === "" || !this.asking.has(id))
      .map((id) => this.ask(id));
    await Promise.race([
      Promise.all(asked),
      pause(Math.max(0, ms), undefined, { ref: false }),
    ]);
  }

  private ask(id: string): Promise<unknown> {
    let asking = this.asking.get(id);
    if (!asking) {
      asking = this.cdp
        .send("Page.getFrameTree", {}, id || undefined)
        .catch(() => {})
        .finally(() => this.asking.delete(id));
      this.asking.set(id, asking);
    }
    return asking;
  }

  /** 그 검사를 그만둔다. 멈춰 있는 화면은 푼다. 답을 기다리지 않는다. 다음 검사가 이미 시작했으면 그대로 둔다. */
  rest(cover: Cover): void {
    if (this.cover !== cover) return;
    this.cover = undefined;
    this.attach(false);
    for (const frame of this.frames.values()) this.run(frame);
  }

  /** 사라진 화면과 그 안의 화면을 뺀다. 안의 화면이 사라졌다는 사건은 따로 오지 않을 수 있다. */
  private drop(id: string): void {
    this.frames.delete(id);
    this.cdp.forget(id);
    for (const frame of [...this.frames.values()])
      if (frame.parent === id) this.drop(frame.id);
  }

  private attach(wait: boolean, session?: string): void {
    void this.cdp
      .send(
        "Target.setAutoAttach",
        {
          autoAttach: true,
          waitForDebuggerOnStart: wait,
          flatten: true,
          filter: [{ type: "iframe" }, { exclude: true }],
        },
        session,
      )
      .catch(() => {});
  }

  private run(frame: Apart): void {
    if (!frame.waiting) return;
    frame.waiting = false;
    void frame.session.send("Runtime.runIfWaitingForDebugger").catch(() => {});
  }

  private take(frame: Apart): void {
    const { cover } = this;
    // 화면마다 한 번만 켠다. 멈춘 화면은 답하지 않아 되풀이하면 답 없는 명령이 연결의 상한까지 쌓인다
    if (!this.frames.has(frame.id)) {
      this.attach(true, frame.id);
      this.listen(frame.id);
    }
    this.frames.set(frame.id, frame);
    if (!cover) return this.run(frame);
    frame.covering = cover(frame.session).then(() => this.run(frame));
    frame.covering.catch(() => {});
  }

  /** 끼운 화면에 붙어야 그 안의 화면이 온다. 안까지 차례로 기다린다. 그 사이 사라진 화면은 건너뛴다. */
  private async settled(parent?: string): Promise<void> {
    await Promise.all(
      [...this.frames.values()]
        .filter((frame) => frame.parent === parent)
        .map(async (frame) => {
          try {
            await frame.covering;
          } catch (error) {
            // 사라졌다는 사건은 이 답보다 먼저 온다
            await this.cdp.send("Target.getTargetInfo");
            if (this.frames.has(frame.id)) throw error;
            return;
          }
          await this.settled(frame.id);
        }),
    );
  }
}
