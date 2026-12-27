import { describe, expect, test } from "bun:test";
import { normalizeReadingSources } from "./reading_sources.js";

describe("외부 읽을거리 소스", () => {
  test("비활성 소스만 제외하고 등록 순서를 유지한다", () => {
    const normalized = normalizeReadingSources([
      {
        key: "later",
        title: "나중",
        category: "techBlog",
        url: "https://later.example.com",
      },
      {
        key: "first",
        title: "먼저",
        category: "techBlog",
        url: "https://first.example.com",
      },
      {
        key: "off",
        title: "끔",
        category: "techBlog",
        url: "https://off.example.com",
        enabled: false,
      },
    ]);

    expect(normalized.itemsByCategory.techBlog.map((item) => item.key)).toEqual(
      ["later", "first"],
    );
  });

  test("LangChain에 따로 등록한 RSS 주소와 다른 소스의 주소는 그대로 쓴다", () => {
    const customFeed = {
      key: "langchain-blog",
      title: "LangChain",
      category: "ai",
      adapter: "feed",
      feedUrl: "https://example.com/custom.xml",
    } as const;
    const otherFeed = {
      ...customFeed,
      key: "other-blog",
      feedUrl: "https://blog.langchain.com/rss/",
    };

    expect(normalizeReadingSources([customFeed, otherFeed]).sources).toEqual([
      customFeed,
      otherFeed,
    ]);
  });
});
