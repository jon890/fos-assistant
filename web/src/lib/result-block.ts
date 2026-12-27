/**
 * 에이전트가 결론 문장 뒤에 둔 `<result>` 블록을 읽어 결과 카드로 그릴 모양으로 바꾼다.
 *
 * 형식은 Control Plane 이 모든 실행의 공통 지시에 적어 준다(「정리된 결과」 절, `InstructionCatalog.RESULT_BLOCK`). 두 곳이 같은 형식을 말해야 한다.
 * 결정과 기각한 대안은 ADR-20261203 / result-block 이, 칸과 상한은 warm-companion 설계의 "결과 블록(PR3)" 이 갖는다.
 * 서버 짝은 backend `AnswerBlocks` 다. 아침 브리핑의 멈춘 일 줄을 고칠 때 같은 규칙으로 읽는다(resume-yesterday 설계 DECISION3).
 * 사례 표 `test/fixtures/result-block.json` 을 두 쪽 테스트가 함께 읽는다.
 * 항목의 `resume` 속성은 서버가 아침 브리핑의 멈춘 일 줄에 적는 항목 번호다. 화면은 그 줄에 [이어 하기] 단추를 그린다(resume-yesterday 설계 「화면(PR2)」).
 *
 * 에이전트의 답은 믿지 않는 글이다(ADR-009). `<ask>` 처럼 정해 둔 모양만 글자로 골라낸다.
 * 합계와 값은 에이전트가 쓴 글자 그대로 보인다. 화면은 더하거나 금액을 해석하지 않는다.
 */
import { emojiOf, readAttributes, unescape } from "./block-text.ts";

export type ResultItem = {
  label: string;
  note: string | null;
  value: string | null;
  emoji: string | null;
  /** http 나 https 주소. 없거나 규칙에 어긋나면 null 이다. 상한을 넘으면 자르지 않고 null 이다 */
  href: string | null;
  /** 멈춘 일 줄의 항목 번호(`r` 뒤 숫자). 모양이 다르거나 없으면 null 이다 */
  resume: string | null;
  /**
   * 모델이 고른 상품 사진의 https 주소다(result-photo 스펙). 없거나 https 가 아니거나 상한을 넘으면 null 이다.
   * 화면은 이 주소를 직접 열지 않고 서버 경로로 받는다. 서버가 같은 글자를 답에서 다시 찾으므로 자르거나 바꾸지 않는다.
   */
  image: string | null;
};
export type ResultBlock = {
  title: string;
  focus: "list" | "total" | null;
  total: string | null;
  delta: string | null;
  /** `delta` 가 있을 때만 있다 */
  since: string | null;
  items: ResultItem[];
};

/**
 * 결과마다 에이전트가 적은 질문의 요점을 카드 모양으로 바꾼다(warm-companion 스펙 DECISION4).
 *
 * - `list`: 앞 5건을 먼저 보여 주고 전체 합계는 목록 아래에 작게 한 번
 * - `receipt`: 합계를 크게, 그 아래 항목 줄과 합계 줄
 * - `folded`: 결론 금액과 "내역 N건" 이 보이고 누르면 항목이 펼쳐진다
 * - `lines`: 이모지 동그라미와 이름, 한 문장의 줄 목록
 */
export type ResultLayout = "list" | "receipt" | "folded" | "lines";

export const RESULT_OPEN = /^<result((?:\s+[a-z]+="[^"]*")*)\s*>$/;
export const RESULT_CLOSE = "</result>";

const ITEM = /^<item((?:\s+[a-z]+="[^"]*")*)\s*>(.*)<\/item>$/;
const RESUME = /^r[0-9]{1,3}$/;
const MAX_ITEMS = 50;
export const RESULT_LIST_PREVIEW_ITEMS = 5;
const MAX_RECEIPT_ITEMS = 5;

/** 글 칸은 넘으면 자른다. 설명 한 줄 때문에 매일 아침의 브리핑 카드가 통째로 코드 블록이 되지 않게 한다. 주소에는 적용하지 않는다 */
const TEXT_LIMITS = { title: 60, since: 20, label: 120, note: 160 } as const;
/**
 * 주소 상한이다. 넘으면 자르지 않고 링크를 뺀다. 서버 {@code ResultItemLink.MAX_HREF} 와 같고, 발견의 sourceUrl 상한과도 같다.
 * 이름 전체가 `[글](주소)` 하나이면 보이는 글과 주소로 나눈다. 이미 저장된 브리핑이 이름에 마크다운 링크를 넣었기 때문이다.
 */
const MAX_HREF = 2000;
const MARKDOWN_LINK = /^\[([^\[\]]+)\]\((.+)\)$/;
const HTTP_REST = /^[^/?#]+(?:[/?#].*)?$/;
/** 숫자 칸은 넘으면 블록을 읽지 않는다. 자르면 틀린 금액이 보인다(warm-companion 설계 DECISION14) */
const NUMBER_LIMIT = 40;

/** `<result>` 부터 `</result>` 까지를 읽는다. 모양이 어긋나면 null 이고 화면은 원문을 코드 블록으로 보인다. */
export function parseResult(raw: string): ResultBlock | null {
  const lines = raw
    .split("\n")
    .map((line) => line.trim())
    .filter((line) => line.length > 0);
  const open = RESULT_OPEN.exec(lines[0] ?? "");
  if (!open || lines.at(-1) !== RESULT_CLOSE) return null;

  const attributes = readAttributes(open[1]);
  const focus = attributes.focus;
  const title = text(attributes.title, TEXT_LIMITS.title);
  if (title === null) return null;
  const total = number(attributes.total);
  const delta = number(attributes.delta);
  if (total === undefined || delta === undefined) return null;

  const items: ResultItem[] = [];
  for (const line of lines.slice(1, -1)) {
    const item = ITEM.exec(line);
    if (!item) return null;
    const itemAttributes = readAttributes(item[1]);
    const split = itemLink(unescape(item[2]), itemAttributes.href);
    const label = text(split.text, TEXT_LIMITS.label);
    if (label === null) return null;
    const value = number(itemAttributes.value);
    if (value === undefined) return null;
    const resume = itemAttributes.resume ?? "";
    items.push({
      label,
      note: text(itemAttributes.note, TEXT_LIMITS.note),
      value,
      emoji: emojiOf(itemAttributes.emoji),
      href: split.href,
      resume: RESUME.test(resume) ? resume : null,
      image: httpsImage(itemAttributes.image),
    });
  }
  if (items.length === 0 || items.length > MAX_ITEMS) return null;

  return {
    title,
    focus: focus === "list" || focus === "total" ? focus : null,
    total,
    delta,
    since: delta === null ? null : text(attributes.since, TEXT_LIMITS.since),
    items,
  };
}

/** 표시할 요점을 알 수 없으면 예전 답과 같이 값이 있는 항목 수로 고른다. */
export function resultLayout(block: ResultBlock): ResultLayout {
  if (block.focus === "list") return "list";
  if (block.focus === "total" && block.total !== null) return "folded";
  const valued = block.items.filter((item) => item.value !== null).length;
  if (valued === 0) return "lines";
  return valued <= MAX_RECEIPT_ITEMS ? "receipt" : "folded";
}

/** 차이의 화살표 방향이다. 늘고 줄음을 좋고 나쁨으로 판단하지 않고 방향만 본다. */
export function deltaDirection(delta: string): "up" | "down" | null {
  if (delta.startsWith("+")) return "up";
  if (delta.startsWith("-") || delta.startsWith("−")) return "down";
  return null;
}

/**
 * 보이는 이름과 주소다. `href` 속성이 있으면 그 주소만 본다. 없고 이름이 마크다운 링크 하나이면 그 주소를 쓴다.
 * 서버 {@code ResultItemLink.split} 과 같다.
 */
function itemLink(
  rawLabel: string,
  explicitHref: string | undefined,
): { text: string; href: string | null } {
  const trimmed = rawLabel.trim();
  const match = MARKDOWN_LINK.exec(trimmed);
  const name = match?.[1].trim() ?? "";
  const text = match && name.length > 0 ? name : trimmed;
  const embedded = match && name.length > 0 ? match[2] : undefined;
  return {
    text,
    href:
      explicitHref !== undefined ? httpUrl(explicitHref) : httpUrl(embedded),
  };
}

/** 빈 값, 상한을 넘는 값, http 와 https 가 아닌 값은 null 이다. 상한에서 자르지 않는다. */
function httpUrl(value: string | undefined): string | null {
  if (value === undefined) return null;
  const trimmed = value.trim();
  if (
    trimmed.length === 0 ||
    Array.from(trimmed).length > MAX_HREF ||
    hasSpace(trimmed)
  ) {
    return null;
  }
  const schemeAt = trimmed.indexOf("://");
  if (schemeAt < 1) return null;
  const scheme = trimmed.slice(0, schemeAt).toLowerCase();
  if (scheme !== "http" && scheme !== "https") return null;
  return HTTP_REST.test(trimmed.slice(schemeAt + 3)) ? trimmed : null;
}

/** 사진 주소는 https 만 받는다. 서버 `AnswerPhotoService` 가 답의 같은 칸을 trim 한 글자와 비교한다 */
function httpsImage(value: string | undefined): string | null {
  const url = httpUrl(value);
  return url !== null && url.slice(0, 8).toLowerCase() === "https://"
    ? url
    : null;
}

/** 자바스크립트 trim 이 빼는 공백이 안에 있으면 주소가 아니다. 서버 {@code AnswerBlocks.jsSpace} 와 같다 */
function hasSpace(value: string): boolean {
  return /[\t\n\v\f\r \u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000\ufeff]/u.test(
    value,
  );
}

/** 빈 값은 null, 상한을 넘으면 상한에서 자르고 `…` 를 붙인다. 이모지가 반으로 쪼개지지 않게 코드 포인트로 센다. */
function text(value: string | undefined, limit: number): string | null {
  const trimmed = value?.trim() ?? "";
  if (trimmed.length === 0) return null;
  const points = Array.from(trimmed);
  return points.length > limit
    ? `${points.slice(0, limit).join("")}…`
    : trimmed;
}

/** 빈 값은 null, 상한을 넘으면 undefined 다. undefined 는 블록 전체를 읽지 않는다는 뜻이다. */
function number(value: string | undefined): string | null | undefined {
  const trimmed = value?.trim() ?? "";
  if (trimmed.length === 0) return null;
  return trimmed.length > NUMBER_LIMIT ? undefined : trimmed;
}
