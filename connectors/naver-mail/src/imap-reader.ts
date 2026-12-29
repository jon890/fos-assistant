import type { Socket } from "node:net";
import { RESPONSE_MAX_BYTES, RESPONSE_MAX_DEPTH } from "./constants.ts";
import { unavailable } from "./errors.ts";

/** IMAP 응답의 값이다. 글은 바이트를 그대로 옮긴 latin1 이고, 쓰는 쪽이 문자 집합에 맞춰 푼다. */
export type ImapValue = string | null | ImapValue[];

/** 응답 한 줄이다. `{n}` 뒤의 바이트는 `literals` 에 따로 둔다. */
export type ImapLine = { texts: string[]; literals: string[] };

/** 소켓에서 응답을 한 줄씩 읽는다. 받은 크기가 상한을 넘거나 소켓이 닫히면 오류로 끝낸다. */
export class ImapReader {
  private chunks: Buffer[] = [];
  private buffered = 0;
  private received = 0;
  private failure: Error | undefined;
  private wake: (() => void) | undefined;

  constructor(socket: Socket) {
    socket.on("data", (chunk: Buffer) => {
      this.received += chunk.length;
      if (this.received > RESPONSE_MAX_BYTES) {
        this.fail(unavailable("read", "too_large"));
        socket.destroy();
        return;
      }
      this.chunks.push(chunk);
      this.buffered += chunk.length;
      this.wake?.();
    });
    socket.on("error", () => this.fail(unavailable("read", "network")));
    socket.on("close", () => this.fail(unavailable("read", "closed")));
  }

  /** 기다리는 읽기를 이 오류로 끝낸다. 처음 오류만 남긴다. */
  fail(error: Error) {
    this.failure ??= error;
    this.wake?.();
  }

  async line(): Promise<ImapLine> {
    const line: ImapLine = { texts: [], literals: [] };
    for (;;) {
      const text = await this.textLine();
      const size = /\{(\d{1,10})\}$/.exec(text);
      if (!size) {
        line.texts.push(text);
        return line;
      }
      line.texts.push(text.slice(0, size.index));
      line.literals.push(await this.bytes(Number(size[1])));
    }
  }

  private async textLine() {
    for (;;) {
      const all = this.joined();
      const end = all.indexOf("\r\n");
      if (end >= 0) {
        this.keep(all.subarray(end + 2));
        return all.toString("latin1", 0, end);
      }
      await this.more();
    }
  }

  private async bytes(size: number) {
    if (size > RESPONSE_MAX_BYTES) throw unavailable("read", "too_large");
    while (this.buffered < size) await this.more();
    const all = this.joined();
    this.keep(all.subarray(size));
    return all.toString("latin1", 0, size);
  }

  private joined() {
    if (this.chunks.length !== 1) this.keep(Buffer.concat(this.chunks));
    return this.chunks[0]!;
  }

  private keep(rest: Buffer) {
    this.chunks = [rest];
    this.buffered = rest.length;
  }

  private async more() {
    if (this.failure) throw this.failure;
    await new Promise<void>((resolve) => (this.wake = resolve));
    this.wake = undefined;
  }
}

/** 상태 응답(`OK`, `NO`, `BAD`, `BYE`)의 낱말과 대괄호 코드다. 뒤의 글은 네이버가 쓴 글이라 읽지 않는다. */
export function statusOf(line: ImapLine) {
  const found =
    /^(\S+) (OK|NO|BAD|BYE|PREAUTH)(?= |$)(?: \[([A-Z0-9-]+)(?: ([^\]]*))?\])?/i.exec(
      line.texts[0]!,
    );
  if (!found) return undefined;
  return {
    tag: found[1]!,
    status: found[2]!.toUpperCase(),
    code: found[3]?.toUpperCase(),
    argument: found[4],
  };
}

const TOKEN = /\s+|([()])|"((?:[^"\\]|\\.)*)"|((?:[^\s()"[]|\[[^\]]*\])+)/gy;

/** 응답 한 줄을 괄호 구조로 푼다. `BODY[HEADER.FIELDS (FROM)]` 은 낱말 하나로 읽는다. */
export function parseValues(line: ImapLine): ImapValue[] {
  const root: ImapValue[] = [];
  const stack = [root];
  const add = (value: ImapValue) => stack.at(-1)!.push(value);
  line.texts.forEach((text, index) => {
    TOKEN.lastIndex = 0;
    while (TOKEN.lastIndex < text.length) {
      const token = TOKEN.exec(text);
      if (!token) throw unavailable("parse", "bad_response");
      const [, paren, quoted, atom] = token;
      if (paren === "(") {
        const list: ImapValue[] = [];
        add(list);
        stack.push(list);
        if (stack.length > RESPONSE_MAX_DEPTH)
          throw unavailable("parse", "too_deep");
      } else if (paren === ")") {
        if (stack.length === 1) throw unavailable("parse", "bad_response");
        stack.pop();
      } else if (quoted !== undefined) add(quoted.replace(/\\(.)/g, "$1"));
      else if (atom !== undefined)
        add(atom.toUpperCase() === "NIL" ? null : atom);
    }
    const literal = line.literals[index];
    if (literal !== undefined) add(literal);
  });
  if (stack.length !== 1) throw unavailable("parse", "bad_response");
  return root;
}
