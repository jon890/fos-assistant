import {
  KEYS,
  STREAM,
  type ScreenInput,
  type ScreenEvent,
} from "./protocol.ts";
import type { Command } from "./stream-cdp.ts";
import { pressCharacter } from "./text-input.ts";

/**
 * 사람이 글자를 넣는 칸에 표시를 남긴다. 사이트가 뒤에 칸을 잠가도 화면 읽기가 그 값을 사이트가 띄운 코드로 알려 주지 않게 한다(screen-parts.ts 의 wasTyped).
 * 읽기가 문서를 지켜보기 전에 넣은 값도 막으려고 넣을 때마다 남긴다. 다른 사이트의 끼워진 화면 안은 닿지 않는다.
 */
export const MARK_TYPED = `(() => {
  let el = document.activeElement;
  for (;;) {
    let next = el?.shadowRoot?.activeElement;
    try {
      next ||= el?.contentDocument?.activeElement;
    } catch {}
    if (!next) break;
    el = next;
  }
  if (el?.localName === "input") el.setAttribute("data-fos-filled", "");
})()`;

type Size = { width: number; height: number };
type Result = Extract<ScreenEvent, { type: "ack" }>["result"];
/** 주소로 여는 이동을 보내고 요청이 나가면 끝난다(openings.ts 의 open). 보내지 않았으면 false 다. */
type Open = (
  method: string,
  params: Record<string, unknown>,
  expected: string | undefined,
  allowed: () => boolean,
) => Promise<boolean>;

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
  private open: Open;
  /** 이동은 탭을 떠난 뒤에도 이어진다. 그 입력의 결과는 기다리지 않는다. */
  private readonly gone = Promise.withResolvers<never>();
  constructor(
    send: Command,
    sizes: { last?: Size },
    answer: (accept: boolean) => Promise<void>,
    open: Open,
  ) {
    void this.gone.promise.catch(() => {});
    this.open = open;
    this.answer = answer;
    this.send = send;
    this.sizes = sizes;
  }
  close() {
    this.closed = true;
    this.resize?.discard();
    this.gone.reject(new Error("closed"));
  }
  private async move(
    method: string,
    params: Record<string, unknown>,
    expected?: string,
  ): Promise<Result> {
    const allowed = () => !this.closed && !this.claimed;
    const sent = await Promise.race([
      this.open(method, params, expected, allowed),
      this.gone.promise,
    ]);
    return sent ? "done" : "discarded";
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
        void send("Runtime.evaluate", { expression: MARK_TYPED }).catch(
          () => {},
        );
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
        return this.move("Page.navigate", { url: input.url });
      case "reload": {
        const { entries, currentIndex } = await send(
          "Page.getNavigationHistory",
        );
        return this.move("Page.reload", {}, entries[currentIndex]?.url);
      }
      case "back": {
        const history = await send("Page.getNavigationHistory");
        if (this.closed || this.claimed) return "discarded";
        const entry = history.entries[history.currentIndex - 1];
        if (entry)
          return this.move(
            "Page.navigateToHistoryEntry",
            { entryId: entry.id },
            entry.url,
          );
        break;
      }
      case "dialog":
        await this.answer(input.action === "accept");
        break;
    }
    return "done";
  }
}
