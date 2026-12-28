// 모의 가게만 열 수 있는 Chromium 을 띄운다. 디버깅 포트를 열지 않고 pipe 로 부린다.
import { spawn, type ChildProcess } from "node:child_process";
import { once } from "node:events";
import { existsSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Readable, Writable } from "node:stream";

import { HOSTS } from "./screens.ts";

/** 이 머신의 Chromium 이다. 다른 자리에 있으면 `TEST_CHROMIUM` 으로 준다. */
export const CHROMIUM = [
  process.env.TEST_CHROMIUM ?? "",
  "/opt/pw-browsers/chromium",
  "/usr/bin/google-chrome",
  "/usr/bin/chromium",
  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
].find((file) => existsSync(file));

/** 가게의 호스트만 열고 그 인증서만 믿게 하는 인자다. 실행기가 붙이는 비서의 브라우저도 같은 인자를 쓴다. */
export function storeOnlyFlags(store: {
  address: string;
  port: number;
  spki: string;
}): string[] {
  const own = Object.values(HOSTS).map(
    (host) => `MAP ${host} ${store.address}:${store.port}`,
  );
  return [
    // 가게 밖의 이름과 주소는 찾지 못한다. 환경의 프록시로도 나가지 않는다
    "--no-proxy-server",
    `--host-resolver-rules=${[...own, "MAP * ~NOTFOUND"].join(",")}`,
    // 이 브라우저만 이번 실행의 인증서를 믿는다
    `--ignore-certificate-errors-spki-list=${store.spki}`,
    // 쓰던 프로필의 디스크 캐시에 남은 실제 사이트의 화면은 네트워크 없이도 열린다. 캐시를 읽지도 쓰지도 않는다
    "--disk-cache-dir=/dev/null",
  ];
}

/** 명령에 답하기 전에 그 창이 닫혔을 때의 오류다. */
export const CLOSED = "창이 닫혔다";

/** 이름 풀이를 막은 주소를 열었을 때의 오류다. */
export const BLOCKED = "net::ERR_NAME_NOT_RESOLVED";

export type Params = Record<string, unknown>;
type Message = {
  id?: number;
  sessionId?: string;
  method?: string;
  params?: Params;
  result?: Params;
  error?: { message: string };
};

/** 명령 하나의 답을 기다리는 시간이다. 평소에는 몇 초 안에 답한다. */
const ANSWER_MS = 20_000;

export class Chromium {
  readonly closed: Promise<unknown>;
  /** 브라우저가 알리는 일을 받는다. */
  heard: (method: string, params: Params, sessionId?: string) => void =
    () => {};
  private readonly process: ChildProcess;
  private readonly profile: string;
  /** 받은 프로필은 부른 쪽이 치운다. */
  private readonly ownProfile: boolean;
  private readonly waiting = new Map<
    number,
    { answer: (message: Message) => void; session?: string }
  >();
  private lastId = 0;
  private readonly answerMs: number;
  /** 답이 없어 껐으면, 처음 답하지 않은 명령이다. */
  private silent?: string;
  private rest = "";

  constructor(
    flags: string[],
    {
      program = CHROMIUM,
      profile,
      answerMs = ANSWER_MS,
    }: { program?: string; profile?: string; answerMs?: number } = {},
  ) {
    if (!program)
      throw new Error("Chromium 이 없다. 있는 자리를 TEST_CHROMIUM 으로 준다");
    this.answerMs = answerMs;
    this.ownProfile = profile === undefined;
    this.profile =
      profile ?? mkdtempSync(join(tmpdir(), "mock-store-browser-"));
    this.process = spawn(
      program,
      [
        ...(process.getuid?.() === 0 || process.env.CI ? ["--no-sandbox"] : []),
        "--no-first-run",
        "--no-default-browser-check",
        "--disable-background-networking",
        "--disable-component-update",
        "--disable-sync",
        `--user-data-dir=${this.profile}`,
        "--remote-debugging-pipe",
        ...flags,
        "about:blank",
      ],
      { stdio: ["ignore", "ignore", "ignore", "pipe", "pipe"] },
    );
    this.closed = once(this.process, "exit").finally(() => {
      for (const { answer } of this.waiting.values())
        answer({ error: { message: "Chromium 이 꺼졌다" } });
      this.waiting.clear();
    });
    this.closed.catch(() => {});
    (this.process.stdio[3] as Writable).on("error", () => {});
    (this.process.stdio[4] as Readable)
      .setEncoding("utf-8")
      .on("data", (text: string) => this.read(text));
  }

  /** 가게 밖의 주소가 실제로 막히는지 먼저 열어 본다. 막히지 않으면 끄고 던진다. */
  static async start(
    store: { port: number; controlPort: number; spki: string },
    ...flags: string[]
  ): Promise<Chromium> {
    return Chromium.checked(store, flags);
  }

  /** 시작하다 꺼지거나 답이 없는 Chromium 은 한 번만 더 띄운다. 여기서 나온 오류는 다시 띄워도 같으므로 부른 쪽이 되풀이하지 않는다. */
  static async checked(
    store: { port: number; controlPort: number; spki: string },
    flags: string[],
    options: { program?: string; answerMs?: number } = {},
  ): Promise<Chromium> {
    for (let again = true; ; again = false) {
      const browser = new Chromium(
        [...storeOnlyFlags({ ...store, address: "127.0.0.1" }), ...flags],
        options,
      );
      try {
        // 조종 입구는 틀림없이 떠 있는 주소다. 이것이 열리지 않아야 막는 규칙이 살아 있는 것이다
        const problem = await browser.tryOpen(
          `http://127.0.0.1:${store.controlPort}/ledger`,
        );
        if (problem !== BLOCKED)
          throw new Error(
            `가게 밖의 주소가 막히지 않았다: ${problem ?? "열렸다"}`,
          );
        return browser;
      } catch (error) {
        // 스스로 꺼졌거나 답이 없어 끈 것만 다시 띄운다. 끄기 전에 봐야 지금 끄는 것과 가려진다
        const died = browser.gone;
        await browser.stop();
        if (!died || !again) throw error;
      }
    }
  }

  /** 스스로 꺼졌거나 답이 없어 끈 뒤인지다. 뒤의 명령은 모두 실패하므로 새로 띄워야 한다. */
  get gone(): boolean {
    return this.process.exitCode !== null || this.process.signalCode !== null;
  }

  /** 새 탭에서 주소를 열어 보고 닫는다. 열리면 `undefined`, 아니면 Chromium 의 오류 이름을 돌려준다. */
  async tryOpen(url: string): Promise<string | undefined> {
    const { targetId } = await this.send("Target.createTarget", {
      url: "about:blank",
    });
    const { sessionId } = await this.send("Target.attachToTarget", {
      targetId,
      flatten: true,
    });
    const { errorText } = await this.send(
      "Page.navigate",
      { url },
      sessionId as string,
    );
    await this.send("Target.closeTarget", { targetId });
    return errorText as string | undefined;
  }

  /** 스스로 끝나게 하고, 5초 안에 끝나지 않으면 강제로 끈다. 감싼 스크립트를 바로 죽이면 안쪽 브라우저가 남는다. */
  async stop(): Promise<void> {
    if (!this.gone) {
      const late = setTimeout(() => this.process.kill("SIGKILL"), 5_000);
      await this.send("Browser.close").catch(() => {});
      await this.closed;
      clearTimeout(late);
    }
    if (!this.ownProfile) return;
    rmSync(this.profile, {
      recursive: true,
      force: true,
      maxRetries: 10,
      retryDelay: 100,
    });
  }

  async send(
    method: string,
    params: Params = {},
    sessionId?: string,
  ): Promise<Params> {
    // 꺼진 브라우저는 답하지 않으므로 기다리면 끝나지 않는다
    if (this.gone)
      throw this.silent
        ? this.unanswered(method)
        : new Error(`${method}: Chromium 이 꺼졌다`);
    const id = ++this.lastId;
    const answer = Promise.withResolvers<Message>();
    this.waiting.set(id, { answer: answer.resolve, session: sessionId });
    const pipe = this.process.stdio[3] as Writable;
    pipe.write(`${JSON.stringify({ id, method, params, sessionId })}\0`);
    // 답하지 않는 Chromium 은 기다려도 끝나지 않아 검사 전체를 붙든다. 끄면 기다리던 명령이 모두 실패한다
    const late = setTimeout(() => this.kill(method), this.answerMs);
    const { result, error } = await answer.promise;
    clearTimeout(late);
    if (this.silent) throw this.unanswered(method);
    if (error) throw new Error(`${method}: ${error.message}`);
    return result ?? {};
  }

  /** 뒤따른 명령의 실패에도 처음 답하지 않은 명령을 남긴다. 없으면 정리하던 명령의 이름만 보인다. */
  private unanswered(method: string): Error {
    const late = `Chromium 이 ${this.answerMs / 1000}초 안에 답하지 않는다`;
    return new Error(
      method === this.silent
        ? `${method}: ${late}`
        : `${method}: 앞의 ${this.silent} 에 ${late}`,
    );
  }

  /** 닫힌 창에 보낸 명령에는 Chromium 이 답하지 않는다. 답이 없는 브라우저로 보아 끄지 않게 바로 실패시킨다. */
  private detached(session: string): void {
    for (const [id, one] of this.waiting)
      if (one.session === session) {
        this.waiting.delete(id);
        one.answer({ id, error: { message: CLOSED } });
      }
  }

  private kill(method: string): void {
    this.silent ??= method;
    this.process.kill("SIGKILL");
    // 감싼 스크립트의 안쪽 브라우저가 남아 pipe 를 쥐고 있어도 기다리지 않는다
    for (const stream of this.process.stdio) stream?.destroy();
  }

  private read(text: string): void {
    const parts = (this.rest + text).split("\0");
    this.rest = parts.pop()!;
    for (const part of parts) {
      const message = JSON.parse(part) as Message;
      if (message.id !== undefined) {
        this.waiting.get(message.id)?.answer(message);
        this.waiting.delete(message.id);
      } else {
        if (message.method === "Target.detachedFromTarget")
          this.detached(message.params?.sessionId as string);
        this.heard(message.method!, message.params ?? {}, message.sessionId);
      }
    }
  }
}
