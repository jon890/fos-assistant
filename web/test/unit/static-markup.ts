/**
 * `renderToStaticMarkup` 이 낸 글을 브라우저 없이 살피는 도우미다. React 가 낸 닫힌 꼴의 HTML 만 읽는다.
 * 보이고 가려지는 것은 CSS 가 정하므로 여기서 보지 않는다. 그것은 브라우저 테스트가 본다.
 */
export type Markup = {
  tag: string;
  attrs: Record<string, string>;
  children: (Markup | string)[];
};

const VOID = new Set(["br", "hr", "img", "input", "wbr"]);
const ENTITIES: Record<string, string> = {
  "&amp;": "&",
  "&lt;": "<",
  "&gt;": ">",
  "&quot;": '"',
  "&#x27;": "'",
};

function decode(text: string): string {
  return text.replace(
    /&(?:amp|lt|gt|quot|#x27);/g,
    (entity) => ENTITIES[entity]!,
  );
}

export function parseMarkup(html: string): Markup {
  const root: Markup = { tag: "#root", attrs: {}, children: [] };
  const open = [root];
  for (const [, closing, tag, attrs, selfClosed, text] of html.matchAll(
    /<(\/)?([a-zA-Z][\w-]*)((?:\s+[\w:-]+(?:="[^"]*")?)*)\s*(\/)?>|([^<]+)/g,
  )) {
    const parent = open.at(-1)!;
    if (text !== undefined) parent.children.push(decode(text));
    else if (closing) {
      if (parent.tag !== tag)
        throw new Error(`닫는 태그가 맞지 않는다: ${parent.tag} / ${tag}`);
      open.pop();
    } else {
      const node: Markup = {
        tag: tag!,
        attrs: Object.fromEntries(
          [...attrs!.matchAll(/([\w:-]+)(?:="([^"]*)")?/g)].map((found) => [
            found[1]!,
            decode(found[2] ?? ""),
          ]),
        ),
        children: [],
      };
      parent.children.push(node);
      if (!selfClosed && !VOID.has(tag!)) open.push(node);
    }
  }
  if (open.length !== 1) throw new Error("닫히지 않은 태그가 있다");
  return root;
}

/** 조건에 맞는 자손을 문서 순서대로 모은다. */
export function findAll(
  node: Markup,
  match: (node: Markup) => boolean,
): Markup[] {
  return node.children.flatMap((child) =>
    typeof child === "string"
      ? []
      : [...(match(child) ? [child] : []), ...findAll(child, match)],
  );
}

export const byTestId = (node: Markup, id: string) =>
  findAll(node, ({ attrs }) => attrs["data-testid"] === id);

export const byTag = (node: Markup, ...tags: string[]) =>
  findAll(node, ({ tag }) => tags.includes(tag));

/** 요소 안의 글이다. 이어진 빈칸은 화면처럼 하나로 줄인다. */
export function textOf(node: Markup | undefined): string {
  if (!node) throw new Error("글을 읽을 요소가 없다");
  const raw = (at: Markup): string =>
    at.children
      .map((child) => (typeof child === "string" ? child : raw(child)))
      .join("");
  return raw(node).replace(/\s+/g, " ").trim();
}

export const textsOf = (nodes: Markup[]) => nodes.map(textOf);
