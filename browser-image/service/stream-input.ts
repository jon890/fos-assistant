import {
  KEYS,
  STREAM,
  type ScreenInput,
  type ScreenEvent,
} from "./protocol.ts";
import type { Command } from "./stream-cdp.ts";
import { pressCharacter } from "./text-input.ts";

type Size = { width: number; height: number };
type Result = Extract<ScreenEvent, { type: "ack" }>["result"];

// 탭 하나에만 속한다. 앞 입력의 응답이 확인 창을 기다려도 다음 응답 명령을 바로 보낸다.
export class TabInputs {
  viewport?: Size;
  private down = false;
  private claimed?: boolean;
  private closed = false;
  private resize?: { discard: () => void };
  private send: Command;
  private sizes: { last?: Size };
  private answer: (accept: boolean) => Promise<void>;
  constructor(
    send: Command,
    sizes: { last?: Size },
    answer: (accept: boolean) => Promise<void>,
  ) {
    this.answer = answer;
    this.send = send;
    this.sizes = sizes;
  }
  close() {
    this.closed = true;
    this.resize?.discard();
  }
  private metrics({ width, height }: Size) {
    return this.send("Emulation.setDeviceMetricsOverride", {
      width,
      height,
      deviceScaleFactor: 1,
      mobile: false,
    });
  }
  claim(claimed: boolean) {
    if (this.claimed === claimed) return Promise.resolve();
    this.claimed = claimed;
    this.resize?.discard();
    if (this.sizes.last)
      return this.metrics(
        claimed ? { width: 1920, height: 1080 } : this.sizes.last,
      );
    return Promise.resolve();
  }
  async run(input: ScreenInput): Promise<Result> {
    if (this.closed || this.claimed) return "discarded";
    const send = this.send;
    switch (input.type) {
      case "resize": {
        this.resize?.discard();
        const size = { width: input.width, height: input.height };
        this.sizes.last = size;
        return new Promise<Result>((resolve, reject) => {
          const timer = setTimeout(() => {
            this.resize = undefined;
            if (this.closed || this.claimed) resolve("discarded");
            else this.metrics(size).then(() => resolve("done"), reject);
          }, STREAM.resizeMs);
          this.resize = {
            discard: () => {
              clearTimeout(timer);
              this.resize = undefined;
              resolve("discarded");
            },
          };
        });
      }
      case "mouse":
      case "wheel": {
        if (!this.viewport) return "discarded";
        const point = {
          x: input.x * this.viewport.width,
          y: input.y * this.viewport.height,
        };
        if (input.type === "wheel")
          await send("Input.dispatchMouseEvent", {
            ...point,
            type: "mouseWheel",
            deltaX: 0,
            deltaY: input.deltaY,
          });
        else {
          this.down =
            input.action === "down" || (this.down && input.action !== "up");
          const click = input.action !== "move";
          await send("Input.dispatchMouseEvent", {
            ...point,
            type: {
              down: "mousePressed",
              up: "mouseReleased",
              move: "mouseMoved",
            }[input.action],
            button: click || this.down ? "left" : "none",
            buttons: this.down ? 1 : 0,
            ...(click ? { clickCount: 1 } : {}),
          });
        }
        break;
      }
      case "key": {
        const code = input.key;
        const key = {
          key: code === "Space" ? " " : code,
          code,
          windowsVirtualKeyCode: KEYS[code],
        };
        const text =
          code === "Space" ? " " : code === "Enter" ? "\r" : undefined;
        await Promise.all([
          send("Input.dispatchKeyEvent", {
            ...key,
            type: text ? "keyDown" : "rawKeyDown",
            text,
          }),
          send("Input.dispatchKeyEvent", { ...key, type: "keyUp" }),
        ]);
        break;
      }
      case "text":
        // 여러 글자가 한 번에 오면 붙여넣기나 입력기의 확정 글로 보고 한 번에 넣는다.
        await (pressCharacter(send, input.text) ??
          send("Input.insertText", { text: input.text }));
        break;
      case "scroll":
        await send("Runtime.evaluate", {
          expression:
            input.action === "top"
              ? "window.scrollTo(0, 0)"
              : "window.scrollTo(0, document.documentElement.scrollHeight)",
        });
        break;
      case "navigate":
        await send("Page.navigate", { url: input.url });
        break;
      case "reload":
        await send("Page.reload");
        break;
      case "back": {
        const history = await send("Page.getNavigationHistory");
        if (this.closed || this.claimed) return "discarded";
        const entry = history.entries[history.currentIndex - 1];
        if (entry)
          await send("Page.navigateToHistoryEntry", { entryId: entry.id });
        break;
      }
      case "dialog":
        await this.answer(input.action === "accept");
        break;
    }
    return "done";
  }
}
