// 사용자가 넣은 값과 사이트가 띄운 코드를 가린다. 사이트는 넣은 번호를 잠긴 칸이나 새로 그린 칸, 다음 문서에 다시 보이기도 하고,
// 번호를 넣은 칸을 코드를 띄우는 칸으로 다시 쓰기도 한다. 그래서 칸이 아니라 값으로 가린다. 넣은 값의 지문을 잠시 기억해 같은 값은
// 코드로도 사진으로도 내보내지 않는다. 값과 지문은 기록하지 않는다.

import { createHmac, randomBytes } from "node:crypto";

/** 넣은 값을 기억하는 시간이다. 인증번호를 넣고 그 일을 마칠 때까지다. */
const KEEP_MS = 60 * 60_000;
/** 이어 친 글자의 끝을 원문으로 쥐는 시간이다. 이보다 오래 쉬면 이어진 번호로 보지 않는다. */
const PAUSE_MS = 30_000;
/** 화면이 띄우는 코드의 길이다(screen-parts.ts 의 shownCode). */
const SHORTEST = 4;
const LONGEST = 10;
/** 한 번에 온 글이 이보다 길면 번호를 이어 친 것이 아니라 문자 메시지처럼 붙여넣은 글이다. 글 속의 번호 덩어리만 기억한다. */
const TYPED_AT_ONCE = 40;
/** 띄어 쓴 묶음의 일부만 이어 볼 때의 가장 짧은 길이다. 더 짧은 조각은 날짜나 시각에서도 나와 사이트가 띄운 코드를 가린다. */
const SHORTEST_PART = 6;

const plain = (value: string) => value.replace(/[\s-]/g, "").toUpperCase();

export class TypedCodes {
  private readonly key = randomBytes(32);
  private readonly prints = new Map<string, number>();
  private last = "";
  private unsureUntil = -1;
  private pause?: NodeJS.Timeout;
  private readonly now: () => number;
  constructor(now: () => number = Date.now) {
    this.now = now;
  }
  /** 칸에 든 값 하나를 기억한다. 코드가 될 수 없는 값은 넘긴다. */
  note(value: string) {
    const code = plain(value);
    if (/^(?=.*\d)[0-9A-Z]+$/.test(code)) this.keep([code]);
  }
  /** 원격 화면에서 친 글이다. 여러 칸에 나눠 치거나 감시를 걸기 전에 친 번호도 알도록 이어 친 글자의 끝을 길이마다 기억한다. */
  type(text: string) {
    clearTimeout(this.pause);
    const codes: string[] = [];
    if (text.length > TYPED_AT_ONCE) {
      this.last = "";
      for (const [word] of text.matchAll(/[0-9A-Za-z]+/g))
        if (/\d/.test(word)) codes.push(plain(word));
      // "482 913" 처럼 띄어 쓴 번호는 붙인 값으로도 기억한다
      for (const [run] of text.matchAll(/\d+(?:[\s-]\d+)+/g))
        codes.push(...neighbors(run));
    } else
      for (const char of plain(text)) {
        this.last = /[0-9A-Z]/.test(char)
          ? (this.last + char).slice(-LONGEST)
          : "";
        for (let size = SHORTEST; size <= this.last.length; size++)
          if (/\d/.test(this.last.slice(-size)))
            codes.push(this.last.slice(-size));
      }
    this.keep(codes);
    this.pause = setTimeout(() => (this.last = ""), PAUSE_MS).unref();
  }
  erase() {
    this.last = this.last.slice(0, -1);
  }
  /** 다시 뜬 서비스다. 앞 서비스가 받은 값을 모르므로 그 기억이 끝날 때까지 어떤 코드도 사이트가 띄운 것으로 보지 않는다. */
  forgotten() {
    this.unsureUntil = this.now() + KEEP_MS;
  }
  /** 사용자가 넣은 값이거나, 넣은 값인지 알 수 없는가. */
  has(value: string) {
    if (this.now() <= this.unsureUntil) return true;
    const at = this.prints.get(this.print(plain(value)));
    return at !== undefined && this.now() - at <= KEEP_MS;
  }
  private keep(codes: string[]) {
    const now = this.now();
    for (const [print, at] of this.prints)
      if (now - at > KEEP_MS) this.prints.delete(print);
    for (const code of codes)
      if (code.length >= SHORTEST && code.length <= LONGEST)
        this.prints.set(this.print(code), now);
  }
  private print(code: string) {
    return createHmac("sha256", this.key).update(code).digest("base64");
  }
}

/** "482 913 10" 처럼 번호와 다른 숫자가 이어진 글에서, 번호일 수 있는 이웃한 묶음의 값들이다. */
function neighbors(run: string) {
  const groups = run.split(/[\s-]/);
  const codes = [groups.join("")];
  for (let from = 0; from < groups.length; from++) {
    let code = groups[from]!;
    for (let next = from + 1; next < groups.length; next++) {
      code += groups[next];
      if (code.length > LONGEST) break;
      if (code.length >= SHORTEST_PART) codes.push(code);
    }
  }
  return codes;
}

/** 이 서비스가 여는 브라우저 하나의 기억이다. 새 창에 넣은 번호를 앞 탭이 보이기도 해 탭으로 나누지 않는다. */
export const typedCodes = new TypedCodes();
