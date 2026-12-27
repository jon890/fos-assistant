import { decodeHTML } from "entities";

export function plainHtml(value: string) {
  const hidden: string[] = [];
  const pieces: string[] = [];
  let rawTextElement: "script" | "style" | undefined;
  const voidElements = new Set([
    "area",
    "base",
    "br",
    "col",
    "embed",
    "hr",
    "img",
    "input",
    "link",
    "meta",
    "param",
    "source",
    "track",
    "wbr",
  ]);
  for (const token of value.match(
    /<!--[\s\S]*?-->|<(?:"[^"]*"|'[^']*'|[^'">])*>|[^<]+/g,
  ) ?? []) {
    if (!token.startsWith("<")) {
      if (!rawTextElement && !hidden.length) pieces.push(token);
      continue;
    }
    const closing = /^<\//.test(token);
    const name = /^<\/?\s*([a-z0-9]+)/i.exec(token)?.[1]?.toLowerCase();
    if (!name) continue;

    // script/style 안의 `<...>`는 태그가 아닌 원문이다. 실제 닫는 태그만 처리한다.
    if (rawTextElement && (!closing || name !== rawTextElement)) continue;
    if (closing) {
      const index = hidden.lastIndexOf(name);
      if (index >= 0) hidden.splice(index, 1);
      if (name === rawTextElement) rawTextElement = undefined;
      else if (/^(br|p|div|tr|li|h[1-6]|blockquote)$/.test(name))
        pieces.push("\n");
      continue;
    }
    if (name === "body" && hidden.length === 1 && hidden[0] === "head")
      hidden.length = 0;
    const attributes = token.slice(token.indexOf(name) + name.length);
    const attributeNames = attributes.replace(/"[^"]*"|'[^']*'/g, '""');
    const hiddenAttribute = /(?:^|\s)hidden(?:\s|=|>|\/)/i.test(attributeNames);
    const canContainText = !voidElements.has(name) && !/\/\s*>$/.test(token);
    if (canContainText && (name === "script" || name === "style")) {
      rawTextElement = name;
    }
    if (hidden.length && canContainText) {
      hidden.push(name);
    } else if (
      canContainText &&
      (/^(script|style|title|head|template|noscript)$/.test(name) ||
        hiddenAttribute)
    ) {
      hidden.push(name);
    } else if (/^(br|p|div|tr|li|h[1-6]|blockquote)$/.test(name))
      pieces.push("\n");
  }
  return decodeHtmlEntities(pieces.join(""))
    .split(/\r?\n/)
    .map((line) => line.replace(/\s+/g, " ").trim())
    .filter(Boolean)
    .join("\n");
}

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
