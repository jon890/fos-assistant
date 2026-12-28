// 창 하나에서 세션이 따로인 끼워진 화면을 첫 문서부터 검사한다. 그런 화면이 보내는 문서 요청은 창의 세션에 오지 않는다.
//
// 목록을 물어 하나씩 붙으면 묻는 사이와 누른 뒤에 뜬 화면을 놓친다. 그래서 새 창(opened-window.ts)처럼 자동 붙이기로 멈춘 채 받아 검사를 건
// 뒤에 푼다. 검사는 브라우저가 켜므로 화면이 멈춰 있어도 켜진다. 자동 붙이기의 답은 렌더러를 거쳐 오므로 기다리지 않는다. 이미
// 있던 화면의 사건은 그 뒤에 보낸 명령의 답보다 먼저 온다.
// 연결은 창이 닫힐 때까지 둔다. 끊으면 응답을 기다리던 이동이 어디로 넘어가는지 볼 수 없다. 자동 붙이기도 그대로 두고, 검사하지 않는 동안 새로
// 뜨는 화면은 받는 대로 푼다. 멈추지 않는 형식으로 바꾸면, 그때 렌더러를 옮기던 화면을 Chromium 이 떼어 끝내 열지 않는다(2026-12-28 실측).

import { EventEmitter } from "node:events";
import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession } from "playwright-core";
import { within } from "../page/photo-check.ts";
import type { ScreenCdp } from "../stream/stream-cdp.ts";
import { FollowedFrames, type Judge, KeptFrames } from "./followed-frames.ts";

/** 그 화면에 검사를 건다. 걸지 못하면 던진다. */
type Cover = (own: CDPSession) => Promise<void>;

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
  /** 답한 뒤에도 끝나지 않아 판정을 이어 가는 화면이다. 연결이 끊겨도 탭과 함께 남는다. */
  readonly kept: KeptFrames;
  private readonly cdp: ScreenCdp;
  private readonly frames = new Map<string, Apart>();
  private cover?: Cover;
  private top = "";
  /** 창에 자동 붙이기를 켰는가. */
  private attaching = false;
  private followed?: FollowedFrames;
  /** 아직 답하지 않은 물음이다. 창의 것은 빈 이름에 둔다. */
  private readonly asking = new Map<string, Promise<unknown>>();

  constructor(cdp: ScreenCdp, lost: () => void, kept = new KeptFrames()) {
    this.cdp = cdp;
    this.kept = kept;
    cdp.lost = () => {
      this.frames.clear();
      kept.lost();
      lost();
    };
    cdp.event = (method, params, session) => {
      this.followed?.event(method, params);
      kept.event(method, params, this.top);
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
    if (!this.attaching) {
      this.attaching = true;
      this.attach();
    }
    await this.ready();
  }

  /** 지금 있는 화면에 검사가 모두 걸릴 때까지 기다린다. 그 뒤에 뜨는 화면은 걸릴 때까지 멈춰 있다. 연결이 끊겼으면 던진다. */
  async ready(): Promise<void> {
    await within(this.cdp.send("Target.getTargetInfo"));
    await within(this.settled());
  }

  /** 지금부터 끼워진 화면이 시작하는 이동을 지켜본다. 앞의 것은 끝나지 않은 화면만 이어 간다. */
  follow(judge: Judge, sending: boolean, asks: boolean): FollowedFrames {
    this.keep();
    return (this.followed = new FollowedFrames(this.top, judge, sending, asks));
  }

  /** 지켜보던 누르기를 마친다. 끝나지 않은 화면은 답한 뒤에도 이어서 본다. */
  keep(): void {
    if (this.followed) this.kept.take(this.followed);
    this.followed = undefined;
  }

  /** 사람이 넘겨받았거나 승인받은 단추를 누른다. 지켜보던 화면을 모두 놓아준다. */
  release(): void {
    this.followed = undefined;
    this.kept.release();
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
    for (const frame of this.frames.values()) this.run(frame);
  }

  /** 사라진 화면과 그 안의 화면을 뺀다. 안의 화면이 사라졌다는 사건은 따로 오지 않을 수 있다. */
  private drop(id: string): void {
    this.frames.delete(id);
    this.cdp.forget(id);
    for (const frame of [...this.frames.values()])
      if (frame.parent === id) this.drop(frame.id);
  }

  private attach(session?: string): void {
    void this.cdp
      .send(
        "Target.setAutoAttach",
        {
          autoAttach: true,
          waitForDebuggerOnStart: true,
          flatten: true,
          filter: [{ type: "iframe" }, { exclude: true }],
        },
        session,
      )
      .catch(() => {
        if (!session) this.attaching = false;
      });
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
      this.attach(frame.id);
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
