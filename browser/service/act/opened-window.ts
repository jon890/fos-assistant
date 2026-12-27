// 비서의 보통 누르기가 연 새 창을 첫 요청부터 검사한다(이슈 #2738).
//
// 새 창은 누른 탭과 다른 대상이라 누른 탭에 건 검사가 보지 못한다. 열린 뒤에 주소를 보면 요청은 이미 나갔다.
// 그래서 브라우저 전체의 자동 붙이기로 새 창을 멈춘 채 받아 검사를 건 뒤에 푼다. 누른 탭의 세션에 건 자동 붙이기는 새 창을 잡지
// 못한다(2026-12-26 macOS 와 이미지의 Chromium 실측). 창을 멈춘 채로 두면 window.open 을 부른 탭도 함께 멈춰 누르기가 끝나지
// 않는다. 그래서 창은 바로 풀고 문서 요청을 붙잡아 둔다. 누르기가 성공했고 창이 하나일 때만 요청을 판정해 보낸다.
// 검사를 걸지 못했거나 남기지 않을 창은 요청을 보내지 않은 채로 닫는다. 푼 창은 첫 요청을 붙잡은 뒤에 닫는다. 그 전에 닫으면
// 이미지의 Chromium 은 닫는 사이에 그 요청을 보낸다(2026-12-27 실측).

import type { CDPSession } from "playwright-core";
import { setTimeout as pause } from "node:timers/promises";
import {
  type NavigationGuard,
  fetchGuard,
  type NavigationRequest,
} from "./document-guard.ts";
import { submittableAddress } from "../page/page-address.ts";
import type { ScreenCdp } from "../stream/stream-cdp.ts";

/** 문서가 열리기를 기다리는 상한이다. */
const ARRIVE_MS = 8000;
/** 문서가 옮겨 온 뒤 다 읽히기를 기다리는 상한이다. 느린 그림 하나가 창을 버리게 하지 않는다. */
const LOAD_MS = 3000;
/** 열린 문서가 스스로 옮겨 가는지 지켜보는 시간이다. */
const QUIET_MS = 500;
/** 검사를 거는 명령과, 걸지 못한 창을 닫는 명령의 답을 기다리는 상한이다. */
const GUARD_MS = 2000;
/** 푼 창이 첫 요청을 보내기를 기다리는 상한이다. 빈 창은 요청 없이 남는다. */
const FIRST_MS = 2000;
/** 검사를 끈 뒤 연결을 두는 시간이다. 끄기 직전에 멈춘 요청에 답해야 그 화면이 열린다. */
const LEAVE_MS = 1000;
/** 끊기 전에 멈춘 창을 푸는 상한이다. 답하지 않는 창 하나가 다음 누르기를 붙잡지 않게 한다. */
const FREE_MS = 300;
const TICK_MS = 50;

/** 누르기 하나다. 끝까지 눌렀는지는 나중에 안다. */
export interface Press {
  ok: boolean;
}

/** 창 하나와 그 창에 건 검사다. */
class Child {
  readonly id: string;
  /** 창이 열릴 때의 누르기다. 없으면 누르기가 연 창이 아니다. */
  readonly press?: Press;
  gone = false;
  /** 맨 위 문서의 요청을 거절했다. */
  refused = false;
  /** 마지막으로 열린 맨 위 문서의 주소다. */
  url = "";
  navigated = 0;
  loaded = false;
  /** 맨 위 문서가 마지막으로 움직인 때다. */
  moved = 0;
  guard?: NavigationGuard;
  private readonly send: (method: string, params?: object) => Promise<unknown>;
  private readonly handlers = new Map<string, (event: never) => void>();
  private allowed: (url: string) => boolean = () => false;
  /** 보내도 되는지 정하기 전에 멈춘 문서 요청이다. 정하면 없앤다. */
  private held?: unknown[] = [];
  /** 문서 요청이 한 번이라도 멈췄는가. */
  private seen = false;
  // 양식으로 연 창은 첫 요청이 POST 다. 그 뒤에 문서가 스스로 보내는 양식은 누르기가 보낸 것이 아니라 막는다
  private first = true;
  private readonly written = new Set<string>();
  private starting?: Promise<void>;
  /** 창을 푼 때다. 풀지 않았으면 없다. */
  private ran?: number;

  constructor(
    id: string,
    press: Press | undefined,
    send: (method: string, params?: object) => Promise<unknown>,
  ) {
    this.id = id;
    this.press = press;
    this.send = send;
  }

  /** 검사를 걸고 창을 푼다. 걸지 못하면 풀지 않고 닫는다. */
  start(): Promise<void> {
    return (this.starting ??= this.guardAndRun());
  }

  /** 닫아도 요청이 나가지 않을 때까지 기다린다. 첫 요청이 아직 오지 않았으면 와도 보내지 않고 붙잡는다. */
  async caught(): Promise<void> {
    await this.starting;
    if (!this.seen) this.held = [];
    while (
      this.ran !== undefined &&
      !this.gone &&
      !this.seen &&
      performance.now() - this.ran < FIRST_MS
    )
      await pause(TICK_MS);
  }

  private async guardAndRun(): Promise<void> {
    const session = {
      on: (method: string, handler: (event: never) => void) =>
        void this.handlers.set(method, handler),
      send: this.send,
    } as unknown as CDPSession;
    const guarding = fetchGuard(
      session,
      () => Promise.resolve(() => Promise.resolve(0)),
      (request) => this.allow(request),
      this.id,
    );
    this.guard = await Promise.race([
      guarding.catch(() => undefined),
      pause(GUARD_MS, undefined, { ref: false }),
    ]);
    if (!this.guard) {
      // 답이 없다고 계속 기다리면 이 연결이 끊기지 않아 다음 누르기도 시작하지 못한다
      await Promise.race([
        this.send("Page.close").catch(() => {}),
        pause(GUARD_MS, undefined, { ref: false }),
      ]);
      return;
    }
    // 멈춘 창에서는 렌더러가 답할 명령이 끝나지 않는다. 보낸 차례대로 처리되므로 기다리지 않는다
    this.ran = performance.now();
    void this.send("Page.enable").catch(() => {});
    void this.send("Runtime.runIfWaitingForDebugger").catch(() => {});
  }

  event(method: string, params: Record<string, unknown>): void {
    if (method === "Fetch.requestPaused") {
      this.seen = true;
      if (this.held) return void this.held.push(params);
    }
    if (method === "Page.frameNavigated") {
      const frame = params.frame as { parentId?: string; url: string };
      if (frame.parentId) return;
      this.url = frame.url;
      this.navigated = this.moved = performance.now();
      this.loaded = false;
    } else if (method === "Page.loadEventFired") {
      this.loaded = true;
      this.moved = performance.now();
    } else this.handlers.get(method)?.(params as never);
  }

  /** 붙잡아 둔 요청부터 이 규칙으로 판정해 보낸다. */
  release(allowed: (url: string) => boolean): void {
    this.allowed = allowed;
    const held = this.held ?? [];
    this.held = undefined;
    for (const params of held)
      this.event("Fetch.requestPaused", params as Record<string, unknown>);
  }

  /** 문서가 열렸고 더 옮겨 가지 않는가. */
  get arrived(): boolean {
    const now = performance.now();
    return (
      /^https?:/i.test(this.url) &&
      (this.loaded || now - this.navigated > LOAD_MS) &&
      this.guard?.idle() === true &&
      now - this.moved > QUIET_MS
    );
  }

  /** 누른 탭의 이동과 양식 전송에 쓰는 규칙이다. 결제 주소로는 읽으러도 가지 않는다. */
  private allow(request: NavigationRequest): boolean {
    const { top, method, body, requestId, redirectedRequestId } = request;
    const writing = method === "POST" || body !== undefined;
    const sending = redirectedRequestId
      ? this.written.has(redirectedRequestId)
      : top && this.first;
    if (top) {
      this.first = false;
      this.moved = performance.now();
    }
    const allowed =
      submittableAddress(request.url) &&
      this.allowed(request.url) &&
      (writing ? method === "POST" && sending : method === "GET");
    if (allowed && writing) this.written.add(requestId);
    if (!allowed && top) this.refused = true;
    return allowed;
  }
}

export interface Waiting {
  /** 이 창을 허락하는 주소인가. 던지지 않는다. */
  allowed: (url: string) => boolean;
  /** 사람이 넘겨받았거나, 마감이 왔거나, 닫지 않는 창이 떠서 그만두는가. */
  stopped: () => boolean;
  /** 사람이 넘겨받았는가. 그 뒤에 열린 창은 사람의 것이라 붙잡지 않는다. */
  taken: () => boolean;
  /** 남은 시간(ms)이다. */
  remaining: () => number;
}

export interface Closing {
  /** 창 하나를 닫는다. */
  shut: (tabId: string) => Promise<void>;
  /** 닫힐 창을 목록에서 숨긴다. 돌려준 함수가 되돌린다. */
  hide: (tabId: string) => () => void;
  /** 닫기를 기다려도 되는 시간(ms)이다. */
  remaining: () => number;
}

/**
 * 브라우저 하나의 새 창 감시가 함께 쓰는 자리다. 창마다의 상태는 연결이 바뀌어도 이어진다.
 * running 에도 pressed 에도 없는 창은 멈춰 있을 수 있어 보이는 대로 푼다.
 */
export class WindowLines {
  /** 마지막 연결이다. 끊는 중일 수 있다. */
  last?: Line;
  /** 멈춰 있지 않은 것을 아는 창이다. */
  readonly running = new Set<string>();
  /** 누르기가 연 창이다. 검사를 통과해 남기기 전에는 어느 연결도 풀지 않는다. */
  readonly pressed = new Set<string>();
  /** 마지막 연결이 멈춘 창을 남기지 않고 끊겼는가. 그러면 처음 보는 옛 창도 멈춰 있지 않다. */
  clean = true;
  private turn: Promise<unknown> = Promise.resolve();

  /** 연결을 켜거나 이어 쓰는 일은 한 번에 하나만 한다. 겹치면 덜 켜진 연결을 이어 쓴다. */
  exclusive<T>(work: () => Promise<T>): Promise<T> {
    const result = this.turn.then(work);
    this.turn = result.catch(() => {});
    return result;
  }

  /** 풀어야 하는지 모르는 창인가. */
  unknown(id: string): boolean {
    return !this.running.has(id) && !this.pressed.has(id);
  }

  /** 사라진 창의 상태를 지운다. */
  retain(ids: Set<string>): void {
    for (const set of [this.running, this.pressed])
      for (const id of set) if (!ids.has(id)) set.delete(id);
  }
}

/**
 * 새 창을 멈춘 채 받는 연결 하나다. 앞 누르기가 아직 쓰는 동안 시작한 다음 누르기는 새로 연결하지 않고 이어 쓴다.
 * 연결이 둘이면 한쪽이 다른 쪽의 창을 먼저 풀고, 끊기를 기다렸다 새로 켜면 그 사이에 열린 창을 아무도 받지 않는다.
 */
class Line {
  readonly cdp: ScreenCdp;
  readonly lines: WindowLines;
  /** 세션 번호마다 창 하나다. 앞 누르기의 창도 연결이 끊길 때까지 둔다. */
  readonly children = new Map<string, Child>();
  closed = false;
  /** 끊는 중이면 다 끊긴 때다. 다 끊으면 비운다. */
  ending?: Promise<void>;
  /** 앞 연결이 멈춘 창을 남겼을 수 있는가. */
  private readonly doubtful: boolean;
  /** 지금 누르기의 감시다. 새로 열린 창은 여기로만 간다. */
  private watching?: OpenedWindows;
  private users = 0;

  constructor(cdp: ScreenCdp, lines: WindowLines) {
    this.cdp = cdp;
    this.lines = lines;
    this.doubtful = !lines.clean;
    lines.clean = false;
    lines.last = this;
    cdp.event = (method, params, session) => {
      if (method === "Target.attachedToTarget")
        this.attached(params as unknown as Attached);
      else if (method === "Target.detachedFromTarget") {
        const child = this.children.get(String(params.sessionId));
        if (child) child.gone = true;
      } else if (session) this.children.get(session)?.event(method, params);
    };
    cdp.lost = () => {
      this.closed = true;
      for (const child of this.children.values()) child.gone = true;
    };
  }

  private attached({ sessionId, waitingForDebugger, targetInfo }: Attached) {
    // 끊는 중에 오는 것은 free 가 새로 붙은 창이거나 free 의 목록에 있을 창이다. 풀렸는지는 free 만 적는다
    if (this.closed) return;
    const { targetId } = targetInfo;
    const { lines } = this;
    // 앞 연결이 멈춘 채 두고 끊은 창도 멈추지 않았다고 온다
    if (!waitingForDebugger && !this.doubtful && lines.unknown(targetId))
      lines.running.add(targetId);
    if (!lines.unknown(targetId)) return;
    if (waitingForDebugger && this.watching?.takes(sessionId, targetInfo))
      return;
    // 사람이나 다른 탭이 연 창은 붙잡지 않는다
    void this.run(targetId, sessionId).catch(() => {});
  }

  private async run(targetId: string, sessionId: string): Promise<void> {
    await this.cdp.send("Runtime.runIfWaitingForDebugger", {}, sessionId);
    this.lines.running.add(targetId);
  }

  enter(opened: OpenedWindows): void {
    this.users++;
    this.watching = opened;
  }

  /** 쓰는 누르기가 더 없으면 멈춘 창을 풀고 끊는다. */
  async leave(): Promise<void> {
    if (--this.users > 0) return;
    this.closed = true;
    this.ending = Promise.race([
      this.free().catch(() => {}),
      pause(FREE_MS, undefined, { ref: false }),
    ]).then(() => {
      this.cdp.close();
      this.ending = undefined;
    });
    await this.ending;
  }

  /**
   * 끊는 순간에 만들어지던 창은 멈춘 채 남아 그 창을 연 탭까지 멈춘다. 풀라는 명령을 보냈어도 끊기면 버려진다.
   * 그래서 더 멈추지 않게 끈 뒤, 풀렸는지 모르는 창에 새로 붙어 푼다. 확인 창에 막힌 옛 탭은 답이 없어 건드리지 않는다.
   */
  private async free(): Promise<void> {
    await this.cdp.send("Target.setAutoAttach", {
      autoAttach: false,
      waitForDebuggerOnStart: false,
      flatten: true,
    });
    const { targetInfos } = await this.cdp.send("Target.getTargets");
    const pages = targetInfos
      .filter(({ type }) => type === "page")
      .map(({ targetId }) => targetId);
    this.lines.retain(new Set(pages));
    const freed = await Promise.allSettled(
      pages
        .filter((id) => this.lines.unknown(id))
        .map(async (targetId) => {
          const { sessionId } = await this.cdp.send("Target.attachToTarget", {
            targetId,
            flatten: true,
          });
          await this.run(targetId, sessionId);
        }),
    );
    // 상한을 넘겨 이미 끊었으면 뒤에 온 답으로 새 연결의 상태를 바꾸지 않는다
    if (this.lines.last === this)
      this.lines.clean = freed.every(({ status }) => status === "fulfilled");
  }
}

interface Attached {
  sessionId: string;
  waitingForDebugger: boolean;
  targetInfo: { targetId: string; openerId?: string };
}

export class OpenedWindows {
  private readonly line: Line;
  private readonly cdp: ScreenCdp;
  private readonly family: Set<string>;
  private readonly press: () => Press | undefined;
  private readonly children: Child[] = [];
  private kept?: Child;
  /** 이 감시가 받지 못한 창이다. */
  private readonly missed = new Set<string>();
  private done = false;
  private taken = () => false;

  private constructor(
    line: Line,
    openerId: string,
    press: () => Press | undefined,
  ) {
    this.line = line;
    this.cdp = line.cdp;
    this.family = new Set([openerId]);
    this.press = press;
    line.enter(this);
  }

  /**
   * 누르기 전에 부른다. 켜지 못하면 던지고, 그때는 누르지 않아야 한다.
   *
   * @param connect 브라우저 전체의 새 연결을 준다. 앞 감시의 연결이 남아 있으면 부르지 않는다
   * @param press 지금 하는 쓰기 누르기
   * @param lines 이 브라우저의 감시가 함께 쓰는 자리다
   */
  static watch(
    connect: () => Promise<ScreenCdp>,
    openerId: string,
    press: () => Press | undefined,
    lines: WindowLines,
  ): Promise<OpenedWindows> {
    return lines.exclusive(async () => {
      // 끊는 중인 연결은 멈춘 창을 모두 푼다. 겹치면 이번에 열릴 창을 검사하기 전에 푼다.
      // 기다리는 사이에 끊기를 시작했을 수 있어 다시 본다. 본 뒤 이어 쓸 때까지는 쉬지 않는다
      while (lines.last?.ending) await lines.last.ending;
      const shared = lines.last?.closed === false;
      const line = shared ? lines.last! : new Line(await connect(), lines);
      const opened = new OpenedWindows(line, openerId, press);
      try {
        // 이어 쓰는 연결은 이미 켜져 있다. 살아 있는지만 본다
        const asked = shared
          ? line.cdp.send("Target.getTargets")
          : line.cdp.send("Target.setAutoAttach", {
              autoAttach: true,
              waitForDebuggerOnStart: true,
              flatten: true,
              filter: [{ type: "page" }, { exclude: true }],
            });
        const late = pause(GUARD_MS, "late", { ref: false });
        if ((await Promise.race([asked, late])) === "late")
          throw new Error("no answer");
      } catch (error) {
        opened.done = true;
        void line.leave();
        throw error;
      }
      return opened;
    });
  }

  /** @return 이 누르기가 연 창으로 받았는가. 아니면 부른 쪽이 바로 푼다 */
  takes(
    sessionId: string,
    { targetId, openerId }: Attached["targetInfo"],
  ): boolean {
    if (this.done || this.taken() || !openerId || !this.family.has(openerId))
      return false;
    this.family.add(targetId);
    this.line.lines.pressed.add(targetId);
    const child = new Child(targetId, this.press(), (method, params) =>
      this.cdp.send(method, params as Record<string, unknown>, sessionId),
    );
    this.children.push(child);
    this.line.children.set(sessionId, child);
    void child.start();
    return true;
  }

  /** 지금까지 열린 창의 사건을 모두 받는다. 앞서 난 사건은 이 답보다 먼저 온다. */
  async sync(): Promise<void> {
    await this.cdp.send("Target.getTargets").catch(() => {});
  }

  /** 누르던 탭이 창을 열었는가. */
  get any(): boolean {
    return this.missed.size > 0 || this.children.length > 0;
  }

  /**
   * 누르던 탭이 연 창 가운데 이 감시가 받지 못한 것을 한 번씩만 준다. 감시를 켜는 동안 열려 검사 없이 풀린 창이다.
   * 하나라도 있으면 누르기를 멈추고 어느 창도 남기지 않는다. 닫는 것은 부른 쪽이 한다.
   */
  async strays(ids: string[]): Promise<string[]> {
    const asked = [...ids];
    await this.sync();
    const found = asked.filter(
      (id) =>
        !this.missed.has(id) && !this.children.some((child) => child.id === id),
    );
    for (const id of found) this.missed.add(id);
    return found;
  }

  /**
   * 누르기가 끝난 뒤 부른다. 성공한 누르기가 창 하나만 열었으면 붙잡아 둔 요청을 판정해 보내고 문서가 열리기를 기다린다.
   * 창이 둘 이상이면 어느 것이 원한 창인지 알 수 없어 고르지 않는다.
   *
   * @return 창을 남기는가. 아니면 close 가 닫는다
   */
  async settle({
    allowed,
    stopped,
    taken,
    remaining,
  }: Waiting): Promise<boolean> {
    await this.sync();
    this.taken = taken;
    const [child] = this.children;
    if (this.missed.size || !child?.press?.ok) return false;
    const end = performance.now() + ARRIVE_MS;
    const going = () =>
      this.children.length === 1 &&
      !child.gone &&
      !child.refused &&
      !stopped() &&
      remaining() > 0 &&
      performance.now() < end;
    if (going()) child.release(allowed);
    while (going()) {
      if (child.arrived) {
        if (!submittableAddress(child.url) || !allowed(child.url)) return false;
        this.kept = child;
        await child.guard?.stop();
        this.line.lines.pressed.delete(child.id);
        this.line.lines.running.add(child.id);
        return true;
      }
      await pause(TICK_MS);
    }
    return false;
  }

  /**
   * 남기지 않는 창을 모두 닫고 감시를 끝낸다. 먼저 끊으면 붙잡아 둔 요청이 나가므로 닫은 뒤에 연결을 끊는다.
   * 닫을 창은 부른 때에 정한다. 그 뒤에 열린 창은 건드리지 않는다.
   * 남은 시간이 모자라면 먼저 끝나고 닫기는 뒤에서 마친다. 성공한 누르기를 마감으로 답하지 않게 하려는 것이다.
   */
  async close({ shut, hide, remaining }: Closing): Promise<void> {
    await this.sync();
    this.done = true;
    const closing = Promise.all(
      this.children.map(async (child) => {
        if (child === this.kept || child.gone) return;
        const show = hide(child.id);
        try {
          await child.caught();
          if (!child.gone) await shut(child.id);
        } finally {
          show();
        }
      }),
    ).finally(() => {
      if (this.kept) setTimeout(() => void this.line.leave(), LEAVE_MS).unref();
      else return this.line.leave();
    });
    await Promise.race([
      closing.catch(() => {}),
      pause(Math.max(0, remaining()), undefined, { ref: false }),
    ]);
  }
}
