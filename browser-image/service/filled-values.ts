// 서버가 넣은 비밀번호를 비서에게 가는 글에서 가린다(docs/features/browser/assistant-login/design.md 의 "넣은 값 가리기").
// 사이트는 넣은 값을 오류 글이나 주소에 다시 보이기도 한다. 값은 이 서비스의 메모리에만 두고 기록하지 않는다.

/** 넣은 값을 기억하는 시간이다. 로그인을 마치고 그 일이 이어질 때까지다. */
const KEEP_MS = 60 * 60_000;
/** 이보다 짧은 값은 여느 글에도 있어 가리면 화면을 읽지 못한다. */
const SHORTEST = 4;
const HIDDEN = "[가린 값]";
/** 화면의 글이 담기는 칸이다. 요소 번호와 문서 번호처럼 서비스가 만든 값은 바꾸지 않는다. */
const TEXTS = new Set([
  "text",
  "label",
  "value",
  "selected",
  "options",
  "title",
  "siteName",
  "name",
  "message",
  "href",
  "url",
  "beforeUrl",
  "documentUrl",
  "afterUrl",
  "arrivedUrl",
]);

export class FilledValues {
  private readonly values = new Map<string, number>();
  private readonly now: () => number;
  constructor(now: () => number = Date.now) {
    this.now = now;
  }
  note(value: string) {
    if (value.length < SHORTEST) return;
    const at = this.now();
    for (const form of new Set([value, encodeURIComponent(value)]))
      this.values.set(form, at);
  }
  private kept() {
    for (const [value, at] of this.values)
      if (this.now() - at > KEEP_MS) this.values.delete(value);
    return [...this.values.keys()];
  }
  get empty() {
    return this.kept().length === 0;
  }
  /** 그 글에 넣은 값이 보이는가. */
  shown(text: string) {
    return this.kept().some((value) => text.includes(value));
  }
  /** 화면 글의 칸에서 넣은 값과 같은 글을 가린 복사본이다. 기억한 값이 없으면 받은 것을 그대로 준다. */
  mask<T>(answer: T): T {
    const values = this.kept();
    if (!values.length) return answer;
    const visit = (each: unknown, text: boolean): unknown => {
      if (typeof each === "string")
        return text
          ? values.reduce((left, value) => left.replaceAll(value, HIDDEN), each)
          : each;
      if (Array.isArray(each)) return each.map((item) => visit(item, text));
      if (!each || typeof each !== "object") return each;
      return Object.fromEntries(
        Object.entries(each).map(([key, value]) => [
          key,
          visit(value, TEXTS.has(key)),
        ]),
      );
    };
    return visit(answer, false) as T;
  }
}

/** 이 서비스가 여는 브라우저 하나의 기억이다. 다른 탭이 같은 값을 보이기도 해 탭으로 나누지 않는다. */
export const filledValues = new FilledValues();
