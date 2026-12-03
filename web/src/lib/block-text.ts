/**
 * `<ask>` 와 `<result>` 블록 파서가 함께 쓰는 글자 읽기다.
 *
 * 두 블록은 같은 꼴(태그 하나를 한 줄에, 속성은 큰따옴표, 이스케이프는 네 가지)이라 같은 방법으로 읽는다.
 */

export function readAttributes(source: string): Record<string, string> {
  const attributes: Record<string, string> = {};
  for (const match of source.matchAll(/([a-z]+)="([^"]*)"/g)) {
    attributes[match[1]] = unescape(match[2]);
  }
  return attributes;
}

export function unescape(value: string): string {
  return value
    .replaceAll("&lt;", "<")
    .replaceAll("&gt;", ">")
    .replaceAll("&quot;", '"')
    .replaceAll("&amp;", "&");
}

/** 원문 안에 펜스가 있어도 일찍 닫히지 않게 안쪽의 가장 긴 백틱보다 하나 더 긴 펜스로 감싼다. */
export function asCodeBlock(raw: string): string {
  const longest = Math.max(
    2,
    ...Array.from(raw.matchAll(/`+/g), (match) => match[0].length),
  );
  const fence = "`".repeat(longest + 1);
  return `${fence}text\n${raw}\n${fence}`;
}
