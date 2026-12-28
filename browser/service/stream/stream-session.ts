import {
  STREAM,
  type ScreenInput,
  type ScreenRequest,
  type ScreenEvent,
} from "../server/protocol.ts";
import { currentScreen, ScreenCdp } from "./stream-cdp.ts";
import { TabInputs } from "./stream-input.ts";
import type { BrowserWindows } from "../server/windows.ts";
import { watchDialogs } from "../act/dialogs.ts";

/** 화면을 조작하는 입력인가. 보기만 하는 것은 뺀다. */
const handled = (input: ScreenInput) =>
  !["resize", "wheel", "scroll"].includes(input.type) &&
  !(input.type === "mouse" && input.action === "move");

export class ScreenSession {
  private readonly life = new AbortController();
  private readonly port: number;
  private readonly windows: BrowserWindows;
  private readonly emit: (event: ScreenEvent) => void;
  private readonly fail: () => void;
  private revision = 0;
  private generation = 0;
  private tab?: {
    id: string;
    cdp: ScreenCdp;
    inputs: TabInputs;
    dialogs: ReturnType<typeof watchDialogs>;
    start?: () => void;
    /** 막힌 지금 탭 대신 보여 주는, 창이 뜬 탭인가. 창의 답만 받는다. */
    asking: boolean;
  };
  private sizes: { last?: { width: number; height: number } } = {};
  private timer?: NodeJS.Timeout;
  private polling = false;
  private again = false;
  private retries = 0;
  private pending = 0;
  private lastSeq = -1;
  private readonly unwatch: () => void;

  constructor(
    port: number,
    windows: BrowserWindows,
    emit: (event: ScreenEvent) => void,
    fail: () => void,
  ) {
    this.port = port;
    this.windows = windows;
    this.emit = emit;
    this.fail = fail;
    // 막히거나 풀리면 다음 조회를 기다리지 않고 보여 줄 탭을 다시 고른다
    this.unwatch = windows.blocked.watch(() => this.refresh());
  }
  receive(m: Exclude<ScreenRequest, { type: "close" | "nextFrame" }>) {
    if (m.type === "tabs" || m.type === "open") {
      this.revision++;
      this.refresh();
      return;
    }
    const tab = this.tab;
    const current = tab && m.generation === this.generation;
    if (m.type === "claim") {
      if (current)
        void tab.inputs.claim(m.claimed).then(
          () => {
            if (this.tab !== tab) return;
            tab.start?.();
            tab.start = undefined;
          },
          () => {
            if (this.tab === tab) this.fail();
          },
        );
      return;
    }
    if (m.seq <= this.lastSeq || this.pending >= STREAM.queue)
      return this.fail();
    this.lastSeq = m.seq;
    // 창이 뜬 탭을 대신 보여 주는 동안의 크기는 돌아간 탭에 쓰려고 적어만 둔다. 웹은 크기가 다시 바뀔 때만 보낸다
    if (current && tab.asking && m.input.type === "resize")
      this.sizes.last = { width: m.input.width, height: m.input.height };
    // 열린 확인 창이 크기 적용을 막을 수 있어 그 창에는 먼저 답할 수 있게 한다.
    // 창이 뜬 탭을 대신 보여 주는 동안에는 창의 답만 받는다. 지금 탭으로 돌아가기 전에 친 글이 이 탭에 들어가지 않게 한다
    if (!current || ((tab.start || tab.asking) && m.input.type !== "dialog"))
      return this.emit({ type: "ack", seq: m.seq, result: "discarded" });
    this.pending++;
    // 사람이 화면을 다루기 시작했다. 비서의 누르기가 남긴 판정으로 사람이 보내는 것을 막지 않는다
    if (handled(m.input)) this.windows.kept(tab.id).release();
    void tab.inputs
      .run(m.input)
      .catch(() => "failed" as const)
      .then((result) => {
        this.pending--;
        this.emit({ type: "ack", seq: m.seq, result });
      });
  }
  close() {
    if (this.life.signal.aborted) return;
    clearTimeout(this.timer);
    this.unwatch();
    this.detach();
    this.life.abort();
  }
  private detach() {
    const tab = this.tab;
    this.tab = undefined;
    if (!tab) return;
    tab.inputs.close();
    tab.dialogs.close();
    void tab.cdp.send("Page.stopScreencast").catch(() => {});
    tab.cdp.close();
  }
  private refresh() {
    if (this.life.signal.aborted) return;
    if (this.polling) {
      this.again = true;
      return;
    }
    clearTimeout(this.timer);
    this.polling = true;
    void this.poll()
      .catch(() => {
        if (!this.life.signal.aborted && ++this.retries > STREAM.retries)
          this.fail();
      })
      .finally(() => {
        this.polling = false;
        if (this.life.signal.aborted) return;
        this.timer = setTimeout(
          () => this.refresh(),
          this.again ? 0 : STREAM.pollMs,
        );
        this.again = false;
      });
  }
  private async poll() {
    const revision = this.revision;
    const signal = AbortSignal.any([
      this.life.signal,
      AbortSignal.timeout(4000),
    ]);
    const screen = await currentScreen(this.port, this.windows, signal);
    if (this.life.signal.aborted || this.revision !== revision) return;
    if (!screen) {
      this.detach();
      this.again = true;
      return;
    }
    const { asking, ...info } = screen;
    if (this.tab?.id === info.tabId) {
      this.tab.asking = asking;
      // 창이 뜬 탭에는 창의 답만 보낸다. 창이 닫히면 다음 조회에서 건다
      if (!asking) void this.tab.inputs.watch();
      this.emit({ type: "screen", generation: this.generation, ...info });
      return;
    }
    this.detach();
    const cdp = await ScreenCdp.connect(
      "ws://127.0.0.1:" + this.port + "/devtools/page/" + info.tabId,
      this.life.signal,
    );
    if (this.life.signal.aborted || this.revision !== revision) {
      cdp.close();
      return;
    }
    const generation = ++this.generation;
    const dialogs = watchDialogs(info.tabId, (dialog) => {
      if (this.tab?.cdp !== cdp) return;
      this.emit(
        dialog
          ? {
              type: "dialog",
              generation,
              open: true,
              kind: dialog.kind,
              message: dialog.message,
            }
          : { type: "dialog", generation, open: false },
      );
    });
    const inputs = new TabInputs(
      cdp.send,
      this.sizes,
      dialogs.answer,
      (...move) => this.windows.openings.open(info.tabId, ...move),
    );
    const lost = () => {
      if (this.tab?.cdp !== cdp) return;
      this.detach();
      if (++this.retries > STREAM.retries) this.fail();
      else this.refresh();
    };
    cdp.lost = lost;
    cdp.event = (method, params) => {
      if (this.tab?.cdp !== cdp) return;
      inputs.event(method, params);
      if (method === "Page.screencastFrame") {
        this.retries = 0;
        const metadata = params.metadata as {
          deviceWidth: number;
          deviceHeight: number;
        };
        const width = Math.round(metadata.deviceWidth),
          height = Math.round(metadata.deviceHeight);
        void cdp
          .send("Page.screencastFrameAck", { sessionId: params.sessionId })
          .catch(lost);
        if (width > 0 && height > 0) {
          inputs.viewport = { width, height };
          this.emit({
            type: "frame",
            generation,
            data: String(params.data),
            width,
            height,
          });
        }
      }
    };
    const start = () => {
      void cdp
        .send("Page.startScreencast", {
          format: "jpeg",
          quality: 60,
          maxWidth: STREAM.maxWidth,
          maxHeight: STREAM.maxHeight,
        })
        .catch(lost);
    };
    // 앞 탭의 사람 크기를 새 탭에 적용해도 되는지 판정받은 뒤 첫 그림을 보낸다.
    const restore = !!this.sizes.last;
    this.tab = {
      id: info.tabId,
      inputs,
      cdp,
      dialogs,
      asking,
      start: restore ? start : undefined,
    };
    if (!asking) void inputs.watch();
    this.emit({ type: "attached", generation, ...info });
    if (!restore) start();
  }
}
