// 누르기가 띄우거나 옮긴 끼워진 화면이 다 떴는지 지켜보고, 답한 뒤에도 끝나지 않은 화면의 판정을 이어 가는 장치다.
//
// 렌더러가 어디든 이동은 Page.frameRequestedNavigation 으로 시작해, 내려받기나 끊긴 이동도 Page.frameStoppedLoading 으로
// 끝난다(2026-12-28 실측).

import { submittableAddress } from "../page/page-address.ts";
import type { NavigationRequest } from "./document-guard.ts";

/** 끝나기를 기다리는 요청의 종류다. 문서는 이동으로 따로 보고, 계속 열어 두는 연결과 그림은 기다리지 않는다. */
export const ASKED = ["XHR", "Fetch", "Script"];
/** 화면이 잠잠하다고 보는 시간이다. */
const QUIET_MS = 300;
/** 답한 뒤에도 끝나지 않은 화면을 지켜보는 상한이다. 그 뒤로는 풀지 않고 그 화면이 스스로 보내는 전송을 막아 둔다. */
const KEEP_MS = 30_000;
const TICK_MS = 50;

/** 누르기의 판정이다. sending 은 그 화면이 스스로 시작하는 전송을 보내도 되는가다. */
export type Judge = (request: NavigationRequest, sending: boolean) => boolean;

/** 화면 하나다. */
interface Followed {
  /** 누르기가 띄우거나 옮긴 화면인가. 거짓이면 있던 화면이 요청만 보냈다. */
  own: boolean;
  /** 볼 것이 있는 문서인가. 빈 화면은 기다리지 않는다. */
  counts: boolean;
  loading: boolean;
  /** 끝나지 않은 요청이다. */
  busy: Set<string>;
  /** 마지막으로 움직인 때다. */
  at: number;
  judge: Judge;
  sending: boolean;
  /** 답한 뒤에 지켜보는 상한이다. */
  until: number;
  /** 상한을 넘겨 전송을 막아 둔 화면인가. */
  sealed: boolean;
}

/** 아직 뜨거나 요청을 기다리거나 막 움직인 화면인가. */
const pending = ({ own, loading, busy, at }: Followed) =>
  loading || busy.size > 0 || (own && at > performance.now() - QUIET_MS);

/** 누르기 하나가 띄우거나 옮긴 끼워진 화면이다. 다 뜬 문서도 스스로 다시 옮겨 갈 수 있어 화면마다 조용해질 때까지 지켜본다. */
export class FollowedFrames {
  readonly frames = new Map<string, Followed>();
  /** 최상위 문서가 옮겨 갔는가. */
  left = false;
  private readonly top: string;
  private readonly judge: Judge;
  private readonly sending: boolean;
  private readonly asks: boolean;
  private open = true;

  /** @param asks 있던 화면이 보내는 요청도 적는가. 기다리지는 않고, 답할 때까지 끝나지 않으면 이어서 지켜본다 */
  constructor(top: string, judge: Judge, sending: boolean, asks: boolean) {
    this.top = top;
    this.judge = judge;
    this.sending = sending;
    this.asks = asks;
  }

  /** 화면을 더 받지 않는다. 화면이 스스로 띄우는 광고까지 기다리지 않게 한다. 지켜보는 화면이 끼운 화면은 받는다. */
  close(): void {
    this.open = false;
  }

  /** 띄우거나 옮긴 화면 가운데 끝나지 않은 것이 있는가. 최상위 문서가 옮겨 갔으면 거짓이다. */
  get moving(): boolean {
    return (
      !this.left &&
      [...this.frames.values()].some((frame) => frame.own && pending(frame))
    );
  }

  event(method: string, params: Record<string, unknown>): void {
    const id = String(params.frameId);
    if (track(this.frames, method, params)) return;
    if (method === "Page.frameNavigated")
      this.left ||= (params.frame as { id: string }).id === this.top;
    if (!this.open || id === this.top || this.frames.has(id)) return;
    const asking =
      this.asks &&
      method === "Network.requestWillBeSent" &&
      ASKED.includes(String(params.type));
    const moving =
      method === "Page.frameStartedLoading" ||
      (method === "Page.frameRequestedNavigation" &&
        params.disposition === "currentTab");
    if (!asking && !moving) return;
    const { judge, sending } = this;
    this.frames.set(id, frameOf({ own: moving, judge, sending }));
    track(this.frames, method, params);
  }
}

const frameOf = (
  from: Pick<Followed, "own" | "judge" | "sending"> & Partial<Followed>,
): Followed => ({
  until: Infinity,
  sealed: false,
  ...from,
  counts: true,
  loading: false,
  busy: new Set(),
  at: -Infinity,
});

/** 지켜보는 화면의 사건이면 적고 참을 준다. */
function track(
  frames: Map<string, Followed>,
  method: string,
  params: Record<string, unknown>,
): boolean {
  const now = performance.now();
  const id = String(params.frameId);
  const request = String(params.requestId);
  if (method === "Page.frameAttached") {
    const parent = frames.get(String(params.parentFrameId));
    if (parent) frames.set(id, frameOf({ ...parent, own: true }));
    return parent !== undefined;
  }
  if (method === "Page.frameNavigated") {
    // 앞 문서의 요청은 끝을 알려 오지 않을 수 있다
    const moved = frames.get((params.frame as { id: string }).id);
    moved?.busy.clear();
    return moved !== undefined;
  }
  if (/^Network\.loadingF/.test(method)) {
    for (const frame of frames.values())
      if (frame.busy.delete(request)) frame.at = now;
    return true;
  }
  const frame = frames.get(id);
  if (!frame) return false;
  switch (method) {
    case "Page.frameRequestedNavigation":
      if (params.disposition !== "currentTab") break;
      frame.counts = params.url !== "about:blank";
      if (!frame.counts) break;
      frame.own = true;
      frame.at = now;
      break;
    case "Page.frameStartedLoading":
      frame.loading = frame.counts;
      frame.own ||= frame.counts;
      break;
    case "Page.frameStoppedLoading":
      if (!frame.loading) break;
      frame.loading = false;
      frame.at = now;
      break;
    case "Page.frameDetached":
      // 렌더러만 옮긴 화면(swap)은 그대로 있다
      if (params.reason === "remove") frames.delete(id);
      break;
    case "Network.requestWillBeSent":
      if (ASKED.includes(String(params.type))) frame.busy.add(request);
  }
  return true;
}

/**
 * 탭 하나에서, 누르기에 답할 때까지 끝나지 않은 끼워진 화면이다. 그 화면의 문서 요청만 누르기와 같은 판정으로 계속 본다.
 * 다 뜨고 조용해지거나, 사라지거나, 최상위 문서가 옮겨 가거나, 다음 조작이나 사람이 넘겨받으면 끝난다.
 * 상한이 지나면 풀지 않고 그 화면이 스스로 보내는 전송을 막은 채로 둔다.
 * 지켜보는 화면이 있는 동안 그 탭의 다른 화면은 결제 주소로 보내는 전송만 막는다.
 */
export class KeptFrames {
  /** 지켜볼 화면이 없어졌다. */
  ended = (): void => {};
  /** 다음 조작이나 사람이 화면을 다루기 시작했다. */
  renewed = (): void => {};
  private readonly frames = new Map<string, Followed>();
  private readonly keep: number;
  /** 승인받은 단추를 눌렀다. 그 전송이 어느 화면으로 가든 막지 않는다. 다음 쓰기의 누르기가 끝나면 다시 본다. */
  private approved = false;
  private timer?: NodeJS.Timeout;

  constructor(keep = KEEP_MS) {
    this.keep = keep;
  }

  get active(): boolean {
    return this.frames.size > 0;
  }

  /** 아직 뜨거나 할 일이 남은 화면이 있는가. 상한이 지나 막아 둔 화면은 세지 않는다. */
  get loading(): boolean {
    return [...this.frames.values()].some((frame) => !frame.sealed);
  }

  /** 그 판정으로 누른 조작이 남긴 화면 가운데 아직 끝나지 않은 것이 있는가. */
  left(judge: Judge): boolean {
    return [...this.frames.values()].some(
      (frame) => !frame.sealed && frame.judge === judge,
    );
  }

  holds(frameId: string | undefined): boolean {
    return frameId !== undefined && this.frames.has(frameId);
  }

  /** 그 화면이 보내는 요청의 판정이다. 풀린 화면이면 참이다. */
  allows(request: NavigationRequest): boolean {
    const frame = this.frames.get(String(request.frameId));
    return !frame || frame.judge(request, frame.sending);
  }

  /**
   * 지켜보지 않는 화면이 보내는 요청의 판정이다. 결제 주소로 보내는 전송만 막는다.
   *
   * @param late 누르기의 장치를 끈 직후인가. 끄기 전에 시작했을 수 있어 일반 쓰기와 같은 판정도 함께 받는다
   */
  elsewhere(request: NavigationRequest, late: boolean): boolean {
    if (this.approved) return true;
    const sends = request.method === "POST" || request.body !== undefined;
    return (
      (!sends || submittableAddress(request.url)) &&
      (!late ||
        [...this.frames.values()].every(({ judge }) => judge(request, true)))
    );
  }

  /** 승인받은 단추를 누른다. 그 단추가 든 화면은 놓아주고 다른 화면은 이어서 본다. */
  approve(frameId?: string): void {
    if (!this.active) return;
    this.approved = true;
    if (frameId === undefined) this.renew();
    else this.release(frameId);
  }

  /** 끝나지 않은 화면을 이어받는다. 이번 누르기가 옮겨 다 뜬 화면은 앞서 지켜보던 것도 끝낸다. */
  take(followed: FollowedFrames): void {
    this.approved = false;
    if (followed.left) return;
    const until = performance.now() + this.keep;
    for (const [id, frame] of followed.frames)
      if (pending(frame))
        this.frames.set(id, { ...frame, own: true, until, sealed: false });
      else if (frame.own) this.frames.delete(id);
    this.check();
  }

  /** 화면 하나나 모두를 놓아준다. 승인받은 조작과 사람은 이 판정을 받지 않는다. */
  release(frameId?: string): void {
    if (!this.active) return;
    this.renewed();
    if (frameId === undefined) this.frames.clear();
    else this.frames.delete(frameId);
    this.check();
  }

  /** 다음 쓰기가 화면을 새로 다룬다. 막아 둔 화면은 상한을 다시 세고, 그 사이 다 떴으면 끝낸다. */
  renew(frameId?: string): void {
    if (!this.active) return;
    this.renewed();
    const until = performance.now() + this.keep;
    for (const [id, frame] of this.frames)
      if (frame.sealed && (frameId === undefined || id === frameId))
        Object.assign(frame, { until, sealed: false, sending: true });
    this.check();
  }

  /** 사건을 더 받지 못한다. 끝났는지 알 수 없으므로 막아 둔다. */
  lost(): void {
    for (const frame of this.frames.values()) seal(frame);
    this.check();
  }

  event(method: string, params: Record<string, unknown>, top: string): void {
    if (!this.active) return;
    track(this.frames, method, params);
    if (
      method === "Page.frameNavigated" &&
      (params.frame as { id: string }).id === top
    )
      this.frames.clear();
    this.check();
  }

  private check(): void {
    clearTimeout(this.timer);
    const now = performance.now();
    const open = [...this.frames].filter(([, frame]) => !frame.sealed);
    const moving = open.some(([, frame]) => pending(frame));
    for (const [id, frame] of open)
      if (!moving || (frame.until <= now && !pending(frame)))
        this.frames.delete(id);
      else if (frame.until <= now) seal(frame);
    if (this.loading)
      this.timer = setTimeout(() => this.check(), TICK_MS).unref();
    if (!this.active) this.ended();
  }
}

const seal = (frame: Followed) =>
  Object.assign(frame, { sealed: true, sending: false });
