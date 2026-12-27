/** 여러 수집기가 공유하는 공백 정규화다. `null`과 `undefined`는 빈 문자열로 다룬다. */
export function normalizeText(value: unknown): string {
  return String(value ?? "")
    .replace(/\s+/g, " ")
    .trim();
}

/** 대소문자를 구분하지 않고 부분 문자열 키워드가 하나라도 있는지 확인한다. */
export function containsKeyword(
  text: string,
  keywords: readonly string[],
): boolean {
  const normalized = text.toLowerCase();
  return keywords.some((keyword) => normalized.includes(keyword.toLowerCase()));
}

/**
 * 실제 HTML 태그 이름이 붙은 꺾쇠만 태그로 본다.
 * `<팀 이름>` 이나 `지연 < 10ms, 처리 > 1만` 처럼 본문에 적힌 꺾쇠는 글로 남긴다.
 */
const HTML_TAG =
  /<!--[\s\S]*?-->|<\/?(?:[a-z]+:[a-z]+|h[1-6]|html|head|body|meta|link|script|style|noscript|iframe|p|div|span|br|hr|ul|ol|li|dl|dt|dd|table|caption|colgroup|col|thead|tbody|tfoot|tr|th|td|a|b|i|u|s|em|strong|strike|del|ins|small|big|mark|sub|sup|font|center|blockquote|pre|code|img|figure|figcaption|section|article|header|footer|main|nav|aside|form|fieldset|legend|label|input|textarea|select|option|button|svg|path|video|source)(?:\s[^<>]*)?\/?>/gi;

function stripTags(text: string): string {
  return text.replace(HTML_TAG, " ");
}

function decodeEntities(text: string): string {
  return text
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&nbsp;/g, " ");
}

/**
 * 외부 HTML 조각을 사람이 읽을 짧은 평문으로 바꾼다.
 *
 * 태그를 지운 뒤 문자 참조를 푼다. 먼저 풀면 본문의 `&lt;` 부터 다음 `>` 까지가 태그로 지워진다.
 * HTML 전체를 문자 참조로 적어 보내는 소스가 있어, 푼 뒤에 드러난 HTML 태그도 지운다.
 * 이미 정리한 글을 다시 넣어도 결과가 같다.
 */
export function cleanMarkupText(value: unknown, limit = 420): string {
  const cleaned = normalizeText(
    stripTags(decodeEntities(stripTags(normalizeText(value)))),
  );
  return cleaned.length > limit ? `${cleaned.slice(0, limit)}…` : cleaned;
}
