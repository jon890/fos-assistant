// 사용자가 넣은 값과 사이트가 띄운 코드를 가린다. 사이트가 칸을 다시 그리거나 다음 문서에 같은 번호를 보이면 칸에 남긴 표시(stream-input.ts)가 사라지므로,
// 넣은 값의 지문을 잠시 기억해 같은 값은 코드로도 사진으로도 내보내지 않는다. 값과 지문은 기록하지 않는다.

import { createHmac, randomBytes } from "node:crypto";

/** 넣은 값을 기억하는 시간이다. 인증번호를 넣고 인증이 끝난 화면을 볼 때까지다. */
const KEEP_MS = 10 * 60_000;
/** 화면이 띄우는 코드의 길이다(screen-parts.ts 의 shownCode). */
const SHORTEST = 4;
const LONGEST = 10;

export class TypedCodes {
  private readonly key = randomBytes(32);
  private readonly prints = new Map<string, number>();
  private last = "";
  private lastAt = 0;
  private readonly now: () => number;
  constructor(now: () => number = Date.now) {
    this.now = now;
  }
  /** 칸에 든 값 하나를 기억한다. */
  note(value: string) {
    const code = value.replace(/[\s-]/g, "");
    if (
      code.length < SHORTEST ||
      code.length > LONGEST ||
      !/^[0-9A-Za-z]+$/.test(code)
    )
      return;
    const now = this.now();
    for (const [print, at] of this.prints)
      if (now - at > KEEP_MS) this.prints.delete(print);
    this.prints.set(this.print(code), now);
  }
  /** 원격 화면에서 친 글자다. 여러 칸에 나눠 치거나 감시를 걸기 전에 친 번호도 알도록 이어 친 글자의 끝을 길이마다 기억한다. */
  type(text: string) {
    if (this.now() - this.lastAt > KEEP_MS) this.last = "";
    this.lastAt = this.now();
    for (const char of text) {
      if (/[\s-]/.test(char)) continue;
      this.last = /[0-9A-Za-z]/.test(char)
        ? (this.last + char).slice(-LONGEST)
        : "";
      for (let size = SHORTEST; size <= this.last.length; size++)
        this.note(this.last.slice(-size));
    }
  }
  erase() {
    this.last = this.last.slice(0, -1);
  }
  has(value: string) {
    const at = this.prints.get(this.print(value.replace(/[\s-]/g, "")));
    return at !== undefined && this.now() - at <= KEEP_MS;
  }
  private print(code: string) {
    return createHmac("sha256", this.key).update(code).digest("base64");
  }
}

/** 이 서비스가 여는 브라우저 하나의 기억이다. 새 창에 넣은 번호를 앞 탭이 보이기도 해 탭으로 나누지 않는다. */
export const typedCodes = new TypedCodes();
