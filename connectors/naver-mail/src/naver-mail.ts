import type { Socket } from "node:net";
import { connect as connectTls } from "node:tls";
import type { Env } from "../../core/runtime/mcp-runtime.ts";
import {
  CALLS_MAX,
  CALLS_WINDOW_MS,
  IMAP_HOST,
  IMAP_PORT,
  STOP_MS,
} from "./constants.ts";
import { NaverMailError } from "./errors.ts";
import { ImapSession } from "./imap-session.ts";

export type NaverMailOptions = {
  env?: Env;
  /** 테스트가 로컬 대역에 붙을 때만 넘긴다. */
  connect?: () => Socket;
  now?: () => number;
};

const connectNaver = () =>
  connectTls({
    host: IMAP_HOST,
    port: IMAP_PORT,
    servername: IMAP_HOST,
    rejectUnauthorized: true,
  });

/**
 * 네이버 메일 접속의 문이다. 서버 프로세스 하나가 함께 쓴다.
 * 한 번에 하나만 접속하고, 실패해도 다시 접속하지 않는다. 네이버가 거절하거나 막으면 한동안 접속하지 않고 같은 까닭으로 답한다.
 */
export class NaverMail {
  private readonly env: Env;
  private readonly connect: () => Socket;
  readonly now: () => number;
  private calls: number[] = [];
  private stopped: { error: NaverMailError; until: number } | undefined;
  private last: Promise<unknown> = Promise.resolve();

  constructor(options: NaverMailOptions = {}) {
    this.env = options.env ?? process.env;
    this.connect = options.connect ?? connectNaver;
    this.now = options.now ?? Date.now;
  }

  use<T>(timeoutMs: number, work: (session: ImapSession) => Promise<T>) {
    const turn = this.last.then(() => this.run(timeoutMs, work));
    this.last = turn.catch(() => undefined);
    return turn;
  }

  private async run<T>(
    timeoutMs: number,
    work: (session: ImapSession) => Promise<T>,
  ) {
    const username = this.env.NAVER_MAIL_USERNAME?.trim();
    const password = this.env.NAVER_MAIL_APP_PASSWORD?.trim();
    if (!username || !password)
      throw new NaverMailError("NAVER_MAIL_UNAUTHORIZED");
    if (this.stopped && this.now() < this.stopped.until)
      throw this.stopped.error;
    this.countCall();

    const session = new ImapSession(this.connect());
    const timer = setTimeout(() => session.expire(), timeoutMs);
    try {
      await session.login(username, password);
      const result = await work(session);
      session.logout();
      return result;
    } catch (error) {
      session.close();
      if (
        error instanceof NaverMailError &&
        (error.code === "NAVER_MAIL_BLOCKED" ||
          error.code === "NAVER_MAIL_UNAUTHORIZED")
      )
        this.stopped = { error, until: this.now() + STOP_MS };
      throw error;
    } finally {
      clearTimeout(timer);
    }
  }

  private countCall() {
    const now = this.now();
    this.calls = this.calls.filter((at) => now - at < CALLS_WINDOW_MS);
    if (this.calls.length >= CALLS_MAX)
      throw new NaverMailError("NAVER_MAIL_RATE_LIMITED", undefined, {
        detail: {
          retry_after_seconds: Math.ceil(
            (this.calls[0]! + CALLS_WINDOW_MS - now) / 1000,
          ),
        },
      });
    this.calls.push(now);
  }
}
