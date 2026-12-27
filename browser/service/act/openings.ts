// 주소로 연 이동(주소 칸, 새로고침, 뒤로 가기, 로그인 뒤의 다시 열기)이 아직 응답을 기다리는지 지켜보고, 탭을 이어서 써야 할 때 끊는다.
// 응답을 기다리는 이동이 남은 탭은 렌더러가 답할 명령에 답하지 않아 다음 이동과 읽기가 모두 마감으로 끝난다(navigation.ts 의 cutStalled).
//
// 스스로 끊지 않는다. 사람이 느린 사이트를 기다리는 중일 수 있어, 비서나 로그인의 차례가 탭을 쓰려 할 때만 끊는다.
// 양식 제출은 저장이나 결제일 수 있어 끊지 않는다. 앞 화면이 제출의 결과면 새로고침과 뒤로 가기도 양식을 다시 보낸다(2026-12-25 실측).
// 그래서 여기서 연 주소의 GET 요청으로 확인한 이동만 끊고, 확인하지 못했으면 그대로 둔다.

import { setTimeout as pause } from "node:timers/promises";
import { DeadlineExceeded } from "../server/operations.ts";
import type { OpenDialogs } from "./dialogs.ts";
import type { Command, ScreenCdp } from "../stream/stream-cdp.ts";

/** 명령을 보내거나 떠나기 확인 창에 답한 뒤 문서 요청이 나가기를 기다리는 상한이다. 뒤로 가기는 요청 없이 끝나기도 한다. */
const BEGIN_MS = 10_000;

/** 요청에 적히는 모양의 주소다. 받은 주소는 끝의 / 가 없거나 대문자 host, 인코딩하지 않은 한글일 수 있다. */
const requestUrl = (url: string) =>
  (URL.canParse(url) ? new URL(url).href : url).split("#", 1)[0];

interface DocumentRequest {
  requestId: string;
  loaderId: string;
  frameId: string;
  type: string;
  request: { method: string; url: string };
}

/** 떠나기 확인 창을 보고, 끊기 전에 제출을 보고, 끊은 뒤에 알리는 곳이다. */
export type Cutting = Pick<
  OpenDialogs,
  "current" | "watch" | "sending" | "stopped"
>;

/** 주소로 연 이동 하나다. 이동을 지켜보는 연결은 원격 화면이 닫혀도 이동이 끝날 때까지 남는다. */
export class Opening {
  /** 이 이동의 문서 요청이 나간 때다. 떠나기 확인 창에 멈춘 시간은 응답을 기다린 시간이 아니다. */
  started = performance.now();
  /** 이 이동의 문서 요청이 나갔다. 떠나기 확인 창에 멈춘 동안에는 나가지 않는다. */
  readonly began: Promise<void>;
  /** 응답이 왔거나, 실패했거나, 다른 이동에 밀렸다. */
  readonly ended: Promise<void>;
  private readonly begin: () => void;
  private readonly finish: () => void;
  private readonly cdp: ScreenCdp;
  private readonly expected?: string;
  private readonly tabId: string;
  private readonly cutting: Cutting;
  /** 탭이 지금 기다리는 문서 요청이다. */
  private loader?: string;
  private ours = false;
  private over = false;

  /**
   * @param tabId 탭 번호이자 맨 위 프레임 번호다
   * @param expected 요청할 주소다. 다른 연결로 명령을 보내거나 명령의 답이 이동을 기다리지 않을 때 이것으로 내 이동을 알아본다
   */
  constructor(
    cdp: ScreenCdp,
    tabId: string,
    cutting: Cutting,
    expected?: string,
  ) {
    this.cdp = cdp;
    this.tabId = tabId;
    this.cutting = cutting;
    this.expected = expected && requestUrl(expected);
    const began = Promise.withResolvers<void>();
    const ended = Promise.withResolvers<void>();
    this.began = began.promise;
    this.ended = ended.promise;
    this.begin = began.resolve;
    this.finish = ended.resolve;
    cdp.lost = () => this.end();
    cdp.event = (method, params) => {
      if (method === "Network.requestWillBeSent") {
        const event = params as unknown as DocumentRequest;
        if (event.type === "Document" && event.frameId === tabId)
          this.requested(event);
      } else if (
        // 응답이 온 이동은 더 기다리는 것이 아니다. 다른 탭의 창에 막혀 아직 열리지 못했어도 끊지 않는다
        (method === "Network.responseReceived" ||
          method === "Network.loadingFailed") &&
        this.ours &&
        params.requestId === this.loader
      )
        this.end();
    };
  }

  private requested({ loaderId, request }: DocumentRequest) {
    // 리다이렉트는 같은 번호로 다시 온다
    if (loaderId === this.loader) return;
    // 화면이 스스로 시작한 이동이 내 이동을 밀어냈다
    if (this.ours) return this.end();
    this.loader = loaderId;
    this.ours =
      request.method === "GET" &&
      (this.expected === undefined ||
        requestUrl(request.url) === this.expected);
    if (!this.ours) return;
    this.started = performance.now();
    this.begin();
  }

  /** 지켜보는 연결로 명령을 보낸다. */
  get send(): Command {
    return this.cdp.send;
  }

  /** 주소로 연 이동이 틀림없고 아직 응답을 기다리는가. */
  get waiting(): boolean {
    return this.ours && !this.over;
  }

  /**
   * 요청이 BEGIN_MS 안에 나가지 않으면 그만 지켜본다. 떠나기 확인 창이 떠 있는 동안에는 재지 않고, 창에 답한 때부터 다시 잰다.
   */
  limit(): void {
    const start = () =>
      setTimeout(() => {
        if (!this.waiting) this.end();
      }, BEGIN_MS);
    let timer = start();
    let asking = false;
    // 다른 탭의 창과 이동에도 불린다. 이 탭의 창이 뜨거나 없어진 때만 다룬다
    const check = () => {
      if (asking === !!this.cutting.current(this.tabId)) return;
      asking = !asking;
      clearTimeout(timer);
      if (!asking) timer = start();
    };
    const unwatch = this.cutting.watch(check);
    check();
    void Promise.race([this.began, this.ended]).then(() => {
      clearTimeout(timer);
      unwatch();
    });
  }

  /** 그만 지켜본다. 이동은 그대로 둔다. */
  end(): void {
    if (this.over) return;
    this.over = true;
    this.cdp.close();
    this.finish();
  }

  /**
   * 응답을 기다리는 이동이면 끊는다. 브라우저 프로세스가 답하는 명령이라 막힌 탭에서도 끝난다.
   * 앞 화면이 보낸 제출이 함께 끊기면 끊지 않고 계속 지켜본다. 제출의 응답이 온 뒤의 차례가 끊는다.
   * 이 탭에 창이 떠 있어도 끊지 않는다. 떠나기 확인 창에 멈춘 다른 이동까지 취소되어 나가기를 골라도 가지 않는다(2026-12-25 실측).
   */
  async cut(): Promise<void> {
    if (this.waiting) {
      if (this.cutting.current(this.tabId) || this.cutting.sending(this.tabId))
        return;
      await this.send("Page.stopLoading").catch(() => {});
      this.cutting.stopped(this.tabId);
    }
    this.end();
  }
}

/** 탭마다 주소로 연 이동이다. */
export class Openings {
  /**
   * 새 이동의 요청이 나가면 앞 이동은 스스로 끝난다. 그 전에는 함께 둔다. 새 이동을 보내지 않고 그만두거나 떠나기를 취소해도
   * 응답을 기다리는 앞 이동을 다음 차례가 끊을 수 있어야 한다.
   */
  private readonly watched = new Map<string, Set<Opening>>();
  private readonly connect: (tabId: string) => Promise<ScreenCdp>;

  private readonly cutting: Cutting;

  constructor(
    connect: (tabId: string) => Promise<ScreenCdp>,
    cutting: Cutting,
  ) {
    this.connect = connect;
    this.cutting = cutting;
  }

  /** 이동 명령을 보내기 전에 불러 지켜보기 시작한다. */
  async watch(tabId: string, expected?: string): Promise<Opening> {
    const cdp = await this.connect(tabId);
    const opening = new Opening(cdp, tabId, this.cutting, expected);
    const watched = this.watched.get(tabId) ?? new Set();
    this.watched.set(tabId, watched.add(opening));
    void opening.ended.then(() => {
      watched.delete(opening);
      if (!watched.size && this.watched.get(tabId) === watched)
        this.watched.delete(tabId);
    });
    // 막힌 탭에서는 렌더러의 답이 오지 않아 기다리지 않는다. 브라우저 프로세스가 답하는 다음 명령이 끝나면 이미 켜져 있다
    void cdp.send("Network.enable", { maxTotalBufferSize: 0 }).catch(() => {});
    try {
      await cdp.send("Page.getNavigationHistory");
    } catch (error) {
      opening.end();
      throw error;
    }
    return opening;
  }

  /**
   * 사람의 이동을 시작한다. 요청이 나가면 끝난다. 응답까지 기다리면 응답 없는 사이트가 사람의 입력을 끝나지 않은 것으로
   * 남겨, Control Plane 이 비서의 차례를 시작하지 못한다.
   *
   * @param allowed 지켜볼 준비를 마친 때에도 보내도 되는가. 아니면 보내지 않고 false 를 준다
   */
  async open(
    tabId: string,
    method: string,
    params: Record<string, unknown>,
    expected: string | undefined,
    allowed: () => boolean,
  ): Promise<boolean> {
    const opening = await this.watch(tabId, expected);
    if (!allowed()) {
      opening.end();
      return false;
    }
    const answer = opening.send(method, params);
    // Page.navigate 는 이동이 끝나거나 밀려야 답한다. 나머지는 바로 답해 요청이 나가는지 따로 본다
    if (method === "Page.navigate")
      void answer.then(
        () => opening.end(),
        () => opening.end(),
      );
    else opening.limit();
    await Promise.race([answer, opening.began, opening.ended]);
    return true;
  }

  /**
   * 탭을 이어서 쓰기 전에 부른다. 주소로 연 이동이 응답을 기다리고 있으면 잠시 더 기다리고, 그래도 오지 않으면 끊는다.
   *
   * @param patience 더 기다릴 시간(ms)이다. 이동의 요청이 나간 뒤 지난 시간을 받는다
   * @param kept 기다린 뒤에 보아 끊지 않을 까닭이 생겼는가
   * @return 기다리는 이동이 있었는가. 그랬으면 탭의 주소를 다시 읽어야 한다
   */
  async clear(
    tabId: string,
    signal: AbortSignal,
    patience: (elapsed: number) => number = () => 0,
    kept: () => boolean = () => false,
  ): Promise<boolean> {
    const opening = [...(this.watched.get(tabId) ?? [])].find(
      ({ waiting }) => waiting,
    );
    if (!opening) return false;
    const wait = patience(performance.now() - opening.started);
    if (wait > 0) {
      const done = new AbortController();
      await Promise.race([
        opening.ended,
        pause(wait, undefined, {
          signal: AbortSignal.any([signal, done.signal]),
        }).catch(() => {}),
      ]);
      done.abort();
    }
    if (signal.aborted) throw new DeadlineExceeded();
    // 기다리는 사이 사람이 다른 주소를 열었으면 앞 이동은 이미 끝났고, 새 이동은 끊지 않는다
    if (!kept()) await opening.cut();
    return true;
  }
}
