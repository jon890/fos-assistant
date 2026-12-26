// 브라우저 서비스다. Control Plane 이 서명한 요청만 받아 동작을 돌린다.
//
//   node service/server.ts --port <서비스 포트> --cdp-port <loopback CDP 포트> --allow <Control Plane 주소> --profile <프로필 경로>
//
// 열쇠는 시작 스크립트가 fd 3 의 파이프로 넘긴다. 실행 인자와 환경 변수에는 넣지 않는다. 넘어온 것이 없으면 모든 동작을 no_key 로 거절한다.
// 허용 주소가 아닌 연결은 읽지 않고 닫는다. loopback 에서 온 연결은 시작 스크립트의 살아 있음 확인(GET /health) 하나만 받는다.
// 계약은 protocol.ts 가, 결정과 근거는 docs/features/browser/browser-service/design.md 가 갖는다.

import {
  createServer,
  type IncomingMessage,
  type Server,
  type ServerResponse,
} from "node:http";
import { Socket } from "node:net";
import { parseArgs } from "node:util";
import { SyntheticSessions } from "./synthetic-store.ts";
import { BrowserConnection } from "./connection.ts";
import { openDialogs, safeClose } from "./dialogs.ts";
import { BrowserWindows } from "./windows.ts";
import { ScreenService } from "./screen-service.ts";
import { ScreenFailure, siteHost } from "./sites.ts";
import type { DialogGuard } from "./dialog-guard.ts";
import { ActionLog } from "./action-log.ts";
import { RequestVerifier } from "./auth.ts";
import { filledValues } from "./filled-values.ts";
import { LoginService } from "./login-service.ts";
import { ReceivedFiles, SWEEP_MS } from "./files.ts";
import { installStream } from "./stream.ts";
import { typedCodes } from "./typed-codes.ts";
import {
  ChromiumUnreachable,
  type CdpHttp,
  DeadlineExceeded,
  cdpHttp,
  ready,
  sourceCommit,
  trimStartup,
} from "./operations.ts";
import {
  ERROR_CODES,
  type ErrorCode,
  HEADERS,
  OPERATIONS,
  type Operation,
  UNSIGNED_CODES,
  authKey as createAuthKey,
  parseKey,
  signResponse,
} from "./protocol.ts";

/** 요청 본문의 상한이다. 넘으면 읽지 않고 닫는다. */
export const BODY_LIMIT = 1024 * 1024;
/** 시작 스크립트의 살아 있음 확인 경로다. */
export const HEALTH_PATH = "/health";
/** 같은 까닭의 거절은 이 간격에 한 줄로 묶는다. */
export const REJECT_LOG_MS = 10_000;
const LOOPBACK = new Set(["127.0.0.1", "::1", "::ffff:127.0.0.1"]);

/** 거절의 종류와 수만 묶어 오류 출력에 남긴다. 주소와 내용은 남기지 않는다. */
export class RejectLog {
  private readonly last = new Map<string, number>();
  private readonly pending = new Map<string, number>();
  private readonly interval: number;
  private readonly clock: () => number;
  private readonly out: (line: string) => void;

  constructor(
    interval = REJECT_LOG_MS,
    clock: () => number = () => performance.now(),
    out: (line: string) => void = (line) => console.error(line),
  ) {
    this.interval = interval;
    this.clock = clock;
    this.out = out;
  }

  rejected(reason: string): void {
    const count = (this.pending.get(reason) ?? 0) + 1;
    const now = this.clock();
    const last = this.last.get(reason);
    if (last !== undefined && now - last < this.interval) {
      this.pending.set(reason, count);
      return;
    }
    this.last.set(reason, now);
    this.pending.set(reason, 0);
    this.out(`browser service rejected reason=${reason} count=${count}`);
  }
}

/** 파일을 받게 할 수 있는 조작이다. 받은 파일이 이 조작 뒤의 것인지 가릴 때 쓴다. */
const OPENS_FILE = new Set<Operation>([
  "screen.navigate",
  "screen.act",
  "screen.entry",
]);

/** 화면을 읽기만 하는 로그인 동작이다. 비서가 누르기 전마다 부르므로 화면을 움직인 일로 적으면 제 대화의 파일도 모르는 파일이 된다. */
const LOOKS_ONLY = new Set<Operation>([
  "login.read",
  "login.site-display",
  "login.picture",
  "login.tabs",
  "login.marked",
]);

export interface ServiceOptions {
  key: Buffer | null;
  allowed: string;
  cdp: CdpHttp;
  evaluations?: SyntheticSessions;
  screen?: Pick<ScreenService, "run">;
  login?: LoginService;
  files?: Pick<ReceivedFiles, "run" | "acted" | "touched">;
  stream?: { windows: BrowserWindows; port: number };
  /** Playwright 연결이 붙어 있는지다. ready 가 답한다. */
  attached?: () => boolean;
  /** 이미지를 빌드한 commit 이다. ready 가 답한다. 모르면 null 이다. */
  commit?: string | null;
  log: Pick<ActionLog, "write">;
  rejects?: Pick<RejectLog, "rejected">;
  clock?: () => number;
  /** startup.trim 의 목록 사이 쉬는 시간. 테스트가 줄인다. */
  trimGapMs?: number;
}

type Outcome = {
  status: number;
  body: Record<string, unknown>;
  code?: ErrorCode;
  kind?: string;
};

function failure(code: ErrorCode, kind?: string): Outcome {
  return {
    status: ERROR_CODES[code],
    body: kind === undefined ? { ok: false, code } : { ok: false, code, kind },
    code,
    kind,
  };
}

function readBody(request: IncomingMessage): Promise<Buffer | null> {
  return new Promise((resolve) => {
    const chunks: Buffer[] = [];
    let size = 0;
    request.on("data", (chunk: Buffer) => {
      size += chunk.length;
      if (size > BODY_LIMIT) {
        request.destroy();
        resolve(null);
        return;
      }
      chunks.push(chunk);
    });
    request.once("end", () => resolve(Buffer.concat(chunks)));
    request.once("error", () => resolve(null));
  });
}

/** 동작을 마감 안에서 돌린다. */
async function run(
  operation: Operation,
  options: ServiceOptions,
  deadlineMs: number,
  caller: string,
  body: Buffer,
  inspected: (url: string) => void,
  request: IncomingMessage,
  response: ServerResponse,
): Promise<Outcome> {
  const controller = new AbortController();
  let dialogs: DialogGuard | undefined;
  let acted: (() => void) | undefined;
  const disconnect = () => controller.abort();
  response.once("close", disconnect);
  const timer = setTimeout(() => controller.abort(), deadlineMs);
  const deadline = new Promise<never>((_, reject) =>
    controller.signal.addEventListener(
      "abort",
      () => reject(new DeadlineExceeded()),
      { once: true },
    ),
  );
  // 동작을 시작하기 전에 거절하면 아무도 마감을 기다리지 않는다. 받지 않은 거절은 서비스 프로세스를 끝낸다
  deadline.catch(() => {});
  try {
    if (/^(?:login|secret)\.|^cookies\.clear$/.test(operation)) {
      // 값 넣기는 대화 번호가 봉인한 본문에 있어, 푼 뒤에 그 대화의 조작으로 적는다
      if (operation !== "secret.fill" && !LOOKS_ONLY.has(operation))
        options.files?.touched();
      const parts = {
        method: request.method!,
        path: request.url!,
        caller,
        time: String(request.headers[HEADERS.time]),
        nonce: String(request.headers[HEADERS.nonce]),
        deadline: String(request.headers[HEADERS.deadline]),
        body,
      };
      const result = await Promise.race([
        options.login!.run(
          operation,
          options.key!,
          parts,
          controller.signal,
          (conversation) => (acted = options.files?.acted(conversation)),
        ),
        deadline,
      ]);
      // 봉인하기 전에 가렸다
      return { status: 200, body: { ok: true, result } };
    }
    if (operation.startsWith("file.")) {
      const result = await Promise.race([
        options.files!.run(
          operation,
          filledValues.restore(JSON.parse(body.toString("utf8")), "file"),
          controller.signal,
        ),
        deadline,
      ]);
      return {
        status: 200,
        body: { ok: true, result: filledValues.mask(result) },
      };
    }
    if (OPENS_FILE.has(operation))
      acted = options.files?.acted(
        JSON.parse(body.toString("utf8")).conversation,
      );
    // 비서가 직접 적거나 고른 아이디로 옮겨 갈 수 있다
    if (
      operation === "screen.act" &&
      JSON.parse(body.toString("utf8")).steps?.some(
        (step: { action?: unknown }) =>
          step.action === "type" || step.action === "select",
      )
    )
      options.login?.acted();
    const screen = operation !== "ready" && operation !== "startup.trim";
    const work =
      operation === "evaluation.open" ||
      operation === "evaluation.tool" ||
      operation === "evaluation.close"
        ? options.evaluations!.run(
            operation,
            caller,
            JSON.parse(body.toString("utf8")),
            controller.signal,
          )
        : screen
          ? options.screen!.run(
              operation,
              // 주소로 여는 동작은 가린 주소를 그대로 받는다. 같은 사이트로 갈 때만 screen.navigate 가 되돌린다
              operation === "screen.navigate" || operation === "document.read"
                ? JSON.parse(body.toString("utf8"))
                : filledValues.restore(JSON.parse(body.toString("utf8"))),
              caller,
              controller.signal,
              inspected,
              deadlineMs,
              (guard) => (dialogs = guard),
            )
          : operation === "ready"
            ? ready(
                options.cdp,
                controller.signal,
                options.attached,
                options.commit ?? null,
              )
            : trimStartup(options.cdp, controller.signal, options.trimGapMs);
    const result = await Promise.race([work, deadline]);
    return {
      status: 200,
      body: { ok: true, result: filledValues.mask(result) },
      // 누르다 창 때문에 멈춘 것도 성공 응답이다. 글 없이 종류만 기록한다
      kind: "dialog" in result ? "dialog" : undefined,
    };
  } catch (error) {
    if (error instanceof ScreenFailure) {
      const result = failure(error.code);
      Object.assign(result.body, filledValues.mask(error.detail));
      return result;
    }
    if (error instanceof DeadlineExceeded || controller.signal.aborted) {
      const result = failure(
        "timeout",
        operation === "ready" || operation === "startup.trim"
          ? undefined
          : "timeout",
      );
      await dialogs?.settle();
      Object.assign(result.body, filledValues.mask(dialogs?.detail()));
      return result;
    }
    if (error instanceof ChromiumUnreachable)
      return failure("chromium_unreachable", error.kind);
    return failure(
      "internal",
      error instanceof TypeError ? "TypeError" : "Error",
    );
  } finally {
    response.off("close", disconnect);
    clearTimeout(timer);
    controller.abort();
    acted?.();
  }
}

/** 서비스의 HTTP 서버를 만든다. listen 은 부르는 쪽이 한다. */
export function createService(options: ServiceOptions): Server {
  const verifier = new RequestVerifier(options.key, options.clock);
  const rejects = options.rejects ?? new RejectLog();
  const clock = options.clock ?? Date.now;
  const server = createServer(
    { requestTimeout: 0 },
    (request: IncomingMessage, response: ServerResponse) => {
      void handle(request, response);
    },
  );
  // 허용 주소와 loopback 이 아닌 연결은 읽기 전에 닫는다
  server.on("connection", (socket: Socket) => {
    const address = socket.remoteAddress ?? "";
    if (address !== options.allowed && !LOOPBACK.has(address)) {
      rejects.rejected("address");
      socket.destroy();
    }
  });

  const shutdown = installStream(server, options, verifier, rejects);
  const close = server.close.bind(server);
  server.close = (callback) => {
    shutdown();
    return close(callback);
  };

  function send(
    response: ServerResponse,
    outcome: Outcome,
    nonce?: string,
  ): void {
    const body = Buffer.from(JSON.stringify(outcome.body));
    const headers: Record<string, string> = {
      "content-type": "application/json",
      "content-length": String(body.length),
    };
    // 맞는 열쇠가 없을 때의 거절에는 서명을 붙일 수 없다
    if (
      nonce !== undefined &&
      options.key !== null &&
      !(outcome.code && UNSIGNED_CODES.includes(outcome.code))
    ) {
      headers[HEADERS.signature] = signResponse(
        authKeyOf(options.key),
        nonce,
        outcome.status,
        body,
      );
    }
    response.writeHead(outcome.status, headers);
    response.end(body);
  }

  async function handle(
    request: IncomingMessage,
    response: ServerResponse,
  ): Promise<void> {
    const method = request.method ?? "";
    const path = request.url ?? "";
    const address = request.socket.remoteAddress ?? "";
    if (LOOPBACK.has(address) && method === "GET" && path === HEALTH_PATH) {
      response.writeHead(200, { "content-type": "text/plain" });
      response.end("ok");
      return;
    }
    // 페이지가 loopback 으로 서비스의 동작을 부르지 못하게 한다
    if (address !== options.allowed) {
      request.socket.destroy();
      return;
    }
    const body = await readBody(request);
    if (body === null) return;
    const verdict = verifier.verify({
      method,
      path,
      headers: request.headers,
      body,
    });
    if (!verdict.ok) {
      rejects.rejected(verdict.code);
      send(response, failure(verdict.code), verdict.nonce);
      return;
    }
    const started = clock();
    const name = path.startsWith("/v1/") ? path.slice(4) : "";
    const operation =
      name !== "screen.stream" &&
      name !== "login.watch" &&
      Object.hasOwn(OPERATIONS, name) &&
      OPERATIONS[name as Operation] === method
        ? (name as Operation)
        : null;
    let site: string | undefined;
    const inspected = (url: string) => {
      const parsed = URL.parse(url);
      if (parsed && ["http:", "https:"].includes(parsed.protocol))
        site = siteHost(parsed.origin);
    };
    const outcome =
      operation === null
        ? failure("unknown_operation")
        : await run(
            operation,
            options,
            verdict.deadlineMs,
            verdict.caller,
            body,
            inspected,
            request,
            response,
          );
    if (!(operation === "screen.tabs" && verdict.caller === "screen"))
      options.log.write({
        ...(site ? { site } : {}),
        op: operation ?? "unknown",
        caller: verdict.caller,
        ms: Math.max(0, Math.round(clock() - started)),
        result: outcome.status === 200 ? "ok" : "failed",
        code: outcome.code,
        kind: outcome.kind,
        // 조작은 실제로 한 단계 수만 남긴다. 대상과 넣은 글은 남기지 않는다
        // 여는 항목 누르기는 눌렀으면 한 단계다
        ...((operation === "screen.act" || operation === "screen.entry") &&
        outcome.status === 200
          ? {
              steps:
                operation === "screen.entry"
                  ? Number(
                      (outcome.body.result as { clicked?: unknown }).clicked ===
                        true,
                    )
                  : Number((outcome.body.result as { done?: unknown }).done) ||
                    0,
            }
          : {}),
      });
    send(response, outcome, verdict.nonce);
  }

  return server;
}

const authKeys = new WeakMap<Buffer, Buffer>();
function authKeyOf(key: Buffer): Buffer {
  let derived = authKeys.get(key);
  if (derived === undefined) {
    derived = createAuthKey(key);
    authKeys.set(key, derived);
  }
  return derived;
}

/** fd 3 의 파이프에서 열쇠를 끝까지 읽는다. fd 가 없거나 모양이 맞지 않으면 null 이다. */
export function readKeyFromFd(fd = 3): Promise<Buffer | null> {
  return new Promise((resolve) => {
    let socket: Socket;
    try {
      socket = new Socket({ fd, readable: true, writable: false });
    } catch {
      resolve(null);
      return;
    }
    const chunks: Buffer[] = [];
    let size = 0;
    socket.on("data", (chunk: Buffer) => {
      size += chunk.length;
      if (size <= 1024) chunks.push(chunk);
    });
    socket.once("end", () => {
      socket.destroy();
      resolve(
        size > 1024 ? null : parseKey(Buffer.concat(chunks).toString("latin1")),
      );
    });
    socket.once("error", () => resolve(null));
  });
}

async function main(): Promise<void> {
  let values: {
    port?: string;
    "cdp-port"?: string;
    allow?: string;
    profile?: string;
  };
  try {
    ({ values } = parseArgs({
      options: {
        port: { type: "string" },
        "cdp-port": { type: "string" },
        allow: { type: "string" },
        profile: { type: "string" },
        // 시작 스크립트가 죽은 서비스를 다시 띄웠다
        restarted: { type: "boolean" },
      },
    }));
  } catch (error) {
    console.error(
      `usage: server.ts --port <포트> --cdp-port <포트> --allow <주소> --profile <경로> (${(error as Error).message})`,
    );
    process.exit(2);
  }
  const port = Number(values.port);
  const cdpPort = Number(values["cdp-port"]);
  if (
    !values.allow ||
    !values.profile ||
    !Number.isInteger(port) ||
    !Number.isInteger(cdpPort)
  ) {
    console.error(
      "usage: server.ts --port <포트> --cdp-port <포트> --allow <주소> --profile <경로>",
    );
    process.exit(2);
  }
  if (values.restarted) typedCodes.forgotten();
  const key = await readKeyFromFd();
  if (key === null) console.error("browser service started without key");
  const log = new ActionLog(values.profile);
  log.prune();
  const dialogs = openDialogs();
  const cdp = safeClose(cdpHttp(cdpPort), dialogs);
  const connection = new BrowserConnection(cdpPort);
  // 열쇠를 받은 서비스만 요청을 기다리지 않고 붙는다. 열쇠 없이 뜬 서비스는 아무 요청도 받지 않으므로 Chromium 에 붙지 않는다
  if (key !== null) connection.keep();
  const windows = new BrowserWindows(cdp, connection, undefined, dialogs);
  const screen = new ScreenService(windows, undefined, dialogs);
  const evaluations = new SyntheticSessions();
  const files = new ReceivedFiles(undefined, undefined, values.restarted);
  setInterval(() => files.sweep(), SWEEP_MS).unref();
  const server = createService({
    evaluations,
    key,
    allowed: values.allow,
    cdp,
    screen,
    login: new LoginService(windows),
    files,
    stream: { windows, port: cdpPort },
    log,
    attached: () => connection.attached(),
    commit: sourceCommit(process.env.SOURCE_COMMIT),
  });
  server.on("error", (error) => {
    console.error(
      `browser service stopped kind=${(error as NodeJS.ErrnoException).code ?? error.name}`,
    );
    process.exit(1);
  });
  server.listen({ host: "0.0.0.0", port, backlog: 32 });
  // 끌 때 Chromium 에 닫기 명령을 보내지 않고 연결만 끊는다
  const stop = () => {
    server.close();
    server.closeAllConnections();
    void evaluations.shutdown().finally(() => process.exit(0));
  };
  process.on("SIGTERM", stop);
  process.on("SIGINT", stop);
}

if (import.meta.main) await main();
