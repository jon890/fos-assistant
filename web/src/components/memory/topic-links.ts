import type { TopicTarget } from "@/lib/topic-links";

/** 링크를 고를 때 보는 기억 줄의 칸이다. */
type TopicCandidate = {
  id: number;
  key?: string | null;
  kind?: string;
  merge?: { replacedKeys?: readonly string[] } | null;
  title: string;
};

/**
 * 본문의 `[[key]]` 가 가리킬 수 있는 주제 문서다. 같은 주인의 것만 받고, 주제 문서가 아닌 사람의 문서는 뺀다.
 * 그 문서는 다른 영역에서 같은 key 를 쓸 수 있어 주제 문서의 링크를 덮어쓰면 엉뚱한 문서로 간다(서버 `MemoryTopics.personal` 과 같다).
 * 같은 key 의 주제 문서가 여러 영역에 있으면 서버의 `[[key]]` 풀이처럼 번호가 작은 쪽으로 간다.
 */
export function topicLinks(
  own: readonly TopicCandidate[],
): Map<string, TopicTarget> {
  const links = new Map<string, TopicTarget>();
  const candidates = own
    .filter((memory) => memory.kind !== "DOCUMENT")
    .sort((left, right) => left.id - right.id);

  for (const { id, key, title } of candidates) {
    if (key && !links.has(key)) links.set(key, { id, title });
  }
  // 서버가 준 옛 key 는 현재 key 를 모두 확인한 뒤에 푼다.
  for (const { id, title, merge } of candidates) {
    for (const key of merge?.replacedKeys ?? []) {
      if (!links.has(key)) links.set(key, { id, title, replaced: true });
    }
  }
  return links;
}
