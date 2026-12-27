import type { Server } from "node:http";
import { WebSocketServer, type WebSocket } from "ws";
import { filledValues } from "../act/filled-values.ts";
import type { RequestVerifier } from "../server/auth.ts";
import type { ServiceOptions, RejectLog } from "../server/server.ts";
import {
  FRAME_PULL_VERSION,
  STREAM_PATH,
  STREAM,
  type CloseReason,
  type ScreenEvent,
  type ScreenInput,
} from "../server/protocol.ts";
import { StreamCodec, request } from "./stream-codec.ts";
import { loginWatch } from "../login/login-watch.ts";
import { ScreenSession } from "./stream-session.ts";

// 쓰기 완료를 기다리는 동안 그림은 최신 한 장만 보관한다. 제어 메시지를 먼저 내보낸다.
export class ScreenOutput {
  private controls: ScreenEvent[] = [];
  private frame?: ScreenEvent;
  private busy = false;
  private pull = false;
  private waiting = false;
  private write: (event: ScreenEvent, next: () => void) => void;
  private overflow: () => void;
  constructor(
    write: (event: ScreenEvent, next: () => void) => void,
    overflow: () => void,
  ) {
    this.write = write;
    this.overflow = overflow;
  }
  accept(version?: number) {
    this.pull = version === FRAME_PULL_VERSION;
    this.push(
      this.pull
        ? { type: "accepted", framePull: FRAME_PULL_VERSION }
        : { type: "accepted" },
    );
  }
  nextFrame() {
    if (!this.waiting) throw new Error("unexpected frame request");
    this.waiting = false;
    this.flush();
  }
  push(event: ScreenEvent) {
    if (event.type === "frame") this.frame = event;
    else {
      if (event.type === "attached" || event.type === "closed")
        this.frame = undefined;
      if (this.controls.length >= STREAM.queue) return this.overflow();
      this.controls.push(event);
    }
    this.flush();
  }
  private flush() {
    if (this.busy) return;
    const event =
      this.controls.shift() ?? (this.waiting ? undefined : this.frame);
    if (!event) return;
    if (event.type === "frame") {
      this.frame = undefined;
      this.waiting = this.pull;
    }
    this.busy = true;
    this.write(event, () => {
      this.busy = false;
      this.flush();
    });
  }
}

/** 화면을 보기만 하는 입력인가. */
const looks = (input: ScreenInput) =>
  ["wheel", "scroll", "resize"].includes(input.type) ||
  (input.type === "mouse" && input.action === "move");

export function installStream(
  server: Server,
  options: ServiceOptions,
  verifier: RequestVerifier,
  rejects: Pick<RejectLog, "rejected">,
) {
  const sockets = new WebSocketServer({
    noServer: true,
    maxPayload: STREAM.payload,
    perMessageDeflate: false,
  });
  let active: ((reason: CloseReason) => void) | undefined;
  server.on("upgrade", (req, socket, head) => {
    socket.on("error", () => socket.destroy());
    if (
      !options.stream ||
      req.socket.remoteAddress !== options.allowed ||
      (req.url !== STREAM_PATH &&
        !(options.login && req.url === "/v1/login.watch")) ||
      req.method !== "GET" ||
      req.headers["transfer-encoding"] ||
      Number(req.headers["content-length"] ?? 0) !== 0
    ) {
      socket.destroy();
      return;
    }
    const verdict = verifier.verify({
      method: req.method,
      path: req.url,
      headers: req.headers,
      body: Buffer.alloc(0),
    });
    const watch = req.url === "/v1/login.watch";
    if (!verdict.ok || verdict.caller !== (watch ? "login" : "screen")) {
      rejects.rejected(verdict.ok ? "caller" : verdict.code);
      socket.destroy();
      return;
    }
    sockets.handleUpgrade(req, socket, head, (ws) =>
      watch
        ? loginWatch(ws, options, verdict.nonce, verdict.deadlineMs)
        : connect(ws, verdict.nonce, verdict.deadlineMs),
    );
  });
  function connect(ws: WebSocket, nonce: string, deadline: number) {
    const inbound = new StreamCodec(options.key!, nonce, "request");
    const outbound = new StreamCodec(options.key!, nonce, "response");
    let session: ScreenSession | undefined;
    let ended = false;
    /** 아직 화면에 다 들어가지 않은 사람의 조작이다. */
    const hands = new Set<number>();
    const start = performance.now();
    let timer = setTimeout(() => finish("timeout", true), deadline);
    const record = (kind: string, failed = false) =>
      options.log.write({
        op: "screen.stream",
        caller: "screen",
        ms: Math.round(performance.now() - start),
        result: failed ? "failed" : "ok",
        kind,
      });
    function abort() {
      finish("stopped", true, false);
      ws.terminate();
    }
    const output = new ScreenOutput((event, next) => {
      try {
        ws.send(outbound.seal(filledValues.mask({ event }).event), (error) => {
          if (error) return abort();
          if (event.type === "closed") ws.close();
          else next();
        });
      } catch {
        abort();
      }
    }, abort);
    function finish(reason: CloseReason, failed = false, notify = true) {
      if (ended) return;
      ended = true;
      clearTimeout(timer);
      session?.close();
      if (active === finish) active = undefined;
      record(reason, failed);
      if (notify && session) {
        timer = setTimeout(() => ws.terminate(), 1000);
        output.push({ type: "closed", reason });
      } else ws.terminate();
    }
    ws.on("error", abort);
    ws.once("close", () => {
      clearTimeout(timer);
      finish("stopped", true, false);
    });
    ws.on("message", (bytes, binary) => {
      if (ended) return;
      try {
        if (!binary || !Buffer.isBuffer(bytes)) return abort();
        const message = request(inbound.open(bytes));
        if (message.type === "open") {
          if (session) return abort();
          clearTimeout(timer);
          active?.("replaced");
          active = finish;
          timer = setTimeout(() => finish("timeout"), message.deadlineMs);
          record("open");
          const { windows, port } = options.stream!;
          session = new ScreenSession(
            port,
            windows,
            (event) => {
              // 줄을 서던 입력이 그 사이 넣은 아이디 뒤에 들어갔을 수 있다
              if (event.type === "ack" && hands.delete(event.seq))
                options.login?.acted();
              if (!ended) output.push(event);
            },
            () => finish("stopped", true),
          );
          output.accept(message.framePull);
        } else if (!session) return abort();
        if (message.type === "close") finish(message.reason);
        else if (message.type === "nextFrame") output.nextFrame();
        else {
          // 화면을 열거나 탭 목록을 묻는 것, 화면 크기는 페이지를 움직인 일이 아니다
          if (message.type === "input" && message.input.type !== "resize") {
            options.files?.touched();
            if (!looks(message.input)) {
              hands.add(message.seq);
              options.login?.acted();
            }
          }
          session!.receive(message);
        }
      } catch {
        abort();
      }
    });
  }
  return () => {
    active?.("stopped");
    for (const ws of sockets.clients) ws.terminate();
    sockets.close();
  };
}
