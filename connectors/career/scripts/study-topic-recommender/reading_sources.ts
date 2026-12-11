import feedUrlMoves from "./feed-url-moves.json" with { type: "json" };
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
  sources: readonly ReadingSource[],
): NormalizedReadingSources {
  const active = sources
    .filter((source) => source.enabled !== false)
    .map((source) => {
      if (source.adapter !== "feed") return source;
      const move = feedUrlMoves.find(
        ({ sourceKey, oldUrl }) =>
          sourceKey === source.key && oldUrl === source.feedUrl,
      );
      return move ? { ...source, feedUrl: move.newUrl } : source;
    });
  const itemsByCategory = Object.fromEntries(
    READING_CATEGORIES.map((category) => [
      category,
      active.filter((source) => source.category === category),
    ]),
  ) as Record<ReadingCategory, ReadingSource[]>;

  return {
    sources: active,
    itemsByCategory,
  };
}
