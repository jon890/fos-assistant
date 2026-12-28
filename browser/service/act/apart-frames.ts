// 창 하나에서 세션이 따로인 끼워진 화면을 첫 문서부터 검사한다. 그런 화면이 보내는 문서 요청은 창의 세션에 오지 않는다.
//
// 목록을 물어 하나씩 붙으면 묻는 사이와 누른 뒤에 뜬 화면을 놓친다. 그래서 새 창(opened-window.ts)처럼 자동 붙이기로 멈춘 채 받아 검사를 건
// 뒤에 푼다. 검사는 브라우저가 켜므로 화면이 멈춰 있어도 켜진다. 자동 붙이기의 답은 렌더러를 거쳐 오므로 기다리지 않는다. 이미
// 있던 화면의 사건은 그 뒤에 보낸 명령의 답보다 먼저 온다.
// 연결은 창이 닫힐 때까지 둔다. 끊으면 응답을 기다리던 이동이 어디로 넘어가는지 볼 수 없다. 검사하지 않는 동안 창에 새로 뜨는 화면은 멈추지 않고,
// 끼운 화면 안에 뜨는 것은 받는 대로 푼다.

import { EventEmitter } from "node:events";
import type { CDPSession } from "playwright-core";
import { within } from "../page/photo-check.ts";
import type { ScreenCdp } from "../stream/stream-cdp.ts";

/** 그 화면에 검사를 건다. 걸지 못하면 던진다. frameId 는 그 화면의 번호다. */
type Cover = (own: CDPSession, frameId: string) => Promise<void>;

/** 세션이 따로인지와 상관없이 창에서 빠진 화면의 번호를 받는다. */
type Removed = (frameId: string) => void;

/** 세션이 따로인 화면 하나다. */
interface Apart {
  id: string;
  frameId: string;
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
  private removed: Removed = () => {};

  constructor(cdp: ScreenCdp, lost: () => void) {
    this.cdp = cdp;
    cdp.lost = () => {
      this.frames.clear();
      lost();
    };
    void cdp.send("Page.enable").catch(() => {});
    cdp.event = (method, params, session) => {
      // 렌더러만 옮긴 화면(swap)은 그대로 있다
      if (method === "Page.frameDetached" && params.reason === "remove")
        this.removed(String(params.frameId));
      const id = String(params.sessionId);
      if (method === "Target.attachedToTarget") {
        const send = (name: string, more?: object) =>
          cdp.send(name, more as Record<string, unknown>, id);
        const own = Object.assign(new EventEmitter(), { send });
        this.take({
          id,
          frameId: (params.targetInfo as { targetId: string }).targetId,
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
  }

  /** 지금 있는 화면마다 그 화면의 세션이다. */
  get sessions(): CDPSession[] {
    return [...this.frames.values()].map(({ session }) => session);
  }

  /** 지금 있는 화면과 앞으로 뜨는 화면에 모두 검사를 건다. 하나라도 걸지 못하면 던진다. */
  async watch(cover: Cover, removed: Removed): Promise<void> {
    this.cover = cover;
    this.removed = removed;
    for (const frame of this.frames.values()) this.take(frame);
    this.follow(true);
    await this.ready();
  }

  /** 지금 있는 화면에 검사가 모두 걸릴 때까지 기다린다. 그 뒤에 뜨는 화면은 걸릴 때까지 멈춰 있다. 연결이 끊겼으면 던진다. */
  async ready(): Promise<void> {
    await within(this.cdp.send("Target.getTargetInfo"));
    await within(this.settled());
  }

  /** 앞서 난 사건을 모두 받는다. */
  async sync(): Promise<void> {
    await within(this.cdp.send("Target.getTargetInfo")).catch(() => {});
  }

  /** 그 검사를 그만둔다. 멈춰 있는 화면은 푼다. 답을 기다리지 않는다. 다음 검사가 이미 시작했으면 그대로 둔다. */
  rest(cover: Cover): void {
    if (this.cover !== cover) return;
    this.cover = undefined;
    this.follow(false);
    for (const frame of this.frames.values()) this.run(frame);
  }

  /** 사라진 화면과 그 안의 화면을 뺀다. 안의 화면이 사라졌다는 사건은 따로 오지 않을 수 있다. */
  private drop(id: string): void {
    this.frames.delete(id);
    this.cdp.forget(id);
    for (const frame of [...this.frames.values()])
      if (frame.parent === id) this.drop(frame.id);
  }

  private follow(wait: boolean, session?: string): void {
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
      this.follow(true, frame.id);
      void frame.session.send("Page.enable").catch(() => {});
    }
    this.frames.set(frame.id, frame);
    if (!cover) return this.run(frame);
    frame.covering = cover(frame.session, frame.frameId).then(() =>
      this.run(frame),
    );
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
