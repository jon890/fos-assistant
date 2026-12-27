import type { CDPSession } from "playwright-core";
import type { Outcome } from "../act/acts.ts";
import type {
  NavigationGuard,
  NavigationRequest,
} from "../act/document-guard.ts";
import { guardSession } from "../server/connection.ts";
import { allowSite, type SiteRules } from "../server/sites.ts";

/**
 * 결제 확정 단추를 누른 탭에서 나가는 제출을 결과가 정해질 때까지 본다. 서버가 승인한 주소로 내는 제출 한 번(확정 단추가 든 화면의 것)과
 * 그 응답에서 이어지는 GET 리다이렉트만 보내고, 다른 제출은 끊고 센다. 어느 주소가 맞는지는 서버가 정한다.
 * 누르기의 답은 이 감시를 기다리지 않는다.
 */
export class PaymentWatch {
  /** 보내지 않은 결제 요청의 수다. */
  refused = 0;
  private readonly session: CDPSession;
  private readonly rules: SiteRules;
  /** 아직 쓰지 않은 승인한 주소다. */
  private approved?: string;
  private guard?: NavigationGuard;
  /** 방금 보낸 제출이나 리다이렉트의 요청이다. */
  private previous?: string;
  private top?: string;
  /** 확정 단추가 든 화면이다. */
  private own?: string;
  /** 누르는 동안이다. */
  pressing = false;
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
    inside?: string,
  ): Promise<Outcome> {
    const { frameTree } = await this.session.send("Page.getFrameTree");
    this.top = frameTree.frame.id;
    this.own = inside ?? this.top;
    this.guard = guard;
    const watching = guardSession(this.session);
    watching.on("Page.frameNavigated", this.moved);
    // 감시 세션은 렌더러의 답을 기다리지 않는다
    void watching.send("Page.enable").catch(() => {});
    guard.hold((request) => this.matches(request));
    this.pressing = true;
    // 던졌거나 failed 면 눌렸을 수 있어 계속 본다
    let outcome: Outcome = "failed";
    try {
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
    const watching = guardSession(this.session);
    watching.off("Page.frameNavigated", this.moved);
    void watching.send("Page.disable").catch(() => {});
    this.guard?.release();
  }

  readonly allowed = (request: NavigationRequest): boolean => {
    const { method, body, requestId, redirectedRequestId } = request;
    const submits = method !== "GET" || body !== undefined;
    const follows =
      redirectedRequestId !== undefined &&
      redirectedRequestId === this.previous;
    // 끝낸 뒤에도 보낸 제출의 리다이렉트는 같은 규칙으로 본다
    if (this.over && !follows) return true;
    // 결제 요청이 아닌 이동은 누르는 동안에만 막는다. 다음 화면과 다른 조작을 막지 않는다
    if (!submits && !follows) return !this.pressing;
    if (
      follows
        ? submits || !this.reachable(request)
        : redirectedRequestId !== undefined || !this.matches(request)
    ) {
      this.refused++;
      return false;
    }
    if (!follows) this.approved = undefined;
    this.previous = requestId;
    return true;
  };

  private matches(request: NavigationRequest): boolean {
    return (
      request.method === "POST" &&
      request.url === this.approved &&
      this.reachable(request)
    );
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
    ) {
      this.pressing = false;
      this.end();
    }
  };
}

/** 탭마다 하나인 결제 확정 감시다. */
export class PaymentWatches {
  private readonly tabs = new Map<
    string,
    { act: string; watch: PaymentWatch }
  >();

  add(tab: string, act: string, watch: PaymentWatch, open: string[]): void {
    for (const id of this.tabs.keys())
      if (id === tab || !open.includes(id)) this.leave(id, true);
    this.tabs.set(tab, { act, watch });
  }

  /** 다른 조작이 그 탭을 쓴다. 탭을 주지 않으면 모든 탭이다. 보내지 않은 수는 서버가 끝낼 때까지 남긴다. */
  leave(tab?: string, forget = false): void {
    for (const [id, { watch }] of this.tabs)
      if (tab === undefined || id === tab) {
        watch.end();
        if (forget) this.tabs.delete(id);
      }
  }

  /**
   * 서버가 그 결제를 끝냈다. 보내지 않은 결제 요청의 수를 준다. 모르는 번호면 없다.
   * 누르는 동안의 멈춤은 사람이 화면을 넘겨받는 것이라 결제의 끝으로 보지 않는다.
   */
  finish(act: string): number | undefined {
    for (const [id, each] of this.tabs)
      if (each.act === act && !each.watch.pressing) {
        this.leave(id, true);
        return each.watch.refused;
      }
    return undefined;
  }
}
