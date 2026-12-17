/** 본문의 `[[key]]` 가 가리키는 주제 문서다. */
export type TopicTarget = { id: number; title: string; replaced?: true };

export function topicHref(target: TopicTarget) {
  return `/memory?memory=${target.id}${target.replaced ? "&merged=1" : ""}`;
}

type MdNode = {
  type: string;
  value?: string;
  url?: string;
  children?: MdNode[];
};

/** 코드와 이미 만든 링크 안의 글은 주제 키로 바꾸지 않는다. 예제와 주소가 깨진다. */
const SKIP = new Set(["code", "inlineCode", "link", "linkReference"]);

/**
 * 지식 문서 본문을 읽은 뒤, 코드가 아닌 글의 `[[key]]` 만 주제 문서 링크로 바꾼다.
 * 인용문과 목록 안의 코드 울타리, 네 칸 들여쓴 코드 블록도 코드로 읽히므로 원문 그대로 둔다.
 * 없는 key 는 링크 없이 "없는 문서" 로 둔다.
 */
export function remarkTopicLinks(topics: ReadonlyMap<string, TopicTarget>) {
  return (tree: MdNode) => {
    replaceIn(tree, topics);
  };
}

function replaceIn(node: MdNode, topics: ReadonlyMap<string, TopicTarget>) {
  if (!node.children || SKIP.has(node.type)) return;
  const next: MdNode[] = [];
  for (const child of node.children) {
    if (child.type === "text" && typeof child.value === "string") {
      next.push(...splitWiki(child.value, topics));
      continue;
    }
    replaceIn(child, topics);
    next.push(child);
  }
  node.children = next;
}

function splitWiki(
  value: string,
  topics: ReadonlyMap<string, TopicTarget>,
): MdNode[] {
  const nodes: MdNode[] = [];
  let last = 0;
  let found = false;
  const pattern = /\[\[([a-z0-9][a-z0-9-]{0,127})\]\]/g;
  for (const match of value.matchAll(pattern)) {
    found = true;
    const index = match.index ?? 0;
    if (index > last)
      nodes.push({ type: "text", value: value.slice(last, index) });
    const key = match[1] ?? "";
    const target = topics.get(key);
    nodes.push(
      target
        ? {
            type: "link",
            url: topicHref(target),
            children: [{ type: "text", value: target.title }],
          }
        : { type: "text", value: `${key} (없는 문서)` },
    );
    last = index + match[0].length;
  }
  if (!found) return [{ type: "text", value }];
  if (last < value.length)
    nodes.push({ type: "text", value: value.slice(last) });
  return nodes;
}
