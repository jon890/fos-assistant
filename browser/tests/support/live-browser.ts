// 실제 Chromium 과 서명을 확인하는 서비스 프로세스를 운영과 같은 구조로 띄운다. TEST_CHROMIUM 이 있을 때만 쓴다.
// 시작 프로세스가 갖는 확인 창 감시(Dialogs)는 이 프로세스가 맡고, 서비스는 자식 프로세스로 띄워 IPC 로 연결한다.

import { type ChildProcess, spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { once } from "node:events";
import { mkdtempSync, rmSync } from "node:fs";
import { createServer as createHttp } from "node:http";
import { type AddressInfo, createServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { setTimeout as pause } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import WebSocketClient from "ws";
import {
  HEADERS,
  type ScreenEvent,
  type ScreenInput,
  STREAM_PATH,
  authKey,
  signRequest,
} from "../../service/server/protocol.ts";
import { openLogin, sealLogin } from "../../service/login/login-codec.ts";
import { StreamCodec } from "../../service/stream/stream-codec.ts";
import { Dialogs } from "../../service/act/dialogs.ts";
import {
  PRINT_FLAG,
  filesDirectory,
  prepareFiles,
} from "../../service/act/files.ts";

/** 합성 화면의 이름이다. Chromium 이 이 이름을 이 프로세스의 HTTP 서버로 연다. */
export const SHOP = "http://shop.example.org/";

/** 이 테스트가 보는 결과의 칸만 적는다. 요청마다 담는 칸이 다르다. */
export interface Result {
  attached?: boolean;
  tabId: string;
  tabs?: { id: string }[];
  page: {
    url: string;
    document: string;
    text: string;
    payment_screen?: boolean;
    elements: {
      ref: string;
      kind: string;
      label: string;
      human_only?: boolean;
      expanded?: boolean;
      effect?: string;
      submits?: { url: string; form: string };
    }[];
  };
  done: number;
  stopped?: string;
  steps: unknown[];
  dialog: { kind: string; message: string };
  dialogs: { kind: string; message: string }[];
}

export interface Answer {
  ok: boolean;
  code?: string;
  kind?: string;
  result?: Result;
  [name: string]: unknown;
}

export async function freePort(): Promise<number> {
  const server = createServer().listen(0, "127.0.0.1");
  await once(server, "listening");
  const { port } = server.address() as AddressInfo;
  server.close();
  await once(server, "close");
  return port;
}

export async function until<T>(
  work: () => Promise<T | undefined | false>,
  ms = 10_000,
  what: string | (() => string) = "기다리는 조건",
): Promise<T> {
  const end = performance.now() + ms;
  while (performance.now() < end) {
    const value = await work();
    if (value) return value;
    await pause(25);
  }
  throw new Error(
    (typeof what === "string" ? what : what()) + "이 마감까지 오지 않았다",
  );
}

/** 답이 오지 않는 호출이 묶음의 상한까지 멈추지 않게, 10초가 지나면 무엇을 기다렸는지 적고 실패한다. */
async function within<T>(work: Promise<T>, what: () => string): Promise<T> {
  const ended = new AbortController();
  const late = pause(10_000, undefined, { signal: ended.signal }).then(() => {
    throw new Error(what() + ": 10초 동안 답이 없다");
  });
  late.catch(() => {});
  try {
    return await Promise.race([work, late]);
  } finally {
    ended.abort();
  }
}

/** 종료 까닭에 붙일 마지막 오류 출력이다. 주소의 계정과 쿼리, 조각은 지운다. */
export const lastWords = (stderr: string) =>
  stderr
    .replace(/\b([a-z]+:\/\/)[^\s/@"']*@/gi, "$1")
    .replace(/\b([a-z]+:\/\/[^\s?#"']*)[?#][^\s"']*/gi, "$1")
    .trim()
    .split("\n")
    .slice(-30)
    .join("\n");

export class LiveBrowser {
  /** 경로마다 돌려줄 합성 화면이다. */
  readonly pages = new Map<string, string>();
  /** 경로마다 응답을 늦출 시간(ms)이다. */
  readonly delays = new Map<string, number>();
  /** 경로마다 첨부로 내려 줄 파일이다. until 을 주면 앞 절반만 보내고 그 약속이 끝난 뒤 나머지를 보낸다. */
  readonly attachments = new Map<
    string,
    { name: string; body: Buffer; until?: Promise<void> }
  >();
  /** 저장하지 말라고 답할 경로다. */
  readonly unstored = new Set<string>();
  /** 경로마다 다른 주소로 넘길 응답이다. */
  readonly redirects = new Map<string, { status: number; location: string }>();
  /** 경로마다 응답을 붙잡아 두는 약속이다. */
  private readonly held = new Map<string, Promise<void>>();
  /** 합성 사이트에 닿은 요청을 `POST /save` 모양으로 순서대로 적는다. */
  readonly requests: string[] = [];
  /** 응답을 받기 전에 브라우저가 끊은 요청이다. */
  readonly dropped: string[] = [];
  /** 경로마다 요청이 닿기를 기다리는 쪽이다. */
  private readonly awaited = new Map<string, () => void>();
  /** 서비스의 오류 출력이다. */
  output = "";
  /** 이 테스트가 끄지 않았는데 끝난 프로세스의 종료 코드, 신호, 마지막 오류 출력이다. */
  ended = "";
  private readonly key = randomBytes(32).toString("base64");
  private readonly directory = mkdtempSync(join(tmpdir(), "fos-live-browser-"));
  private readonly site = createHttp((request, response) => {
    const path = new URL(request.url!, SHOP).pathname;
    this.requests.push(`${request.method} ${path}`);
    response.on("close", () => {
      if (!response.writableEnded)
        this.dropped.push(`${request.method} ${path}`);
    });
    this.awaited.get(path)?.();
    setTimeout(
      async () => {
        await this.held.get(path);
        const redirect = this.redirects.get(path);
        if (redirect) {
          response.writeHead(redirect.status, { location: redirect.location });
          response.end();
          return;
        }
        const attachment = this.attachments.get(path);
        if (attachment) {
          response.writeHead(200, {
            "content-type": "application/octet-stream",
            "content-disposition": `attachment; filename*=UTF-8''${encodeURIComponent(attachment.name)}`,
          });
          if (attachment.until) {
            const half = Math.floor(attachment.body.length / 2);
            response.write(attachment.body.subarray(0, half));
            void attachment.until.then(() =>
              response.end(attachment.body.subarray(half)),
            );
            return;
          }
          response.end(attachment.body);
          return;
        }
        response.writeHead(200, {
          "content-type": "text/html; charset=utf-8",
          ...(this.unstored.has(path) ? { "cache-control": "no-store" } : {}),
        });
        response.end(this.pages.get(path) ?? "<p>빈 화면</p>");
      },
      this.delays.get(path) ?? 0,
    );
  });
  /** Chromium 이 받은 파일을 두는 폴더다. 서비스에 주는 TMPDIR 에서 나온 자리와 같다. */
  readonly files = filesDirectory(this.directory);
  private disabled: string[] = [];
  private flags: string[] = [];
  private display?: string;
  private chromium!: ChildProcess;
  private service!: ChildProcess;
  /** 사람의 답을 시작 프로세스가 전했다고 알려 오면 부른다. */
  private answered = () => {};
  private dialogs?: Dialogs;
  cdpPort = 0;
  private port = 0;

  /**
   * @param disabled 더 끌 Chromium 기능의 이름이다
   * @param flags 더 줄 Chromium 실행 인자다
   * @param display 가상 디스플레이의 번호다. 주면 운영처럼 창이 있는 Chromium 으로 띄운다
   */
  static async start(
    disabled: string[] = [],
    flags: string[] = [],
    display?: string,
  ): Promise<LiveBrowser> {
    const live = new LiveBrowser();
    live.disabled = disabled;
    live.flags = flags;
    live.display = display;
    try {
      await live.open();
      return live;
    } catch (error) {
      await live.stop();
      throw error;
    }
  }

  private async open() {
    this.site.listen(0, "127.0.0.1");
    await once(this.site, "listening");
    const { port: sitePort } = this.site.address() as AddressInfo;
    this.cdpPort = await freePort();
    this.port = await freePort();
    prepareFiles(join(this.directory, "profile"), this.files);
    this.chromium = spawn(
      process.env.TEST_CHROMIUM!,
      [
        ...(this.display ? ["--ozone-platform=x11"] : ["--headless=new"]),
        PRINT_FLAG,
        "--no-sandbox",
        "--no-first-run",
        "--disable-background-networking",
        "--disable-sync",
        // 합성 화면은 http 다. https 로 올리려다 막지 않게 한다.
        // macOS 의 Chromium 은 뒤에 있는 탭의 렌더러를 가장 낮은 우선순위로 내린다. CPU 가 바쁘면 그 탭의 닫기와 스크립트가
        // 10초 넘게 멈추므로 끈다. 이미지의 Linux 에는 없는 동작이다
        `--disable-features=${["HttpsUpgrades", "HttpsFirstBalancedMode", "HttpsFirstBalancedModeAutoEnable", "MacAllowBackgroundingRenderProcesses", ...this.disabled].join(",")}`,
        "--remote-debugging-address=127.0.0.1",
        `--remote-debugging-port=${this.cdpPort}`,
        `--user-data-dir=${join(this.directory, "profile")}`,
        // 등록 도메인이 다른 이름을 둘 둔다. 다른 사이트를 끼운 화면은 렌더러가 다르다
        `--host-resolver-rules=MAP *.example.org 127.0.0.1:${sitePort},MAP *.example.net 127.0.0.1:${sitePort}`,
        ...this.flags,
        "about:blank",
      ],
      {
        env: this.display
          ? { ...process.env, DISPLAY: this.display }
          : process.env,
        stdio: ["ignore", "ignore", "pipe"],
      },
    );
    let stderr = "";
    this.chromium.stderr!.on("data", (chunk) => {
      stderr = (stderr + chunk).slice(-20_000);
    });
    this.watchEnd("Chromium", this.chromium, () => stderr);
    await this.started("Chromium", this.chromium, () =>
      fetch(`http://127.0.0.1:${this.cdpPort}/json/version`).then(
        (r) => r.ok,
        () => false,
      ),
    );
    this.dialogs = Dialogs.start(this.key, this.cdpPort);
    this.serve();
    let last = "없음";
    await this.started(
      "서비스",
      this.service,
      async () => {
        const ready = await this.call("ready", undefined).catch(() => null);
        if (ready) last = JSON.stringify(ready);
        return ready?.result?.attached === true;
      },
      () => ` 마지막 준비 답: ${last}, 오류 출력: ${this.output}`,
    );
    this.up = true;
  }

  /**
   * 띄운 프로세스가 준비될 때까지 기다린다. 뜨는 시간은 이 테스트가 보는 동작이 아니고 맥이 바쁘면 10초를 넘긴다.
   * 살아 있는 동안은 넉넉히 기다리고, 죽었으면 바로 실패한다.
   */
  private started(
    name: string,
    child: ChildProcess,
    ready: () => Promise<boolean>,
    detail = () => "",
  ) {
    return until(
      async () => {
        if (child.exitCode !== null || child.signalCode !== null) {
          await until(async () => this.ended, 1000).catch(() => {});
          throw new Error(
            `${name} 프로세스가 준비 전에 끝났다.${detail()}\n${this.ended}`,
          );
        }
        return ready();
      },
      30_000,
      () => `${name}의 준비(${detail()})`,
    );
  }

  private serve(restarted = false) {
    this.service = spawn(
      process.execPath,
      [
        fileURLToPath(
          new URL("../../service/server/server.ts", import.meta.url),
        ),
        "--port",
        String(this.port),
        "--cdp-port",
        String(this.cdpPort),
        "--allow",
        "127.0.0.1",
        ...(restarted ? ["--restarted"] : []),
      ],
      {
        // 임시 탭 장부가 다른 실행과 섞이지 않게 임시 폴더를 따로 준다
        env: { ...process.env, TMPDIR: this.directory },
        stdio: ["ignore", "ignore", "pipe", "pipe", "ipc"],
      },
    );
    const before = this.output.length;
    this.watchEnd("서비스", this.service, () => this.output.slice(before));
    this.dialogs!.bind(this.service);
    this.service.stderr!.on("data", (chunk) => (this.output += chunk));
    const key = this.service.stdio[3] as NodeJS.WritableStream;
    // 열쇠를 읽기 전에 서비스를 끄면 pipe 가 끊긴다. 그 오류가 준비가 늦어 실패한 까닭을 가리지 않게 한다
    key.on("error", () => {});
    key.end(this.key);
  }

  /** 서비스 프로세스만 죽이고 다시 띄운다. 시작 프로세스와 Chromium 은 그대로다. */
  async restart(): Promise<void> {
    this.up = false;
    await this.kill(this.service);
    this.serve(true);
    await until(() =>
      this.call("ready", undefined).then(
        () => true,
        () => false,
      ),
    );
    this.up = true;
  }

  /** 이 테스트가 끈 프로세스다. */
  private readonly killed = new WeakSet<ChildProcess>();
  /** 서비스가 준비됐는가. 뜨는 동안의 연결 거절은 끝난 것이 아니다. */
  private up = false;

  private watchEnd(name: string, child: ChildProcess, stderr: () => string) {
    child.once("exit", async (code, signal) => {
      if (this.killed.has(child)) return;
      // 오류 출력을 다 받으면 close 가 온다. 렌더러가 pipe 를 잡고 있으면 늦어 그때까지만 기다린다
      await Promise.race([once(child, "close"), pause(300)]);
      this.ended += `${name} 프로세스가 테스트 도중 끝났다. 종료 코드 ${code}, 신호 ${signal}, 마지막 오류 출력:\n${lastWords(stderr())}\n`;
    });
  }

  /** 끊긴 연결은 프로세스가 끝났다는 사건보다 먼저 온다. 잠깐 기다려 끝난 까닭을 실패 글에 담는다. */
  private async request(url: string, init?: RequestInit): Promise<Response> {
    try {
      return await fetch(url, init);
    } catch (cause) {
      if (this.up) await until(async () => this.ended, 1000).catch(() => {});
      throw this.ended ? new Error(this.ended, { cause }) : cause;
    }
  }

  private async kill(child?: ChildProcess) {
    if (!child || child.exitCode !== null || child.signalCode !== null) return;
    this.killed.add(child);
    const exited = once(child, "exit");
    child.kill("SIGKILL");
    await exited;
  }

  /** 서명한 요청 하나를 보낸다. signal 이 끝나면 답을 기다리지 않고 연결을 끊는다. */
  async call(
    operation: string,
    data?: object,
    {
      deadline = 5000,
      caller = "tool",
      signal,
    }: { deadline?: number; caller?: string; signal?: AbortSignal } = {},
  ): Promise<Answer> {
    const method = data === undefined ? "GET" : "POST";
    const body = data === undefined ? "" : JSON.stringify(data);
    const path = "/v1/" + operation;
    const response = await this.request(
      `http://127.0.0.1:${this.port}${path}`,
      {
        method,
        body: data === undefined ? undefined : body,
        signal,
        headers: this.sign({ method, path, caller, deadline, body }).headers,
      },
    );
    return (await response.json()) as Answer;
  }

  /** 저장한 값 넣기를 서명하고 봉해 보낸다. 넣었으면 결과의 상태를, 거절이면 오류 코드를 준다. */
  async fill(given: object, deadline = 20_000): Promise<string> {
    return (await this.filled(given, deadline)).status;
  }

  /** 저장한 값 넣기의 결과 전체다. 거절이면 status 가 오류 코드다. */
  async filled(
    given: object,
    deadline = 20_000,
    signal?: AbortSignal,
  ): Promise<{ status: string; reopened?: true }> {
    const request = {
      method: "POST",
      path: "/v1/secret.fill",
      caller: "login",
      deadline,
      body: "",
    };
    const { headers, body, parts } = this.sign(request, given);
    const response = await this.request(
      `http://127.0.0.1:${this.port}${request.path}`,
      { method: "POST", body, headers, signal },
    );
    const answer = (await response.json()) as Answer & { reopened?: true };
    if (!answer.ok)
      return {
        status: answer.code!,
        ...(answer.reopened ? { reopened: true } : {}),
      };
    const opened = openLogin(
      Buffer.from(this.key, "base64"),
      parts,
      "response",
      Buffer.from(JSON.stringify(answer.result)),
    );
    return opened as { status: string; reopened?: true };
  }

  /** 서비스가 이 비밀번호를 넣은 값으로 기억하게 한다. 없는 탭에 넣기를 부탁해 화면에는 넣지 않는다. */
  async remember(password: string): Promise<void> {
    const target = { ref: "e1", kind: "input", label: "비밀번호" };
    const code = await this.fill(
      {
        tabId: "0".repeat(32),
        work: "1",
        site: "example.org",
        document: "1",
        account: "tester",
        fields: [{ ...target, secret: "password" }],
        values: { password },
      },
      5000,
    );
    // 요청의 모양이 틀리면 기억하기 전에 invalid_request 로 거절된다
    if (code !== "page_changed") throw new Error(`기억하지 못했다: ${code}`);
  }

  private sign(
    request: {
      method: string;
      path: string;
      caller: string;
      deadline: number;
      body: string;
    },
    sealed?: object,
  ) {
    const parts = {
      ...request,
      time: String(Date.now()),
      deadline: String(request.deadline),
      nonce: randomBytes(12).toString("base64url"),
    };
    if (sealed)
      parts.body = JSON.stringify(
        sealLogin(Buffer.from(this.key, "base64"), parts, "request", sealed),
      );
    return {
      parts,
      body: parts.body,
      nonce: parts.nonce,
      headers: {
        [HEADERS.time]: parts.time,
        [HEADERS.deadline]: parts.deadline,
        [HEADERS.nonce]: parts.nonce,
        [HEADERS.caller]: parts.caller,
        [HEADERS.signature]: signRequest(
          authKey(Buffer.from(this.key, "base64")),
          parts,
        ),
      },
    };
  }

  /** 원격 화면을 연다. 지금 보이는 탭과 창을 알려 주고, 사람의 입력을 그 화면으로 보낸다. */
  async screen() {
    const { nonce, headers } = this.sign({
      method: "GET",
      path: STREAM_PATH,
      caller: "screen",
      deadline: 5000,
      body: "",
    });
    const key = Buffer.from(this.key, "base64");
    const sending = new StreamCodec(key, nonce, "request");
    const receiving = new StreamCodec(key, nonce, "response");
    const ws = new WebSocketClient(
      `ws://127.0.0.1:${this.port}${STREAM_PATH}`,
      { headers },
    );
    const seen = {
      tabId: "",
      generation: 0,
      dialog: undefined as { kind?: string; message?: string } | undefined,
    };
    /** 그림을 뺀 모든 사건이다. */
    const events: ScreenEvent[] = [];
    /** 입력의 순번마다 서비스가 준 결과다. */
    const results = new Map<number, string>();
    ws.on("message", (bytes: Buffer) => {
      const event = receiving.open(bytes) as ScreenEvent;
      if (event.type !== "frame") events.push(event);
      if (event.type === "ack") results.set(event.seq, event.result);
      if (event.type === "attached") {
        seen.tabId = event.tabId;
        seen.generation = event.generation;
        seen.dialog = undefined;
      } else if (event.type === "dialog")
        seen.dialog = event.open
          ? { kind: event.kind, message: event.message }
          : undefined;
    });
    await within(once(ws, "open"), () => "원격 화면 연결");
    ws.send(sending.seal({ type: "open", deadlineMs: 60_000 }));
    let seq = 0;
    const state = () =>
      `지금 보이는 탭 ${seen.tabId}, 창 ${JSON.stringify(seen.dialog)}`;
    return {
      seen,
      events,
      /** 원격 화면이 그 탭을 보여 줄 때까지 기다린다. */
      shows: (tabId: string) =>
        until(
          async () => seen.tabId === tabId,
          10_000,
          () => `원격 화면의 탭 전환(${tabId}, ${state()})`,
        ),
      /** 보이는 탭에 창이 뜰 때까지 기다린다. */
      asks: (message?: string) =>
        until(
          async () =>
            seen.dialog && (!message || seen.dialog.message === message),
          10_000,
          () => `원격 화면의 창(${message ?? "아무 글"}, ${state()})`,
        ),
      /** 입력을 보낸다. 돌려준 함수는 서비스가 그 입력을 마쳤다고 알릴 때까지 기다려 결과를 준다. */
      send: (input: ScreenInput) => {
        const sent = seq++;
        ws.send(
          sending.seal({
            type: "input",
            generation: seen.generation,
            seq: sent,
            input,
          }),
        );
        return (ms: number) =>
          until(
            async () => results.get(sent),
            ms,
            () => `${input.type} 입력의 결과(${state()})`,
          );
      },
      close: async () => {
        if (ws.readyState === WebSocketClient.CLOSED) return;
        const closed = once(ws, "close");
        ws.close();
        await within(closed, () => "원격 화면 끊기");
      },
    };
  }

  /** 돌려준 함수를 부를 때까지 그 경로의 응답을 붙잡아 둔다. */
  hold(path: string): () => void {
    const gate = Promise.withResolvers<void>();
    this.held.set(path, gate.promise);
    return () => {
      this.held.delete(path);
      gate.resolve();
    };
  }

  /** 앞으로 그 경로의 요청이 합성 사이트에 닿으면 끝난다. 요청을 일으키기 전에 불러 둔다. */
  requested(path: string): Promise<void> {
    const job = Promise.withResolvers<void>();
    this.awaited.set(path, job.resolve);
    return within(job.promise, () => `합성 사이트의 요청(${path})`);
  }

  /** 서비스를 거치지 않고 창에 스크립트를 넣는다. 사이트가 스스로 창을 띄우는 상황을 만들 때 쓴다. */
  async inject(tabId: string, expression: string): Promise<void> {
    await this.evaluate(tabId, expression);
  }

  /** 창에서 식을 실행한 값이다. */
  async evaluate(tabId: string, expression: string): Promise<unknown> {
    const ws = new WebSocket(
      `ws://127.0.0.1:${this.cdpPort}/devtools/page/${tabId}`,
    );
    const what = () =>
      `${this.ended}탭에서 식 실행(${tabId}, ${expression.slice(0, 80)})`;
    await within(once(ws, "open"), what);
    const answered = once(ws, "message");
    ws.send(
      JSON.stringify({
        id: 1,
        method: "Runtime.evaluate",
        params: { expression, userGesture: true },
      }),
    );
    const [{ data }] = await within(answered, what);
    ws.close();
    return JSON.parse(data).result?.result?.value;
  }

  async tabs(): Promise<{ id: string; url: string }[]> {
    const response = await this.request(
      `http://127.0.0.1:${this.cdpPort}/json/list`,
    );
    const targets = (await response.json()) as {
      id: string;
      url: string;
      type: string;
    }[];
    return targets.filter((target) => target.type === "page");
  }

  /** 바깥 문서와 렌더러가 다른, 그 경로를 끼운 화면의 대상 번호다. */
  async frame(path: string): Promise<string | undefined> {
    const response = await this.request(
      `http://127.0.0.1:${this.cdpPort}/json/list`,
    );
    const targets = (await response.json()) as {
      id: string;
      url: string;
      type: string;
    }[];
    return targets.find(
      ({ type, url }) => type === "iframe" && new URL(url).pathname === path,
    )?.id;
  }

  async create(url: string): Promise<string> {
    const response = await this.request(
      `http://127.0.0.1:${this.cdpPort}/json/new?${encodeURIComponent(url)}`,
      { method: "PUT" },
    );
    return ((await response.json()) as { id: string }).id;
  }

  /** 탭을 닫는다. 끼운 프레임이 띄운 창이 남은 탭을 닫으면 이미지의 Chromium 이 통째로 죽어(2026-12-22 실측) 창에 먼저 답한다. 서비스는 그런 탭을 닫지 않고 남긴다. */
  async close(tabId: string): Promise<void> {
    await this.asPerson(tabId, (id) => this.reply(tabId, id, false), false);
    await this.request(`http://127.0.0.1:${this.cdpPort}/json/close/${tabId}`);
  }

  /** 그 탭에 창이 뜰 때까지 기다린다. */
  async shown(tabId: string): Promise<void> {
    await this.asPerson(tabId, async () => {});
  }

  /** 사람이 원격 화면에서 창에 답한 것과 같다. 원격 화면이 보내는 구독과 답을 그대로 보낸다. */
  async answer(tabId: string, accept: boolean): Promise<void> {
    await this.asPerson(tabId, (id) => this.reply(tabId, id, accept));
  }

  /** 창이 닫힌 뒤에 끝난다. 닫히기 전에 탭을 닫으면 이미지의 Chromium 이 죽는다. */
  private async reply(tabId: string, id: number, accept: boolean) {
    const answered = Promise.withResolvers<void>();
    this.answered = answered.resolve;
    const answer = { type: "answer", tabId, watch: "person", id, accept };
    this.service.emit("message", answer);
    await within(answered.promise, () => `${this.ended}창의 답(${tabId})`);
  }

  /** @param wait 창이 없으면 뜰 때까지 기다린다. 아니면 하지 않고 끝낸다 */
  private async asPerson(
    tabId: string,
    work: (id: number) => Promise<void>,
    wait = true,
  ) {
    const service = this.service;
    const send = service.send.bind(service);
    const told = Promise.withResolvers<number | undefined>();
    service.send = ((
      message: Parameters<typeof send>[0] & {
        watch?: string;
        type?: string;
        dialog?: { id: number };
      },
      ...rest: []
    ) => {
      if (message.watch !== "person") return send(message, ...rest);
      if (message.type === "dialog" && (message.dialog || !wait))
        told.resolve(message.dialog?.id);
      else if (message.type === "answered") this.answered();
      return true;
    }) as typeof service.send;
    try {
      this.person(tabId, "watch");
      const id = await within(
        told.promise,
        () =>
          `${this.ended}창 구독(${tabId}). 창이 뜨지 않았거나 원격 화면이 하나뿐인 구독을 가져갔다`,
      );
      if (id !== undefined) await work(id);
      this.person(tabId, "forget");
    } finally {
      service.send = send;
    }
  }

  /** 사람이 원격 화면으로 그 탭을 보기 시작한 것과 같다. 원격 화면이 시작 프로세스에 보내는 구독을 그대로 보낸다. */
  person(tabId: string, type: "watch" | "forget"): void {
    this.service.emit("message", { type, tabId, watch: "person" });
  }

  async stop() {
    this.dialogs?.close();
    await this.kill(this.service);
    await this.kill(this.chromium);
    this.site.closeAllConnections();
    this.site.close();
    rmSync(this.directory, {
      recursive: true,
      force: true,
      maxRetries: 10,
      retryDelay: 100,
    });
  }
}
