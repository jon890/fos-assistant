import { STREAM, type ScreenRequest, type ScreenEvent } from "./protocol.ts";
import { currentScreen, ScreenCdp } from "./stream-cdp.ts";
import { TabInputs } from "./stream-input.ts";
import type { BrowserWindows, PluginTab } from "./windows.ts";
import { watchDialogs } from "./dialogs.ts";

export class ScreenSession {
  private readonly life = new AbortController();
  private readonly port: number;
  private readonly windows: BrowserWindows;
  private readonly emit: (event: ScreenEvent) => void;
  private readonly fail: () => void;
  private plugins: PluginTab[] = [];
  private generation = 0;
  private tab?: {
    id: string;
    cdp: ScreenCdp;
    inputs: TabInputs;
    dialogs: ReturnType<typeof watchDialogs>;
    start?: () => void;
  };
  private sizes: { last?: { width: number; height: number } } = {};
  private timer?: NodeJS.Timeout;
  private polling = false;
  private again = false;
  private retries = 0;
  private pending = 0;
  private lastSeq = -1;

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
  }
  receive(m: Exclude<ScreenRequest, { type: "close" | "nextFrame" }>) {
    if (m.type === "tabs" || m.type === "open") {
      this.plugins = m.pluginTabs;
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
    // 열린 확인 창이 크기 적용을 막을 수 있어 그 창에는 먼저 답할 수 있게 한다.
    if (!current || (tab.start && m.input.type !== "dialog"))
      return this.emit({ type: "ack", seq: m.seq, result: "discarded" });
    this.pending++;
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
    const plugins = this.plugins;
    const signal = AbortSignal.any([
      this.life.signal,
      AbortSignal.timeout(4000),
    ]);
    const info = await currentScreen(this.port, this.windows, plugins, signal);
    if (this.life.signal.aborted || this.plugins !== plugins) return;
    if (!info) {
      this.detach();
      this.again = true;
      return;
    }
    if (this.tab?.id === info.tabId) {
      this.emit({ type: "screen", generation: this.generation, ...info });
      return;
    }
    this.detach();
    const cdp = await ScreenCdp.connect(
      "ws://127.0.0.1:" + this.port + "/devtools/page/" + info.tabId,
      this.life.signal,
    );
    if (this.life.signal.aborted || this.plugins !== plugins) {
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
    const inputs = new TabInputs(cdp.send, this.sizes, dialogs.answer);
    const lost = () => {
      if (this.tab?.cdp !== cdp) return;
      this.detach();
      if (++this.retries > STREAM.retries) this.fail();
      else this.refresh();
    };
    cdp.lost = lost;
    cdp.event = (method, params) => {
      if (this.tab?.cdp !== cdp) return;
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
      start: restore ? start : undefined,
    };
    this.emit({ type: "attached", generation, ...info });
    if (!restore) start();
  }
}
