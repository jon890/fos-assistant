import { decodeHTML } from "entities";
import { htmlToText } from "../../core/runtime/mail-text.ts";

export const plainHtml = (value: string) =>
  htmlToText(value, decodeHtmlEntities);

/** HTML5 문자 참조는 한 번만 풀어 이중 해석을 막는다. */
const HTML_CHARACTER_REFERENCE =
  /&(?:#[0-9]+;?|#[xX][0-9a-fA-F]+;?|[^\t\n\f <&#;]{1,32};?)/g;
/** HTML 이 글자로 받지 않는 제어 문자와 비문자다. 0x80 부터 0x9f 까지는 entities 가 Windows-1252 글자로 바꾼 뒤라 바꿀 글자가 없던 것만 남는다. */
const NOT_A_CHARACTER = /^[\x01-\x08\x0b\x0c\x0e-\x1f\x7f\p{NChar}]$/u;

/** HTML5 named/numeric 문자 참조를 푼다. 글자가 아닌 것을 가리키는 숫자 참조는 지운다. */
export function decodeHtmlEntities(value: string) {
  return value.replace(HTML_CHARACTER_REFERENCE, (source) => {
    const decoded = decodeHTML(source);
    return source.startsWith("&#") && NOT_A_CHARACTER.test(decoded)
      ? ""
      : decoded;
  });
}
