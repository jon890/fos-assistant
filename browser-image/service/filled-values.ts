// 서버가 넣은 비밀번호를 비서에게 가는 글에서 가린다(docs/features/browser/assistant-login/design.md 의 "넣은 값 가리기").
// 사이트는 넣은 값을 오류 글이나 주소에 다시 보이기도 한다. 값은 이 서비스의 메모리에만 두고 기록하지 않는다.

import { clip } from "./targets.ts";

/** 넣은 값을 기억하는 시간이다. 로그인을 마치고 그 일이 이어질 때까지다. */
const KEEP_MS = 60 * 60_000;
/** 이보다 짧은 값은 여느 글에도 있어 가리면 화면을 읽지 못한다. */
const SHORTEST = 4;
const HIDDEN = "[가린 값]";
/** 화면이 자른 글의 뒤를 받는 길이의 단위다. 비밀번호의 정확한 길이를 화면에 알리지 않으려고 올려 맞춘다. */
const TAIL_STEP = 500;
/** 주소 안에서 가린 자리다. 빈칸이나 괄호가 있으면 Control Plane 이 웹 주소로 보지 않는다. */
const HIDDEN_IN_URL = "hidden-value";
const URLS = new Set([
  "href",
  "url",
  "beforeUrl",
  "documentUrl",
  "afterUrl",
  "arrivedUrl",
]);
/** 비서가 고른 요소와 화면을 가리키려고 요청에 되돌아오는 칸이다. */
const RETURNED = new Set([...URLS, "label", "option", "options", "rows"]);
/** 되돌릴 글을 기억하는 수다. */
const MAX_GIVEN = 5000;
/** Control Plane 이 요소 이름을 자르는 길이다(targets.ts 의 MAX_LABEL). */
const MAX_LABEL = 80;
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
  "autocomplete",
  "message",
  ...URLS,
]);

/** 그 값을 찾는 식이다. 주소에 담기며 글자마다 다르게 바뀐 꼴도 같은 값으로 본다. */
function pattern(value: string) {
  return new RegExp(
    Array.from(value)
      .map((each) => {
        const bytes = [...Buffer.from(each)]
          .map((byte) => "%" + byte.toString(16).padStart(2, "0"))
          .join("")
          .replace(/[a-f]/g, (hex) => `[${hex}${hex.toUpperCase()}]`);
        const same = each.replace(/[\\^$.*+?()[\]{}|/]/, "\\$&");
        return `(?:${same}|${bytes}${each === " " ? "|\\+" : ""})`;
      })
      .join(""),
    "gu",
  );
}

export class FilledValues {
  private readonly values = new Map<string, { at: number; found: RegExp }>();
  /** 가려서 내보낸 글의 원래 글이다. */
  private readonly given = new Map<string, string>();
  /** 자른 자리에 넣은 값이 걸린 글과, 그 값을 가린 글이다. */
  private readonly cut = new Map<string, string>();
  private readonly now: () => number;
  constructor(now: () => number = Date.now) {
    this.now = now;
  }
  note(value: string) {
    if (value.length < SHORTEST) return;
    this.values.set(value, { at: this.now(), found: pattern(value) });
  }
  private kept() {
    for (const [value, { at }] of this.values)
      if (this.now() - at > KEEP_MS) this.values.delete(value);
    if (!this.values.size) {
      this.given.clear();
      this.cut.clear();
    }
    // 긴 값부터 가린다. 짧은 값이 긴 값의 일부면 나머지 글자가 남는다
    return [...this.values]
      .sort(([one], [other]) => other.length - one.length)
      .map(([, { found }]) => found);
  }
  get empty() {
    return this.kept().length === 0;
  }
  /** 그 글에 넣은 값이 보이는가. */
  shown(text: string) {
    return this.kept().some((found) => text.search(found) >= 0);
  }
  /** 자른 자리에 걸친 값을 끝까지 보려면 그 뒤로 더 받을 글자 수다. 기억한 값이 없으면 0 이다. */
  get tail() {
    if (this.empty) return 0;
    // 주소에 담긴 꼴(%XX)이 가장 길다
    const longest = Math.max(
      ...[...this.values.keys()].map((value) => Buffer.byteLength(value) * 3),
    );
    return Math.ceil(longest / TAIL_STEP) * TAIL_STEP;
  }
  /** 화면 식의 답에서 자른 글의 뒤(cuts)를 떼고, 자른 자리에 걸친 값을 나중에 가리게 기억한다. */
  whole<T>(answer: T): T {
    const page = answer as { cuts?: [string, string][] } | null | undefined;
    if (!page?.cuts) return answer;
    for (const [long, short] of page.cuts) this.noteCut(long, short);
    delete page.cuts;
    return answer;
  }
  /** 화면에서 읽은 글을 가린 뒤 자른다. 서비스에서 화면의 글을 자르는 곳은 여기뿐이다(tests/cut-text.test.ts). */
  shorten(text: string, max: number) {
    return clip(this.mask({ text }).text, max);
  }
  private noteCut(long: string, short: string) {
    let from = short.length;
    for (const found of this.kept())
      for (const { 0: match, index } of long.matchAll(found))
        if (index < from && index + match.length > short.length) from = index;
    if (from === short.length) return;
    this.cut.set(short, short.slice(0, from) + HIDDEN);
    for (const oldest of this.cut.keys()) {
      if (this.cut.size <= MAX_GIVEN) break;
      this.cut.delete(oldest);
    }
  }
  /** 화면 글의 칸에서 넣은 값과 같은 글을 가린 복사본이다. 기억한 값이 없으면 받은 것을 그대로 준다. */
  mask<T>(answer: T): T {
    const values = this.kept();
    if (!values.length) return answer;
    const hide = (text: string, mark: string) =>
      values.reduce((left, found) => left.replace(found, mark), text);
    const visit = (each: unknown, key: string): unknown => {
      if (typeof each === "string") {
        if (!TEXTS.has(key)) return each;
        // 사이트의 이름은 비밀이 아니고, 가리면 어느 사이트인지 판정하지 못한다
        const [, site, rest] =
          (URLS.has(key) && /^(https?:\/\/[^/?#@]*)([/?#].*)?$/is.exec(each)) ||
          [];
        const masked =
          site !== undefined
            ? site + hide(rest ?? "", HIDDEN_IN_URL)
            : hide(
                this.cut.get(each) ?? each,
                URLS.has(key) ? HIDDEN_IN_URL : HIDDEN,
              );
        if (masked !== each && RETURNED.has(key)) this.remember(masked, each);
        return masked;
      }
      if (Array.isArray(each)) return each.map((item) => visit(item, key));
      if (!each || typeof each !== "object") return each;
      return Object.fromEntries(
        Object.entries(each).map(([key, value]) => [
          key,
          // 요소의 id 는 사이트가 정한 글이고, 탭과 문서의 id 는 서비스가 쓰는 번호다
          visit(value, key === "id" && "tag" in each ? "name" : key),
        ]),
      );
    };
    return visit(answer, "") as T;
  }
  private remember(masked: string, real: string) {
    for (const [from, to] of [
      [masked, real],
      [clip(masked, MAX_LABEL), clip(real, MAX_LABEL)],
    ]) {
      this.given.delete(from);
      this.given.set(from, to);
    }
    for (const oldest of this.given.keys()) {
      if (this.given.size <= MAX_GIVEN) break;
      this.given.delete(oldest);
    }
  }
  /** 가려서 내보낸 주소와 이름이 요청으로 되돌아오면 원래 글로 바꾼다. 그 뒤의 비교는 가리지 않은 화면과 같다. */
  restore<T>(request: T): T {
    if (this.empty || !this.given.size) return request;
    const visit = (each: unknown, key: string): unknown => {
      if (typeof each === "string")
        return RETURNED.has(key) ? (this.given.get(each) ?? each) : each;
      if (each && typeof each === "object") {
        const parts = each as Record<string, unknown>;
        for (const [name, value] of Object.entries(parts))
          parts[name] = visit(value, Array.isArray(each) ? key : name);
      }
      return each;
    };
    return visit(request, "") as T;
  }
}

/** 두 주소가 같은 사이트인가. site 는 지금 화면의 등록 도메인이고, 없으면 호스트가 같아야 한다. */
export function sameSite(url: string, now: string, site?: string) {
  const [to, from] = [url, now].map((each) => URL.parse(each)?.hostname);
  return (
    !!to &&
    (to === from || (!!site && (to === site || to.endsWith("." + site))))
  );
}

/** 이 서비스가 여는 브라우저 하나의 기억이다. 다른 탭이 같은 값을 보이기도 해 탭으로 나누지 않는다. */
export const filledValues = new FilledValues();
