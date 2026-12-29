import { afterEach, describe, expect, mock, test } from "bun:test";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { collectReadingCandidatePool } from "../../reading_candidate_pool.js";
import { normalizeReadingSources } from "../../reading_sources.js";
import type { ReadingSource } from "../../reading_contracts.js";

// 어댑터는 소스를 읽지 못해도 빈 목록을 돌려 다른 소스 수집을 이어 간다.
// 그래서 「글이 없음」 과 「읽지 못함」 을 가르는 수집 기록의 failures 목록이 남는지 본다.

const originalFetch = globalThis.fetch;
const dirs: string[] = [];

afterEach(() => {
  globalThis.fetch = originalFetch;
  for (const dir of dirs.splice(0))
    rmSync(dir, { recursive: true, force: true });
});

async function collect(
  sources: ReadingSource[],
  fetchImpl: (url: string) => Promise<Response>,
  retryDelaysMs: number[] = [],
) {
  globalThis.fetch = mock(async (input: string | URL | Request) =>
    fetchImpl(String(input)),
  ) as unknown as typeof fetch;
  const cacheDir = mkdtempSync(join(tmpdir(), "reading-failures."));
  dirs.push(cacheDir);
  const pool = await collectReadingCandidatePool({
    readingSources: normalizeReadingSources(sources),
    cacheDir,
    maxCandidatesPerSource: 8,
    cacheTtlHours: 0,
    timeoutMs: 1_000,
    retryDelaysMs,
  });
  return pool.collectionLog;
}

describe("소스별 실패 목록", () => {
  test("페이지가 503 이면 page_http_503, 닿지 못하면 예외 종류를 남긴다", async () => {
    const log = await collect(
      [
        {
          key: "down",
          title: "down",
          category: "techBlog",
          url: "https://down.example/blog",
          adapter: "page",
        },
        {
          key: "gone",
          title: "gone",
          category: "techBlog",
          url: "https://gone.example/blog",
          adapter: "page",
        },
      ],
      async (url) => {
        if (url.includes("down.example"))
          return new Response("secret body", { status: 503 });
        throw new TypeError("connect failed");
      },
    );
    expect(log).toEqual([
      {
        sourceKey: "down",
        status: "no-articles",
        candidateCount: 0,
        failures: ["page_http_503"],
      },
      {
        sourceKey: "gone",
        status: "no-articles",
        candidateCount: 0,
        failures: ["page_typeerror"],
      },
    ]);
  });

  test("feed 가 404 면 feed_http_404 를 남기고, 읽은 소스에는 failures 칸이 없다", async () => {
    const atom = `<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><entry><title>글</title><link rel="alternate" href="https://ok.example/post"/><published>2026-09-03T00:00:00Z</published></entry></feed>`;
    const log = await collect(
      [
        {
          key: "missing",
          title: "missing",
          category: "techBlog",
          feedUrl: "https://missing.example/feed.xml",
          adapter: "feed",
        },
        {
          key: "ok",
          title: "ok",
          category: "techBlog",
          feedUrl: "https://ok.example/feed.xml",
          adapter: "feed",
        },
      ],
      async (url) =>
        url.includes("missing")
          ? new Response("", { status: 404 })
          : new Response(atom, { status: 200 }),
    );
    expect(log).toEqual([
      {
        sourceKey: "missing",
        status: "no-articles",
        candidateCount: 0,
        failures: ["feed_http_404"],
      },
      { sourceKey: "ok", status: "collected", candidateCount: 1 },
    ]);
  });

  test("YouTube 는 feed 실패와 채널 페이지 실패를 차례로 남긴다", async () => {
    const log = await collect(
      [
        {
          key: "video",
          title: "video",
          category: "video",
          url: "https://www.youtube.com/@example",
          feedUrl:
            "https://www.youtube.com/feeds/videos.xml?channel_id=example",
          adapter: "youtube",
        },
      ],
      async (url) =>
        new Response("", {
          status: url.includes("feeds/videos.xml") ? 503 : 429,
        }),
    );
    expect(log).toEqual([
      {
        sourceKey: "video",
        status: "no-articles",
        candidateCount: 0,
        failures: ["feed_http_503", "youtube_page_http_429"],
      },
    ]);
  });
});

describe("실패한 소스 다시 읽기", () => {
  const atom = `<?xml version="1.0"?><feed xmlns="http://www.w3.org/2005/Atom"><entry><title>글</title><link rel="alternate" href="https://ok.example/post"/></entry></feed>`;
  const feed = (key: string): ReadingSource => ({
    key,
    title: key,
    category: "techBlog",
    feedUrl: `https://${key}.example/feed.xml`,
    adapter: "feed",
  });

  for (const status of [404, 500, 503]) {
    test(`${status} 이 난 소스만 다시 읽어 성공하면 failures 가 남지 않는다`, async () => {
      const calls: string[] = [];
      const log = await collect(
        [feed("flaky"), feed("ok")],
        async (url) => {
          calls.push(new URL(url).hostname);
          return url.includes("flaky") &&
            calls.filter((host) => host === "flaky.example").length === 1
            ? new Response("", { status })
            : new Response(atom);
        },
        [0, 0],
      );
      expect(calls.sort()).toEqual([
        "flaky.example",
        "flaky.example",
        "ok.example",
      ]);
      expect(log).toEqual([
        { sourceKey: "flaky", status: "collected", candidateCount: 1 },
        { sourceKey: "ok", status: "collected", candidateCount: 1 },
      ]);
    });
  }

  test("다시 읽어도 실패하면 failures 에 남고, 429 는 다시 읽지 않는다", async () => {
    const calls: string[] = [];
    const log = await collect(
      [feed("down"), feed("limited")],
      async (url) => {
        calls.push(new URL(url).hostname);
        return new Response("", {
          status: url.includes("down") ? 503 : 429,
        });
      },
      [0, 0],
    );
    expect(calls.filter((host) => host === "down.example")).toHaveLength(3);
    expect(calls.filter((host) => host === "limited.example")).toHaveLength(1);
    expect(log.map((entry) => entry.failures)).toEqual([
      ["feed_http_503"],
      ["feed_http_429"],
    ]);
  });
});
