import type { CDPSession } from "playwright-core";
import { observeForm } from "./payment-form.ts";
import type { ElementCommand, Outcome } from "../act/acts.ts";
import type {
  NavigationGuard,
  NavigationRequest,
} from "../act/document-guard.ts";
import { guardSession } from "../server/connection.ts";
import { allowSite, type SiteRules } from "../server/sites.ts";

/** 다른 조작이 끝난 뒤 그 조작이 시작한 요청이 마저 오기를 기다리는 시간이다. */
const LATE_MS = 1000;

/**
 * 결제 확정 단추를 누른 탭에서 나가는 제출을 결과가 정해질 때까지 본다. 서버가 승인한 양식과 주문의 제출 한 번과
 * 그 응답에서 이어지는 GET 리다이렉트만 보내고, 다른 제출은 끊고 센다. 어느 주소가 맞는지는 서버가 정한다.
 * 누르기의 답은 이 감시를 기다리지 않는다.
 */
export class PaymentWatch {
  /** 보내지 않은 결제 요청의 수다. */
  refused = 0;
  private readonly session: CDPSession;
  private readonly rules: SiteRules;
  /** 한 번 쓴 뒤에도 같은 주소의 재전송을 가려내려고 남긴다. */
  private readonly approved?: string;
  private consumed = false;
  private proof = "";
  private unobserve?: () => void;
  private guard?: NavigationGuard;
  /** 방금 보낸 제출이나 리다이렉트의 요청이다. */
  private previous?: string;
  private top?: string;
  /** 확정 단추가 든 화면이다. */
  private own?: string;
  /** 누르는 동안이다. */
  pressing = false;
  /** 이 탭을 쓰고 있는 다른 조작의 수다. 승인한 주소나 양식의 요청은 이때도 확인한다. */
  yielding = 0;
  private ending = false;
  private over = false;

  constructor(session: CDPSession, rules: SiteRules, approved?: string) {
    this.session = session;
    this.rules = rules;
    this.approved = approved;
  }

  /** inside 는 확정 단추가 든 끼운 화면이다. 최상위 화면의 단추면 없다. */
  async click(
    guard: NavigationGuard,
    work: () => Promise<Outcome>,
    inside: string | undefined,
    source: { command: ElementCommand; form: string } | undefined,
  ): Promise<Outcome> {
    this.pressing = true;
    let outcome: Outcome = "changed";
    try {
      const { frameTree } = await this.session.send("Page.getFrameTree");
      this.top = frameTree.frame.id;
      this.own = inside ?? this.top;
      this.guard = guard;
      const watching = guardSession(this.session);
      if (source) {
        this.unobserve = await observeForm(
          this.session,
          this.own,
          source.command,
          source.form,
          (proof) => {
            this.proof = proof;
          },
        );
        if (!this.unobserve) return "changed";
      }
      watching.on("Page.frameNavigated", this.moved);
      watching.on("Page.frameDetached", this.detached);
      // 감시 세션은 렌더러의 답을 기다리지 않는다
      void watching.send("Page.enable").catch(() => {});
      guard.retain(this);
      // 던졌거나 failed 면 눌렸을 수 있어 계속 본다
      outcome = "failed";
      return (outcome = await work());
    } finally {
      this.pressing = false;
      if (this.ending || (outcome !== "ok" && outcome !== "failed")) this.end();
    }
  }

  /** 감시를 끝낸다. 여러 번 불러도 같다. 누르는 동안이면 누르기가 끝난 뒤에 끝낸다. */
  end(): void {
    this.ending = true;
    if (this.over || this.pressing) return;
    this.over = true;
    this.unobserve?.();
    const watching = guardSession(this.session);
    watching.off("Page.frameNavigated", this.moved);
    watching.off("Page.frameDetached", this.detached);
    void watching.send("Page.disable").catch(() => {});
    this.guard?.release();
  }

  readonly allowed = (request: NavigationRequest): boolean => {
    const { requestId, redirectedRequestId } = request;
    const submits = sends(request);
    const follows =
      redirectedRequestId !== undefined &&
      redirectedRequestId === this.previous;
    // 끝낸 뒤에도 보낸 제출의 리다이렉트는 같은 규칙으로 본다
    if (this.over && !follows) return true;
    // 결제 요청이 아닌 이동은 누르는 동안에만 막는다. 다음 화면과 다른 조작을 막지 않는다
    if (!submits && !follows) return !this.pressing;
    const ours = this.matches(request);
    const proof = this.proof;
    if (submits && !follows && request.frameId === this.own) this.proof = "";
    if (this.yielding && !follows && !ours) return true;
    if (
      follows
        ? submits || !this.reachable(request)
        : redirectedRequestId !== undefined ||
          this.consumed ||
          proof !== "original" ||
          request.method !== "POST" ||
          request.url !== this.approved ||
          !this.reachable(request)
    ) {
      this.refused++;
      return false;
    }
    if (!follows) this.consumed = true;
    this.previous = requestId;
    return true;
  };

  /** 다른 조작의 장치가 켜져 있어도 이 감시가 맡는 요청인가. */
  matches(request: NavigationRequest): boolean {
    return (
      sends(request) &&
      (request.url === this.approved ||
        (request.frameId === this.own &&
          (this.proof === "original" || this.proof === "changed")))
    );
  }

  /** 다른 조작의 장치가 끊은 요청이다. */
  cut(request: NavigationRequest): void {
    if (sends(request)) this.refused++;
  }

  private reachable({ url, frameId }: NavigationRequest): boolean {
    if (frameId !== this.own || !url.startsWith("https://")) return false;
    try {
      allowSite(url, this.rules);
      return true;
    } catch {
      return false;
    }
  }

  /** 다음 화면이 열렸다. */
  private readonly moved = ({
    frame,
  }: {
    frame: { id: string; url: string };
  }) => {
    if (
      (frame.id === this.top || frame.id === this.own) &&
      /^https?:/i.test(frame.url)
    )
      this.arrived();
  };

  /** 다음 화면이 다른 렌더러에서 열리면 이 세션에는 끼운 화면이 바뀌며 떨어져 나갔다고만 온다. */
  private readonly detached = (event: { frameId: string; reason: string }) => {
    if (event.frameId === this.own && event.reason === "swap") this.arrived();
  };

  private arrived(): void {
    this.pressing = false;
    this.end();
  }
}

/** 결제 요청처럼 값을 보내는 요청인가. */
const sends = ({ method, body }: NavigationRequest) =>
  method !== "GET" || body !== undefined;

/** 탭마다 하나인 결제 확정 감시다. */
export class PaymentWatches {
  private readonly tabs = new Map<
    string,
    { act: string; watch: PaymentWatch }
  >();

  add(tab: string, act: string, watch: PaymentWatch, open: string[]): void {
    for (const id of this.tabs.keys())
      if (id === tab || !open.includes(id)) {
        this.leave(id);
        this.tabs.delete(id);
      }
    this.tabs.set(tab, { act, watch });
  }

  /** 사람이 그 탭을 이어받았다. 보내지 않은 수는 서버가 끝낼 때까지 남긴다. */
  leave(tab: string): void {
    this.tabs.get(tab)?.watch.end();
  }

  /** 서버가 시킨 다른 조작이 그 탭을 쓰는 동안 비켜 있다가 이어서 본다. */
  async during<T>(tab: string, work: () => Promise<T>): Promise<T> {
    const watch = this.tabs.get(tab)?.watch;
    if (!watch) return work();
    watch.yielding++;
    try {
      return await work();
    } finally {
      setTimeout(() => watch.yielding--, LATE_MS).unref();
    }
  }

  /**
   * 서버가 그 결제를 끝냈다. 보내지 않은 결제 요청의 수를 준다. 모르는 번호면 없다.
   * 누르는 동안의 멈춤은 사람이 화면을 넘겨받는 것이라 결제의 끝으로 보지 않는다.
   */
  finish(act: string): number | undefined {
    for (const [id, each] of this.tabs)
      if (each.act === act && !each.watch.pressing) {
        each.watch.end();
        this.tabs.delete(id);
        return each.watch.refused;
      }
    return undefined;
  }
}
