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
import { NaverMailError, waiting } from "./errors.ts";
import { FolderRefs } from "./folder-refs.ts";
import { hideConnectionSecrets } from "./hide-secrets.ts";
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
 * 한 번에 하나만 접속하고, 실패해도 다시 접속하지 않는다. 네이버가 거절하거나 막으면 한동안 접속하지 않고 멈춘 까닭과 남은 시간으로 답한다.
 */
export class NaverMail {
  private readonly env: Env;
  private readonly connect: () => Socket;
  readonly now: () => number;
  private calls: number[] = [];
  private stopped: { reason: string; until: number } | undefined;
  private last: Promise<unknown> = Promise.resolve();
  private readonly folderRefs = new FolderRefs();

  constructor(options: NaverMailOptions = {}) {
    this.env = options.env ?? process.env;
    this.connect = options.connect ?? connectNaver;
    this.now = options.now ?? Date.now;
  }

  /** 성공 응답을 내보내기 전에 연결 아이디와 애플리케이션 비밀번호를 `[가림]`으로 바꾼다. */
  hideSecrets<T>(value: T) {
    return hideConnectionSecrets(value, this.connectionSecrets());
  }

  /** 목록에 넣을 메일함이다. name 은 아직 가리기 전이고, 응답 직전에 hideSecrets 가 가린다. */
  folderEntries(names: readonly string[]) {
    return this.folderRefs.entries(names, this.connectionSecrets());
  }

  /** folder 인자를 열 IMAP 이름과, 응답에 넣어도 연결 값이 남지 않는 ref 로 바꾼다. */
  resolveFolder(argument: string) {
    return this.folderRefs.resolve(argument, this.connectionSecrets());
  }

  private connectionSecrets() {
    return {
      username: this.env.NAVER_MAIL_USERNAME?.trim() ?? "",
      password: this.env.NAVER_MAIL_APP_PASSWORD?.trim() ?? "",
    };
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
    // 그사이 사용자가 네이버에서 고쳤을 수 있어 또 거절당한 것처럼 답하지 않는다.
    if (this.stopped && this.now() < this.stopped.until)
      throw waiting("NAVER_MAIL_PAUSED", this.stopped.until - this.now(), {
        reason: this.stopped.reason,
      });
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
        this.stopped = {
          reason: String(error.detail?.reason ?? "login_refused"),
          until: this.now() + STOP_MS,
        };
      throw error;
    } finally {
      clearTimeout(timer);
    }
  }

  private countCall() {
    const now = this.now();
    this.calls = this.calls.filter((at) => now - at < CALLS_WINDOW_MS);
    if (this.calls.length >= CALLS_MAX)
      throw waiting(
        "NAVER_MAIL_RATE_LIMITED",
        this.calls[0]! + CALLS_WINDOW_MS - now,
      );
    this.calls.push(now);
  }
}
