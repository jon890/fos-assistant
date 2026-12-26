/** 정적으로 그린 화면 부품의 HTML 에서 볼 것을 꺼낸다. */

/** 화면에 보이는 글이다. 태그를 지우고 글자 참조를 되돌린다. */
export function visibleText(html: string): string {
  return html
    .replace(/<[^>]*>/g, " ")
    .replaceAll("&quot;", '"')
    .replaceAll("&#x27;", "'")
    .replaceAll("&lt;", "<")
    .replaceAll("&gt;", ">")
    .replaceAll("&amp;", "&")
    .replace(/\s+/g, " ")
    .trim();
}

/** 이 `data-testid` 를 단 요소마다 여는 태그와 안의 HTML, 보이는 글이다. 같은 이름의 태그가 안에 있어도 짝을 맞춘다. */
export function taggedParts(
  html: string,
  testId: string,
): { tag: string; html: string; text: string }[] {
  return [
    ...html.matchAll(
      new RegExp(`<([a-z][a-z0-9]*)[^>]* data-testid="${testId}"[^>]*>`, "g"),
    ),
  ].map((opening) => {
    const start = opening.index + opening[0].length;
    let depth = 1;
    let end = html.length;
    for (const tag of html
      .slice(start)
      .matchAll(new RegExp(`<(/?)${opening[1]}(?=[\\s>])[^>]*>`, "g"))) {
      depth += tag[1] ? -1 : 1;
      if (depth > 0) continue;
      end = start + tag.index;
      break;
    }
    const inside = html.slice(start, end);
    return { tag: opening[0], html: inside, text: visibleText(inside) };
  });
}
