import type { Socket } from "node:net";
import { blocked, NaverMailError, unavailable } from "./errors.ts";
import {
  ImapReader,
  parseValues,
  statusOf,
  type ImapLine,
  type ImapValue,
} from "./imap-reader.ts";

/** 찾을 조건이다. 날짜는 IMAP 표기(`1-Jan-2026`)로 받는다. */
export type SearchCriteria = {
  subject?: string;
  from?: string;
  since?: string;
  before?: string;
};
/** 메일 하나의 응답 칸이다. 이름은 대문자다. */
export type FetchedMail = Map<string, ImapValue>;

type Reply = {
  status: string;
  code: string | undefined;
  lines: ImapLine[];
};
type Part = string | { literal: Buffer };

const HEADERS = "BODY.PEEK[HEADER.FIELDS (FROM TO CC SUBJECT DATE)]";
/** 서버가 잠시 답하지 못한다는 코드다. 계정을 막은 것이 아니다. */
const TEMPORARY = new Set(["UNAVAILABLE", "SERVERBUG", "INUSE"]);
/** 계정이나 접속을 서버가 막았다는 코드다. */
const REFUSED = new Set(["CONTACTADMIN", "LIMIT"]);

/** 따옴표 글로 보낼 수 있는 값만 받는다. 줄바꿈이 섞여 다른 명령이 되는 것을 막는다. */
function quoted(value: string) {
  if (!/^[\x20-\x7e]*$/.test(value)) throw unavailable("send", "bad_text");
  return `"${value.replace(/["\\]/g, "\\$&")}"`;
}
const word = (value: string): Part =>
  /^[\x20-\x7e]*$/.test(value)
    ? quoted(value)
    : { literal: Buffer.from(value, "utf8") };

/**
 * 읽기만 하는 IMAP 접속이다. 보낼 수 있는 명령은 아래 메서드가 전부다.
 * 메일함은 `EXAMINE` 으로 열고 내용은 `BODY.PEEK` 로 받아 읽음 표시를 바꾸지 않는다.
 */
export class ImapSession {
  private readonly reader: ImapReader;
  private sequence = 0;
  private stage = "greeting";

  constructor(private readonly socket: Socket) {
    this.reader = new ImapReader(socket);
  }

  /** 시간이 다 됐을 때 부른다. */
  expire() {
    this.reader.fail(unavailable(this.stage, "deadline"));
    this.socket.destroy();
  }

  close() {
    this.socket.destroy();
  }

  async login(username: string, password: string) {
    const greeting = statusOf(await this.reader.line());
    this.stopIfWarned(greeting);
    if (greeting?.status !== "OK") throw unavailable("greeting", "bad_status");
    this.stage = "login";
    const { status } = await this.command([
      `LOGIN ${quoted(username)} ${quoted(password)}`,
    ]);
    if (status === "OK") return;
    throw new NaverMailError("NAVER_MAIL_UNAUTHORIZED", { stage: "login" });
  }

  /** 열 수 있는 메일함의 이름을 서버 표기 그대로 준다. */
  async folders() {
    this.stage = "list";
    const reply = this.ok(await this.command([`LIST "" "*"`]));
    return reply.lines
      .map(parseValues)
      .filter(([, kind]) => String(kind).toUpperCase() === "LIST")
      .filter(
        ([, , flags]) =>
          !Array.isArray(flags) ||
          !flags.some((flag) =>
            ["\\NOSELECT", "\\NONEXISTENT"].includes(
              String(flag).toUpperCase(),
            ),
          ),
      )
      .map((values) => values[4])
      .filter((name): name is string => typeof name === "string");
  }

  /** 메일함을 읽기 전용으로 열고 UIDVALIDITY 를 준다. 메일함이 없으면 undefined 다. */
  async examine(folder: string) {
    this.stage = "examine";
    const { status, code, lines } = await this.command([
      `EXAMINE ${quoted(folder)}`,
    ]);
    if (status === "NO") return undefined;
    if (status !== "OK" || code === "READ-WRITE")
      throw unavailable("examine", "bad_status");
    const validity = lines
      .map(statusOf)
      .find((line) => line?.code === "UIDVALIDITY")?.argument;
    if (!validity || !/^\d{1,10}$/.test(validity))
      throw unavailable("examine", "bad_response");
    return validity;
  }

  /** 조건에 맞는 메일의 UID 를 큰 것부터 준다. */
  async search(criteria: SearchCriteria) {
    this.stage = "search";
    const parts: Part[] = [];
    if (criteria.since) parts.push(` SINCE ${criteria.since}`);
    if (criteria.before) parts.push(` BEFORE ${criteria.before}`);
    if (criteria.subject) parts.push(" SUBJECT ", word(criteria.subject));
    if (criteria.from) parts.push(" FROM ", word(criteria.from));
    const unicode = parts.some((part) => typeof part !== "string");
    const reply = await this.command([
      unicode ? "UID SEARCH CHARSET UTF-8" : "UID SEARCH",
      ...parts,
    ]);
    // 한글 검색을 받지 않는 서버다. 다른 방법으로 다시 찾지 않고 모델이 기간으로 찾게 한다.
    if (unicode && reply.status !== "OK")
      throw new NaverMailError("NAVER_MAIL_SEARCH_UNSUPPORTED");
    return this.ok(reply)
      .lines.map(parseValues)
      .filter(([, kind]) => String(kind).toUpperCase() === "SEARCH")
      .flatMap((values) => values.slice(2))
      .map(Number)
      .filter((uid) => Number.isSafeInteger(uid) && uid > 0)
      .sort((a, b) => b - a);
  }

  /** 목록에 보일 머리만 받는다. */
  summaries(uids: readonly number[]) {
    return this.fetch(uids, `UID INTERNALDATE ${HEADERS}`);
  }

  /** 메일의 머리와 구조를 받는다. 본문은 받지 않는다. */
  async structure(uid: number) {
    const found = await this.fetch(
      [uid],
      `UID INTERNALDATE BODYSTRUCTURE ${HEADERS}`,
    );
    return found.get(uid);
  }

  /** 본문 조각을 앞에서부터 `maxBytes` 까지만 받는다. */
  async parts(uid: number, sections: readonly string[], maxBytes: number) {
    if (!sections.every((section) => /^\d+(\.\d+)*$/.test(section)))
      throw unavailable("fetch", "bad_section");
    const found = await this.fetch(
      [uid],
      `UID ${sections.map((section) => `BODY.PEEK[${section}]<0.${maxBytes}>`).join(" ")}`,
    );
    const mail = found.get(uid);
    return sections.map((section) => {
      const value = mail?.get(`BODY[${section}]<0>`);
      return typeof value === "string" ? value : undefined;
    });
  }

  /** 끊는다고 알린다. 답은 기다리지 않는다. */
  logout() {
    this.sequence += 1;
    this.socket.end(`A${this.sequence} LOGOUT\r\n`, () =>
      this.socket.destroy(),
    );
  }

  private async fetch(uids: readonly number[], items: string) {
    this.stage = "fetch";
    const reply = this.ok(
      await this.command([`UID FETCH ${uids.join(",")} (${items})`]),
    );
    const found = new Map<number, FetchedMail>();
    for (const line of reply.lines) {
      const [, , kind, values] = parseValues(line);
      if (String(kind).toUpperCase() !== "FETCH" || !Array.isArray(values))
        continue;
      // 다른 화면에서 메일을 열면 서버가 같은 메일의 표시만 담은 줄을 덧붙인다. 앞에서 받은 칸을 지우지 않고 합친다.
      const mail: FetchedMail = new Map();
      for (let index = 0; index + 1 < values.length; index += 2)
        mail.set(String(values[index]).toUpperCase(), values[index + 1]!);
      const uid = Number(mail.get("UID"));
      if (uids.includes(uid))
        found.set(uid, new Map([...(found.get(uid) ?? []), ...mail]));
    }
    return found;
  }

  private ok(reply: Reply) {
    if (reply.status !== "OK") throw unavailable(this.stage, "bad_status");
    return reply;
  }

  private async command(parts: readonly Part[]): Promise<Reply> {
    this.sequence += 1;
    const tag = `A${this.sequence}`;
    const lines: ImapLine[] = [];
    let text = `${tag} `;
    for (const part of parts) {
      if (typeof part === "string") {
        text += part;
        continue;
      }
      this.socket.write(`${text}{${part.literal.length}}\r\n`);
      const refused = await this.reply(tag, lines, true);
      if (refused) return refused;
      this.socket.write(part.literal);
      text = "";
    }
    this.socket.write(`${text}\r\n`);
    return (await this.reply(tag, lines, false))!;
  }

  /** 명령의 끝 응답까지 읽는다. `continuation` 이면 이어 보내라는 응답(`+`)에서 undefined 로 돌아온다. */
  private async reply(tag: string, lines: ImapLine[], continuation: boolean) {
    for (;;) {
      const line = await this.reader.line();
      if (continuation && line.texts[0]!.startsWith("+")) return undefined;
      const status = statusOf(line);
      this.stopIfWarned(status);
      if (status?.tag === tag) {
        this.stopIfRefused(status);
        return { status: status.status, code: status.code, lines };
      }
      lines.push(line);
    }
  }

  /** 계정을 막았거나 잠시 답하지 못한다는 거절은 어느 명령에서 와도, 없는 메일함이나 받지 않는 검색으로 읽지 않는다. */
  private stopIfRefused({ status, code }: { status: string; code?: string }) {
    if (status === "OK" || !code) return;
    if (TEMPORARY.has(code)) throw unavailable(this.stage, "temporary");
    if (REFUSED.has(code)) throw blocked(this.stage, "server_refused");
  }

  /** 서버가 사람에게 꼭 보이라는 경고(`ALERT`)를 주거나 먼저 끊으면 까닭을 가리지 않고 멈춘다. */
  private stopIfWarned(status: ReturnType<typeof statusOf>) {
    if (status?.code === "ALERT") throw blocked(this.stage, "server_alert");
    if (status?.status !== "BYE") return;
    if (status.code && TEMPORARY.has(status.code))
      throw unavailable(this.stage, "temporary");
    throw blocked(this.stage, "server_closed");
  }
}
