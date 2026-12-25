import {
  KEYS,
  STREAM,
  type ScreenInput,
  type ScreenEvent,
} from "./protocol.ts";
import type { Command } from "./stream-cdp.ts";
import { pressCharacter } from "./text-input.ts";
import { typedCodes } from "./typed-codes.ts";

const WORLD = "fos-typed";
const BINDING = "fosTypedValue";

/**
 * 사람이 글자를 넣는 칸에 표시를 남긴다. 사이트가 뒤에 칸을 잠가도 화면 읽기가 그 값을 사이트가 띄운 코드로 알려 주지 않게 한다(screen-parts.ts 의 wasTyped).
 * 읽기가 문서를 지켜보기 전에 넣은 값도 막으려고 넣을 때마다 남긴다. 넣자마자 잠그는 칸도 있어 잠겼는지는 보지 않는다.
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

/** 화면마다 뒤의 입력을 지켜본다. 누르기만 한 칸에는 표시를 남기지 않아 사이트가 띄운 코드를 눌러 봐도 비서가 읽는다. 칸이 다시 그려져도 알도록 넣은 값은 서비스가 지문으로 기억한다(typed-codes.ts). */
const WATCH_TYPED = `globalThis.fosTyped ??= (event) => {
  const el = event.composedPath()[0];
  if (!event.isTrusted || el.localName !== "input") return;
  el.setAttribute("data-fos-filled", "");
  if (el.type !== "password") globalThis.${BINDING}?.(el.value.slice(0, 40));
};
addEventListener("input", globalThis.fosTyped, true);`;
/** 하위 도메인의 끼워진 화면은 최상위 문서에서 닿지 않아, 감시를 걸기 전에 넣은 글자는 그 화면 안에서 표시한다. */
const WATCH_TYPING = `${WATCH_TYPED}
if (document.hasFocus()) ${MARK_TYPED};`;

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
  private watching = false;
  private rewatch?: string;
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
  /**
   * 화면이 연결될 때와 누를 때 미리 걸어 두면 이어서 넣는 첫 글자부터 표시가 남는다. 입력은 이것을 기다리지 않는다.
   * 화면이 멈춘 동안 명령이 쌓여 글자를 밀어내지 않도록 한 번에 하나만 보내고, 도는 중에 온 부탁은 한 번으로 합친다.
   */
  async watch(typing = false) {
    if (typing || !this.rewatch)
      this.rewatch = typing ? WATCH_TYPING : WATCH_TYPED;
    if (this.watching) return;
    this.watching = true;
    try {
      while (this.rewatch && !this.closed) {
        const expression = this.rewatch;
        this.rewatch = undefined;
        const { frameTree } = await this.send("Page.getFrameTree");
        const frames = frameTree ? [frameTree] : [];
        for (const { frame, childFrames } of frames) {
          if (this.closed) return;
          frames.push(...(childFrames ?? []));
          // 그 사이 사라진 화면은 건너뛴다
          await this.send("Page.createIsolatedWorld", {
            frameId: frame.id,
            worldName: WORLD,
          })
            .then(async ({ executionContextId }) => {
              // 이 실행 공간에만 생겨 화면의 스크립트에는 보이지 않는다
              await this.send("Runtime.addBinding", {
                name: BINDING,
                executionContextId,
              });
              await this.send("Runtime.evaluate", {
                expression,
                contextId: executionContextId,
              });
            })
            .catch(() => {});
        }
      }
    } catch {
      // 연결이 끊기면 다음 탭의 입력이 다시 건다
    } finally {
      this.watching = false;
    }
  }
  /** 감시하는 화면이 알린 넣은 값이면 지문만 기억한다. */
  event(method: string, params: Record<string, unknown>) {
    if (method === "Runtime.bindingCalled" && params.name === BINDING)
      typedCodes.note(String(params.payload));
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
          if (input.action === "up") void this.watch();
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
        if (code === "Backspace") typedCodes.erase();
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
        void this.watch(true);
        typedCodes.type(input.text);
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
