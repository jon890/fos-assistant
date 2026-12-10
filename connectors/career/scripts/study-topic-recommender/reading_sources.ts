import {
  READING_CATEGORIES,
  type NormalizedReadingSources,
  type ReadingCategory,
  type ReadingSource,
} from "./reading_contracts.js";

export {
  READING_CATEGORIES,
  type NormalizedReadingSources,
  type ReadingCategory,
  type ReadingSource,
} from "./reading_contracts.js";

export function normalizeReadingSources(
  sources: readonly ReadingSource[]
): NormalizedReadingSources {
  const active = sources.filter((source) => source.enabled !== false).map((source) => {
    // 등록된 옛 RSS 주소는 블로그 HTML로 이동한다. 수집 요청에만 새 RSS 주소를 쓴다.
    if (source.key === "langchain-blog" && source.adapter === "feed" && source.feedUrl === "https://blog.langchain.com/rss/") {
      return { ...source, feedUrl: "https://www.langchain.com/blog/rss.xml" };
    }
    return source;
  });
  const itemsByCategory = Object.fromEntries(
    READING_CATEGORIES.map((category) => [
      category,
      active.filter((source) => source.category === category),
    ])
  ) as Record<ReadingCategory, ReadingSource[]>;

  return {
    sources: active,
    itemsByCategory,
  };
}
