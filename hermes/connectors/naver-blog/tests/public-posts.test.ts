import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { expect, test } from "bun:test";
import { createServer } from "../src/server.ts";
import type { PublicPostsFetch } from "../src/public-posts.ts";

const RSS = await Bun.file(
  new URL("./fixtures/public-posts.xml", import.meta.url),
).text();
const BLOG_ID = "example-blog";
const emptyFeed = '<rss version="2.0"><channel></channel></rss>';

async function callList(
  fetchPublicPosts: PublicPostsFetch,
  args: Record<string, unknown> = {},
  blogId = BLOG_ID,
) {
  const client = new Client({ name: "naver-blog-test", version: "1.0.0" });
  const server = createServer({ NAVER_BLOG_ID: blogId }, { fetchPublicPosts });
  const [clientTransport, serverTransport] =
    InMemoryTransport.createLinkedPair();
  try {
    await server.connect(serverTransport);
    await client.connect(clientTransport);
    const result = await client.callTool({
      name: "list_public_posts",
      arguments: args,
    });
    const [{ text }] = result.content as Array<{ text: string }>;
    return { error: result.isError === true, text };
  } finally {
    await client.close();
    await server.close();
  }
}

test("브라우저 환경 없이 연결한 블로그의 RSS 한 곳만 요청하고 최신 글부터 돌려준다", async () => {
  const requests: string[] = [];
  const result = await callList(async (url, init) => {
    requests.push(url);
    expect(init.redirect).toBe("manual");
    expect(init.signal?.aborted).toBe(false);
    return new Response(RSS);
  });
  expect(requests).toEqual(["https://rss.blog.naver.com/example-blog.xml"]);
  expect(result.error).toBe(false);
  expect(JSON.parse(result.text)).toEqual({
    posts: [
      {
        title: "오늘의 산책",
        url: "https://blog.naver.com/example-blog/101",
        category: "산책",
        published_at: "2026-11-27T00:00:00.000Z",
        excerpt: "바람이 불어요. 강 & 나무",
      },
      {
        title: "비 & 산책",
        url: "https://blog.naver.com/example-blog/100?fromRss=true&trackingCode=rss",
        category: "일상",
        published_at: "2026-11-26T00:00:00.000Z",
        excerpt: "비가 와요.",
      },
    ],
  });
});

test("정렬한 뒤 요청한 수만 주고 본문 앞부분을 300자로 줄인다", async () => {
  const long = "🌿".repeat(400);
  const result = await callList(
    async () => new Response(RSS.replace("바람이 불어요.", long)),
    { count: 1 },
  );
  const { posts } = JSON.parse(result.text);
  expect(posts).toHaveLength(1);
  expect(posts[0].excerpt).toBe("🌿".repeat(300));
});

test("기본 요청은 50편까지 주고 유효한 빈 목록도 돌려준다", async () => {
  const item = RSS.match(/<item>\s*<title>[\s\S]*?<\/item>/)![0];
  const filled = emptyFeed.replace(
    "</channel>",
    item.repeat(51) + "</channel>",
  );
  expect(
    JSON.parse((await callList(async () => new Response(filled))).text).posts,
  ).toHaveLength(50);
  expect(
    JSON.parse((await callList(async () => new Response(emptyFeed))).text),
  ).toEqual({ posts: [] });
});

test("잘못된 연결 값, 범위 밖 편 수와 블로그 아이디 인자를 요청 전에 거절한다", async () => {
  const fetchNever: PublicPostsFetch = async () => {
    throw new Error("요청하면 안 된다");
  };
  const badId = await callList(fetchNever, {}, "../other");
  expect(JSON.parse(badId.text).error.code).toBe("NAVER_BLOG_INVALID_INPUT");
  for (const arguments_ of [
    { count: 0 },
    { count: 51 },
    { count: 1.5 },
    { blog_id: "other" },
  ]) {
    const result = await callList(fetchNever, arguments_);
    expect(result.error).toBe(true);
    expect(result.text).not.toContain("NAVER_BLOG_UNAVAILABLE");
  }
});

test.each([
  [
    "없는 RSS",
    () => new Response(null, { status: 404 }),
    "NAVER_BLOG_RSS_NOT_FOUND",
  ],
  ["HTML 응답", () => new Response("<html/>"), "NAVER_BLOG_RSS_INVALID"],
  [
    "깨진 XML",
    () => new Response(RSS.replace("</title>", "</wrong>")),
    "NAVER_BLOG_RSS_INVALID",
  ],
  [
    "필수 칸이 없는 글",
    () =>
      new Response(
        RSS.replace("<pubDate>", "<date>").replace("</pubDate>", "</date>"),
      ),
    "NAVER_BLOG_RSS_INVALID",
  ],
  [
    "다른 블로그 주소",
    () => new Response(RSS.replace("/example-blog/100", "/other/100")),
    "NAVER_BLOG_RSS_INVALID",
  ],
  [
    "응답 크기 초과",
    () => new Response("a".repeat(2 * 1024 * 1024 + 1)),
    "NAVER_BLOG_RSS_INVALID",
  ],
  [
    "응답 시간 초과",
    () => {
      throw new DOMException("가짜 시간 초과", "TimeoutError");
    },
    "NAVER_BLOG_RSS_TIMEOUT",
  ],
  [
    "리다이렉트",
    () => Response.redirect("https://example.com/"),
    "NAVER_BLOG_UNAVAILABLE",
  ],
] as const)(
  "%s 상황에서 고정 오류를 돌려준다",
  async (_name, response, code) => {
    const result = await callList(async () => response());
    expect(result.error).toBe(true);
    expect(JSON.parse(result.text)).toEqual({ error: { code } });
  },
);
