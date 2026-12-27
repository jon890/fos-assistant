// 서버가 넣은 비밀번호를 비서에게 가는 글에서 가린다(docs/features/browser/assistant-login/design.md 의 "넣은 값 가리기").
// 사이트는 넣은 값을 오류 글이나 주소에 다시 보이기도 한다. 값은 이 서비스의 메모리에만 두고 기록하지 않는다.

import { ScreenFailure } from "../server/sites.ts";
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
  "location",
  "iconUrls",
]);
/** 비서가 고른 요소와 화면, 받은 파일을 가리키려고 요청에 되돌아오는 칸이다. */
const RETURNED = new Set([
  ...URLS,
  ...["label", "option", "options", "rows", "click_key", "key", "effect"],
  "file.name",
]);
/** 되돌릴 글을 기억하는 수다. */
const MAX_GIVEN = 5000;
/** Control Plane 이 요소 이름을 자르는 길이다(targets.ts 의 MAX_LABEL). */
const MAX_LABEL = 80;
/**
 * 가리지 않고 내보내는 칸이다. 서비스가 만든 번호와 정해진 상태 값, 그림과 파일의 바이트만 적는다. 여기 없는 칸은 새로 생겨도 저절로 가린다.
 * 사이트의 글이 담기는 칸과 이름이 겹치면 앞 칸의 이름을 붙여 적는다. values 의 두 칸은 사람이 원격 화면에서 낸 값이다. 저장하려고 원문을
 * 봉인해 Control Plane 에만 넘기고, 가리면 틀린 비밀번호가 저장된다.
 */
const OURS = new Set(
  `ref was text_next passwordField commit kept_radios changed_radios.id marked document documentId tabId currentTabId openerTabIds tabs.id documents.id file.id loader parent frameId identity formIdentity
  signature timeOrigin subscription conversation connectorId service operations kind reason click_kind blocked_by payment_rule authentication_rule
  basic code status stopped state expanded host fields.host
  values.username values.password picture data dataBase64 iv ciphertext event.id event.type event.reason event.result`.split(
    /\s+/,
  ),
);
/** 요소를 다시 찾는 데 쓰는 칸이다. JSON 배열 안에 화면의 글이 들어 있어 풀어서 가린다. */
const PROOFS = new Set(["click_key", "effect"]);

/** HTML 원문에서 이름으로 바꿔 적는 글자다. 여기 없는 이름은 가리지 못한다. U+00A0 부터 U+00FF 까지의 이름은 LATIN 이 차례대로 갖는다. */
const NAMED: Record<string, string> = {
  "&": "amp",
  "<": "lt",
  ">": "gt",
  '"': "quot",
  "'": "apos",
  "!": "excl",
  "#": "num",
  $: "dollar",
  "%": "percnt",
  "(": "lpar",
  ")": "rpar",
  "*": "ast|midast",
  "+": "plus",
  ",": "comma",
  ".": "period",
  "/": "sol",
  ":": "colon",
  ";": "semi",
  "=": "equals",
  "?": "quest",
  "@": "commat",
  "[": "lsqb|lbrack",
  "\\": "bsol",
  "]": "rsqb|rbrack",
  "^": "hat",
  _: "lowbar|underbar",
  "`": "grave|diacriticalgrave",
  "{": "lcub|lbrace",
  "|": "verbar|vert|verticalline",
  "}": "rcub|rbrace",
  "~": "tilde",
  "€": "euro",
  "\t": "tab",
  "\n": "newline",
  "\u00a0": "nbsp|nonbreakingspace",
  "\u2002": "ensp",
  "\u2003": "emsp",
  "\u2004": "emsp13",
  "\u2005": "emsp14",
  "\u2007": "numsp",
  "\u2008": "puncsp",
  "\u2009": "thinsp|thinspace",
  "\u200a": "hairsp|verythinspace",
  "\u200b":
    "zerowidthspace|negativethinspace|negativeverythinspace|negativemediumspace|negativethickspace",
  "\u200c": "zwnj",
  "\u200d": "zwj",
  "\u205f": "mediumspace",
  "\u2060": "nobreak",
};
const LATIN =
  `nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil sup1
  ordm raquo frac14 frac12 frac34 iquest agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml
  eth ntilde ograve oacute ocirc otilde ouml times oslash ugrave uacute ucirc uuml yacute thorn szlig agrave aacute acirc atilde auml aring
  aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc
  uuml yacute thorn yuml`.split(/\s+/);
LATIN.forEach(
  (name, index) => (NAMED[String.fromCodePoint(0xa0 + index)] ??= name),
);
/** 브라우저가 이 번호(128~159)를 다른 글자로 읽는다. */
const OLD_NUMBERS = new Map(
  Array.from({ length: 32 }, (_, index) => [
    new TextDecoder("windows-1252").decode(new Uint8Array([128 + index])),
    128 + index,
  ]),
);
/** 화면이 줄이거나 끼워 보일 수 있는 글자다. 빈칸과 보이지 않는 글자다. */
const BLANK_LETTERS = Array.from({ length: 0x10000 }, (_, code) =>
  String.fromCharCode(code),
).filter((each) => /[\s\u00ad\u200b-\u200d\u2060]/.test(each));
const BLANK = "\\s\\u00ad\\u200b-\\u200d\\u2060";

/** 원문이 글자를 번호나 이름으로 바꿔 적은 꼴이다. */
function references(letters: string[]) {
  const codes = letters.flatMap((each) => [
    each.codePointAt(0)!,
    ...(OLD_NUMBERS.has(each) ? [OLD_NUMBERS.get(each)!] : []),
  ]);
  const names = letters.flatMap((each) => NAMED[each] ?? []);
  const hex = codes.map((code) => code.toString(16));
  return (
    `&(?:#0*(?:${codes.join("|")})(?!\\d)|#x0*(?:${hex.join("|")})(?![\\da-f])` +
    `${names.length ? `|${names.join("|")}` : ""});?`
  );
}

/** 글자 그대로와, 원문이면 번호나 이름으로 바꿔 적은 꼴이다. 원문은 바이트로 읽으므로 글자도 바이트로 찾는다. */
function letterAsIs(each: string, html: boolean) {
  const raw = (html ? Buffer.from(each).toString("latin1") : each).replace(
    /[\\^$.*+?()[\]{}|/]/,
    "\\$&",
  );
  // 바꾼 꼴을 먼저 본다. & 글자만 먼저 가리면 뒤의 이름이 남는다
  return html ? `(?:${references([each])}|${raw})` : raw;
}

/**
 * 그 글자들이 주소에 담기며 %XX 로 바뀐 꼴이다. 한 번 더 바뀐 것(%25XX)도 본다. 원문이면 % 와 숫자도 번호나 이름으로 적혔을 수 있다.
 * 앞이 같은 꼴은 묶는다. 나란히 늘어놓으면 빈칸이 이어진 긴 글에서 느리다.
 */
function percented(letters: string[], html: boolean): string {
  const as = (text: string) =>
    Array.from(text, (one) => letterAsIs(one, html)).join("");
  const join = (rows: number[][]): string => {
    const next = new Map<number, number[][]>();
    for (const [byte, ...rest] of rows)
      next.set(byte!, [...(next.get(byte!) ?? []), rest]);
    const each = [...next].map(
      ([byte, rests]) =>
        as(byte.toString(16).padStart(2, "0")) +
        (rests[0]!.length ? join(rests) : ""),
    );
    return `${as("%")}(?:${as("25")})?(?:${each.join("|")})`;
  };
  return join(letters.map((each) => [...Buffer.from(each)]));
}

/**
 * 글자 하나를 화면, 주소, 문서 원문이 적을 수 있는 모든 꼴이다. 화면의 글과 원문이 이 규칙 하나를 함께 쓴다. 새 꼴은 여기에만 더한다.
 */
function written(each: string, html: boolean) {
  // 화면이 대소문자를 바꿔 보인 글자는 번호도 다르다
  const cases = new Set(
    [each, each.toLowerCase(), each.toUpperCase()].filter(
      (one) => Array.from(one).length === 1,
    ),
  );
  const forms = [...cases].flatMap((one) => [
    letterAsIs(one, html),
    percented([one], html),
  ]);
  // 역슬래시는 주소가 / 로 바꾼다
  if (each === "\\") forms.push(letterAsIs("/", html));
  // % 글자는 %25 를 먼저 본다. 그대로만 먼저 가리면 뒤의 25 가 남는다
  return `(?:${(each === "%" ? forms.reverse() : forms).join("|")})`;
}

/**
 * 빈칸을 글자 그대로나, 원문이면 바이트와 번호나 이름으로 적은 꼴이다. 한 바이트짜리 \u00a0 은 옛 문자 집합의 원문에 있다. 두 바이트로 적은
 * 빈칸의 뒤 바이트를 따로 빈칸으로 보면 이어진 빈칸의 자리마다 처음부터 다시 찾는다.
 */
const blankAsIs = (html: boolean, more = "") =>
  html
    ? `[\\t-\\r ${more}]|(?<!\\xc2)[\\xa0\\xad]|${references([...BLANK_LETTERS, ...more])}|` +
      BLANK_LETTERS.filter((each) => each > "\u007f")
        .map((each) => Buffer.from(each).toString("latin1"))
        .join("|")
    : `[${BLANK}${more}]`;
/** 빈칸 하나를 적을 수 있는 모든 꼴이다. 주소의 양식은 + 로도 적는다. */
const blankOf = (html: boolean) =>
  `(?:${blankAsIs(html, "+")}|${percented([...BLANK_LETTERS, "+"], html)})`;
const BLANK_IN_TEXT = blankOf(false);
const BLANK_IN_HTML = blankOf(true);
/** 값의 글자 사이에 화면이 끼울 수 있는 빈칸이다. + 와 %XX 는 글자로 보인다. */
const GAP_IN_TEXT = `(?:${blankAsIs(false)})*`;
const GAP_IN_HTML = `(?:${blankAsIs(true)})*`;
/**
 * 값에서 빈칸으로 다루는 묶음이다. 빈칸을 바꿔 적은 꼴(+, %20)이 빈칸 옆에 있으면 함께 묶는다. 나누면 이어진 빈칸을 어느 쪽이 갖는지 모두 해 보느라
 * 긴 글에서 서비스가 멈춘다.
 */
const BLANKS = new RegExp(`${BLANK_IN_TEXT}+`, "giu");

/**
 * 그 값을 찾는 식이다. 글자마다 written 이 만든 꼴을 찾고, 화면이 대소문자나 빈칸을 바꿔 보인 꼴도 같은 값으로 본다.
 * html 이면 바이트로 읽은 HTML 원문에서 찾는 식이다.
 *
 * 이웃한 두 조각이 같은 글자를 나눠 갖지 않게 만든다. 그래야 긴 글에서도 걸리는 시간이 길이에 비례한다.
 */
function pattern(value: string, html = false) {
  const blank = html ? BLANK_IN_HTML : BLANK_IN_TEXT;
  // 숫자는 띄어 쓴 다른 번호와 겹치기 쉬워 붙은 것만 찾는다
  const between = /^\d+$/.test(value) ? "" : html ? GAP_IN_HTML : GAP_IN_TEXT;
  const word = (text: string) =>
    Array.from(text, (each) => written(each, html)).join(between);
  let source = "";
  let end = 0;
  for (const { 0: run, index } of value.matchAll(BLANKS)) {
    if (!new RegExp(`[${BLANK}]`, "u").test(run)) continue;
    source += word(value.slice(end, index));
    // 값이 빈칸으로 시작하면 이어진 빈칸의 첫 자리에서만 찾는다
    // 이어진 빈칸은 한 번에 모두 갖는다. 뒤가 맞지 않을 때 하나씩 되돌아보면 긴 글에서 느리다
    source += `${index ? "" : `(?<!${blank})`}(?=(?<blank${index}>${blank}+))\\k<blank${index}>`;
    end = index + run.length;
  }
  return new RegExp(source + word(value.slice(end)), "giu");
}

/** 숫자뿐인 값은 더 긴 번호나 금액의 일부일 때 가리지 않는다. 가리면 화면의 금액을 잘못 읽는다. 주소가 바꿔 적은 글자(%80)의 끝 숫자는 세지 않는다. */
const alone = (value: string, found: RegExp) =>
  /^\d+$/.test(value)
    ? new RegExp(
        `(?<!(?<!%[\\da-f])\\d|\\d[.,])${found.source}(?!\\d|[.,]\\d)`,
        found.flags,
      )
    : found;

export class FilledValues {
  private readonly values = new Map<
    string,
    { at: number; found: RegExp; wide: RegExp; html: RegExp }
  >();
  /** 가려서 내보낸 글의 원래 글이다. 한 답에서 원래 글이 둘 이상이면 어느 것인지 알 수 없어 null 이다. */
  private readonly given = new Map<string, string | null>();
  /** 지금 화면의 가린 주소와 원래 주소다. 화면의 링크가 같은 값을 다른 표기로 담아도 이 주소는 하나다. */
  private current: [string, string] | undefined;
  /** 자른 자리에 넣은 값이 걸린 글과, 그 값을 가린 글이다. */
  private readonly cut = new Map<string, string>();
  private readonly now: () => number;
  constructor(now: () => number = Date.now) {
    this.now = now;
  }
  note(value: string) {
    if (value.length < SHORTEST) return;
    const wide = pattern(value);
    this.values.set(value, {
      at: this.now(),
      found: alone(value, wide),
      wide,
      html: alone(value, pattern(value, true)),
    });
  }
  private kept() {
    for (const [value, { at }] of this.values)
      if (this.now() - at > KEEP_MS) this.values.delete(value);
    if (!this.values.size) {
      this.given.clear();
      this.cut.clear();
      this.current = undefined;
    }
    // 긴 값부터 가린다. 짧은 값이 긴 값의 일부면 나머지 글자가 남는다
    return [...this.values]
      .sort(([one], [other]) => other.length - one.length)
      .map(([, { found }]) => found);
  }
  get empty() {
    return this.kept().length === 0;
  }
  /** 사진에 담길 글에 넣은 값이 보이는가. 떨어진 자리의 글이 이어 붙어 오므로 다른 숫자에 붙은 것도 본다. */
  shown(text: string) {
    return (
      !this.empty &&
      [...this.values.values()].some(({ wide }) => text.search(wide) >= 0)
    );
  }
  /** 자른 자리에 걸친 값을 끝까지 보려면 그 뒤로 더 받을 글자 수다. 기억한 값이 없으면 0 이다. */
  get tail() {
    if (this.empty) return 0;
    // 주소에 담긴 꼴(%25XX)이 가장 길다
    const longest = Math.max(
      ...[...this.values.keys()].map((value) => Buffer.byteLength(value) * 5),
    );
    return Math.ceil(longest / TAIL_STEP) * TAIL_STEP;
  }
  /**
   * 화면 식의 답을 처음 받는 곳이다. 화면이 자르거나 바꾼 글은 원문과 함께 온다(cuts). 원문에 있던 값이 자르거나 바꾼 글에서 조각으로
   * 남으면 그 글을 나중에 가리게 기억한다.
   */
  whole<T>(answer: T): T {
    const page = answer as { cuts?: [string, string][] } | null | undefined;
    if (!page?.cuts) return answer;
    for (const [real, given] of page.cuts) this.noteCut(real, given);
    delete page.cuts;
    return answer;
  }
  /** 화면에서 읽은 글을 가린 뒤 자른다. */
  shorten(text: string, max: number) {
    return clip(this.mask({ text }).text, max);
  }
  private noteCut(real: string, given: string) {
    let hidden = this.cut.has(real) ? HIDDEN : undefined;
    if (real.startsWith(given)) {
      let from = given.length;
      for (const found of this.kept())
        for (const { 0: match, index } of real.matchAll(found))
          if (index < from && index + match.length > given.length) from = index;
      if (from < given.length) hidden ??= given.slice(0, from) + HIDDEN;
    } else if (
      this.kept().some(
        (found) =>
          [...real.matchAll(found)].length > [...given.matchAll(found)].length,
      )
    )
      hidden = HIDDEN;
    if (hidden === undefined) return;
    this.cut.set(given, hidden);
    for (const oldest of this.cut.keys()) {
      if (this.cut.size <= MAX_GIVEN) break;
      this.cut.delete(oldest);
    }
  }
  /** 서비스 밖으로 나가는 답의 모든 글에서 넣은 값을 가린 복사본이다(OURS 만 뺀다). 기억한 값이 없으면 받은 것을 그대로 준다. */
  mask<T>(answer: T): T {
    const values = this.kept();
    if (!values.length) return answer;
    const hide = (text: string, mark: string) =>
      values.reduce((left, found) => left.replace(found, mark), text);
    const text = (each: string, address: boolean) => {
      // 사이트의 이름은 비밀이 아니고, 가리면 어느 사이트인지 판정하지 못한다
      const [, site, rest] =
        (address && /^(https?:\/\/[^/?#@]*)([/?#].*)?$/is.exec(each)) || [];
      return site !== undefined
        ? site + hide(rest ?? "", HIDDEN_IN_URL)
        : hide(this.cut.get(each) ?? each, address ? HIDDEN_IN_URL : HIDDEN);
    };
    const proof = (each: string): string => {
      const [, kind, list] = /^([a-z]+:)?(\[.*\])$/s.exec(each) ?? [];
      let parts: unknown;
      try {
        parts = JSON.parse(list ?? "");
      } catch {
        return text(each, false);
      }
      const inside = (part: unknown): unknown =>
        Array.isArray(part)
          ? part.map(inside)
          : typeof part === "string"
            ? /^[a-z]+:\[/.test(part)
              ? proof(part)
              : text(part, /^https?:/i.test(part))
            : part;
      return (kind ?? "") + JSON.stringify(inside(parts));
    };
    const reals = new Map<string, Set<string>>();
    let read = false;
    const visit = (each: unknown, key: string, above: string): unknown => {
      if (typeof each === "string") {
        if (OURS.has(key) || OURS.has(`${above}.${key}`)) return each;
        if (key === "htmlBase64") return this.maskBytes(each);
        const masked = PROOFS.has(key)
          ? proof(each)
          : text(each, URLS.has(key));
        if (
          masked !== each &&
          (RETURNED.has(key) || RETURNED.has(`${above}.${key}`))
        ) {
          if (key === "url" && above === "page") this.current = [masked, each];
          const add = (from: string, to: string) =>
            reals.set(from, (reals.get(from) ?? new Set()).add(to));
          add(masked, each);
          // 다른 파일이 같은 이름으로 가려지면 어느 것인지 알 수 없다
          const before = this.given.get(masked);
          if (key === "name" && before) add(masked, before);
          if (masked.length > MAX_LABEL)
            add(clip(masked, MAX_LABEL), clip(each, MAX_LABEL));
        }
        return masked;
      }
      if (Array.isArray(each)) {
        return each.map((item) => visit(item, key, above));
      }
      if (!each || typeof each !== "object") return each;
      const page = each as Record<string, unknown>;
      // 찾아 읽거나 일부만 담은 답으로는 이름이 하나뿐인지 알 수 없다
      read ||=
        Array.isArray(page.elements) && !page.find && !page.elements_truncated;
      return Object.fromEntries(
        Object.entries(each).map(([name, value]) => [
          name,
          visit(value, name, key),
        ]),
      );
    };
    const masked = visit(answer, "", "") as T;
    this.remember(reals, read);
    return masked;
  }
  /** 문서 원문은 문자 집합을 모르므로 바이트로 찾아 가린다. */
  private maskBytes(base64: string) {
    let bytes = Buffer.from(base64, "base64").toString("latin1");
    for (const [, { html }] of [...this.values].sort(
      ([one], [other]) => other.length - one.length,
    ))
      bytes = bytes.replace(html, HIDDEN_IN_URL);
    return Buffer.from(bytes, "latin1").toString("base64");
  }
  /** read 는 화면의 요소를 모두 다시 읽은 답인가이다. 후보가 둘이던 글은 다시 읽어야 하나로 정해진다. */
  private remember(reals: Map<string, Set<string>>, read: boolean) {
    for (const [from, found] of reals) {
      const unsure = found.size > 1 || (!read && this.given.get(from) === null);
      this.given.delete(from);
      this.given.set(from, unsure ? null : [...found][0]);
    }
    for (const oldest of this.given.keys()) {
      if (this.given.size <= MAX_GIVEN) break;
      this.given.delete(oldest);
    }
  }
  /**
   * 가려서 내보낸 주소와 이름이 요청으로 되돌아오면 원래 글로 바꾼다. 그 뒤의 비교는 가리지 않은 화면과 같다. 원래 글의 후보가 둘 이상이면
   * 고르지 않고 거절해, 비서가 화면을 다시 읽게 한다.
   *
   * @param above 요청이 가리키는 것의 칸이다. 받은 파일의 요청은 file 이다
   */
  restore<T>(request: T, above = ""): T {
    if (this.empty || !this.given.size) return request;
    const visit = (each: unknown, key: string): unknown => {
      if (typeof each === "string") {
        if (key === "documentUrl" && this.current?.[0] === each)
          return this.current[1];
        const real =
          RETURNED.has(key) || RETURNED.has(`${above}.${key}`)
            ? this.given.get(each)
            : undefined;
        if (real === null) throw new ScreenFailure("page_changed");
        return real ?? each;
      }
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
