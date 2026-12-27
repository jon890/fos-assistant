import { afterEach, describe, expect, test } from "bun:test";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import {
  closeCareerStores,
  openCareerStore,
} from "../lib/career-store/database.ts";
import type { InterviewSource } from "../lib/career-store/interview/source-schema.ts";
import {
  restoreCareerWorkspaceEnv,
  useCareerWorkspaceEnv,
} from "../lib/career-store/test-support.ts";
import { collectInterviewSourceCandidatePool } from "./candidate_pool.ts";
import { runInterviewQuestionSources } from "./cli.ts";

const originalFetch = globalThis.fetch;
afterEach(() => {
  globalThis.fetch = originalFetch;
  restoreCareerWorkspaceEnv();
});

const list = async () =>
  (await runInterviewQuestionSources(["list"])) as InterviewSource[];
const enabledOf = async (key: string) =>
  (await list()).find((source) => source.sourceKey === key)?.enabled;

/** 옵션 하나만 바꿔 가며 추가 명령을 만든다. `undefined` 면 그 옵션을 뺀다. */
function addArgs(overrides: Record<string, string | undefined> = {}): string[] {
  const options: Record<string, string | undefined> = {
    key: "example-engineering",
    title: "Example Engineering",
    "source-class": "engineering-practice",
    usages: "scenario-discovery",
    topics: "database,operations",
    url: "https://example.com/engineering",
    adapter: "page",
    note: "장애 회고가 많다",
    ...overrides,
  };
  return [
    "add",
    ...Object.entries(options).flatMap(([name, value]) =>
      value === undefined ? [] : [`--${name}`, value],
    ),
  ];
}

describe("면접 출처의 기본값", () => {
  test("처음 쓰는 사용자의 목록에 기본 출처가 켜진 채로 들어 있다", async () => {
    useCareerWorkspaceEnv();
    const sources = await list();
    expect(sources).toHaveLength(18);
    expect(sources.every((source) => source.enabled)).toBe(true);
    expect(
      sources.find((source) => source.sourceKey === "toss-tech"),
    ).toMatchObject({
      title: "토스 tech",
      sourceClass: "engineering-practice",
      usages: ["scenario-discovery"],
      url: "https://toss.tech/tech",
      feedUrl: "https://toss.tech/rss.xml",
      adapter: "feed",
    });
  });

  test("끈 기본 출처는 파일을 다시 열어도 꺼져 있고 기본값이 다시 들어오지 않는다", async () => {
    useCareerWorkspaceEnv();
    const keys = (await list()).map((source) => source.sourceKey);
    for (const key of keys)
      await runInterviewQuestionSources([
        "disable",
        "--key",
        key,
        "--note",
        "쓰지 않는다",
      ]);
    closeCareerStores();
    const reopened = await list();
    expect(reopened.map((source) => source.sourceKey)).toEqual(keys);
    expect(reopened.some((source) => source.enabled)).toBe(false);
  });
});

describe("면접 출처 추가와 끄기", () => {
  test("추가한 출처가 목록에 나오고 끄고 켤 수 있다", async () => {
    useCareerWorkspaceEnv();
    expect(await runInterviewQuestionSources(addArgs())).toEqual({
      source: {
        sourceKey: "example-engineering",
        title: "Example Engineering",
        sourceClass: "engineering-practice",
        usages: ["scenario-discovery"],
        topics: ["database", "operations"],
        url: "https://example.com/engineering",
        feedUrl: null,
        adapter: "page",
        enabled: true,
        note: "장애 회고가 많다",
      },
    });
    expect(await enabledOf("example-engineering")).toBe(true);
    const switchTo = (command: string) =>
      runInterviewQuestionSources([
        command,
        "--key",
        "example-engineering",
        "--note",
        "사용자 요청",
      ]);
    expect(await switchTo("disable")).toMatchObject({
      source: { enabled: false, note: "사용자 요청" },
    });
    expect(await enabledOf("example-engineering")).toBe(false);
    await switchTo("enable");
    expect(await enabledOf("example-engineering")).toBe(true);
  });

  test("끈 출처를 같은 key 로 다시 추가하면 거절하고 꺼진 채로 둔다", async () => {
    useCareerWorkspaceEnv();
    await runInterviewQuestionSources([
      "disable",
      "--key",
      "toss-tech",
      "--note",
      "사용자 요청",
    ]);
    await expect(
      runInterviewQuestionSources(addArgs({ key: "toss-tech" })),
    ).rejects.toThrow("이미 등록된 출처입니다");
    expect(await enabledOf("toss-tech")).toBe(false);
  });

  test("없는 출처를 끄거나 까닭 없이 끄면 거절한다", async () => {
    useCareerWorkspaceEnv();
    await expect(
      runInterviewQuestionSources([
        "disable",
        "--key",
        "missing",
        "--note",
        "중지",
      ]),
    ).rejects.toThrow("출처를 찾을 수 없습니다");
    await expect(
      runInterviewQuestionSources(["disable", "--key", "toss-tech"]),
    ).rejects.toThrow("--note 값이 필요하다.");
    expect(await enabledOf("toss-tech")).toBe(true);
  });

  test("블로그를 답변의 정답 근거로 추가하지 못한다", async () => {
    useCareerWorkspaceEnv();
    await expect(
      runInterviewQuestionSources(addArgs({ usages: "answer-authority" })),
    ).rejects.toThrow("official-reference");
    await expect(
      runInterviewQuestionSources(
        addArgs({
          "source-class": "official-reference",
          usages: "answer-authority",
        }),
      ),
    ).resolves.toMatchObject({ source: { usages: ["answer-authority"] } });
  });

  test("틀린 옵션과 어댑터에 필요한 주소가 빠진 요청은 까닭을 알리고 거절한다", async () => {
    useCareerWorkspaceEnv();
    await expect(
      runInterviewQuestionSources([...addArgs(), "--feedurl", "x"]),
    ).rejects.toThrow("모르는 옵션입니다: --feedurl");
    await expect(
      runInterviewQuestionSources(addArgs({ adapter: "feed" })),
    ).rejects.toThrow("feedUrl");
    await expect(
      runInterviewQuestionSources(addArgs({ topics: "cooking" })),
    ).rejects.toThrow("topics.0");
    await expect(
      runInterviewQuestionSources(
        addArgs({ adapter: "youtube", url: "https://notyoutube.com/@x" }),
      ),
    ).rejects.toThrow("YouTube");
    expect(await list()).toHaveLength(18);
  });
});

describe("추가할 수 있는 주소", () => {
  test.each([
    ["http 주소", "http://example.com/blog"],
    ["localhost", "https://localhost/blog"],
    ["끝에 점을 붙인 localhost", "https://localhost./blog"],
    ["점이 없는 사내 이름", "https://wiki/blog"],
    ["내부용 최상위 도메인", "https://wiki.corp.internal/blog"],
    ["사설 IPv4", "https://10.0.0.5/blog"],
    ["숫자 하나로 적은 IPv4", "https://2130706433/blog"],
    ["링크 로컬 IPv4", "https://169.254.169.254/latest"],
    ["IPv6", "https://[::1]/blog"],
    ["계정과 비밀번호가 든 주소", "https://user:hidden@example.com/blog"],
    ["계정만 든 주소", "https://user@example.com/blog"],
    ["토큰이 든 주소", "https://example.com/feed?access_token=hidden"],
    ["토큰이 조각에 든 주소", "https://example.com/feed#token=hidden"],
  ])(
    "%s 는 url 과 feedUrl 모두 거절하고 값을 되풀이하지 않는다",
    async (_name, address) => {
      useCareerWorkspaceEnv();
      for (const override of [{ url: address }, { "feed-url": address }]) {
        const error = await runInterviewQuestionSources(
          addArgs(override),
        ).catch((caught: unknown) => caught);
        expect(error).toBeInstanceOf(Error);
        expect((error as Error).message).toContain("주소");
        expect((error as Error).message).not.toContain("hidden");
      }
      expect(await list()).toHaveLength(18);
    },
  );

  test("로그인과 상관없는 질의가 붙은 공개 주소는 받는다", async () => {
    useCareerWorkspaceEnv();
    await expect(
      runInterviewQuestionSources(
        addArgs({ url: "https://blog.example.com/posts?category=db&page=2" }),
      ),
    ).resolves.toMatchObject({ source: { enabled: true } });
  });
});

describe("YouTube 출처의 주소", () => {
  const addYouTube = (url: string) =>
    runInterviewQuestionSources(addArgs({ adapter: "youtube", url }));

  test.each([
    ["@이름", "/@example", "/@example"],
    ["한글 @이름", "/@예시", `/${encodeURI("@예시")}`],
    ["@ 를 퍼센트 표기로 적은 이름", "/%40example/videos", "/@example"],
    ["채널 id", "/channel/UC123", "/channel/UC123"],
    ["c 이름", "/c/example", "/c/example"],
    ["user 이름", "/user/example", "/user/example"],
    ["끝의 빗금", "/@example/", "/@example"],
    ["동영상 탭", "/@example/videos", "/@example"],
    ["채널 id 뒤의 탭", "/channel/UC123/streams", "/channel/UC123"],
    ["탭과 질의", "/c/example/videos?view=0#top", "/c/example"],
  ])("%s 주소는 채널 첫 화면 주소로 저장한다", async (_name, path, saved) => {
    useCareerWorkspaceEnv();
    await expect(
      addYouTube(`https://www.youtube.com${path}`),
    ).resolves.toMatchObject({
      source: { url: `https://www.youtube.com${saved}` },
    });
  });

  test.each(["https://youtube.com/@example", "https://m.youtube.com/@example"])(
    "%s 는 수집이 여는 www 주소로 저장한다",
    async (url) => {
      useCareerWorkspaceEnv();
      await expect(addYouTube(url)).resolves.toMatchObject({
        source: { url: "https://www.youtube.com/@example" },
      });
    },
  );

  test.each([
    ["재생목록", "https://www.youtube.com/playlist?list=PLhidden"],
    ["동영상", "https://www.youtube.com/watch?v=hidden"],
    ["짧은 동영상", "https://www.youtube.com/shorts/hidden"],
    ["줄인 동영상", "https://youtu.be/hidden"],
    ["YouTube 첫 화면", "https://www.youtube.com/"],
    ["이름이 빠진 채널", "https://www.youtube.com/channel/"],
    ["이름이 빠진 @", "https://www.youtube.com/@/videos"],
  ])(
    "%s 주소는 까닭을 알리고 거절하며 값을 되풀이하지 않는다",
    async (_name, url) => {
      useCareerWorkspaceEnv();
      const error = await addYouTube(url).catch((caught: unknown) => caught);
      expect(error).toBeInstanceOf(Error);
      const { message } = error as Error;
      expect(message).toContain("채널 첫 화면 주소");
      expect(message).toContain("재생목록이나 동영상 하나의 주소");
      expect(message).not.toContain("hidden");
      expect(await list()).toHaveLength(18);
    },
  );

  test("전에 저장한 재생목록 주소는 목록에 그대로 나오고 끌 수 있다", async () => {
    useCareerWorkspaceEnv();
    const url = "https://www.youtube.com/playlist?list=PL123";
    openCareerStore().run(
      "UPDATE interview_sources SET url = ? WHERE source_key = 'devoxx'",
      [url],
    );
    expect(
      (await list()).find((source) => source.sourceKey === "devoxx"),
    ).toMatchObject({ url, enabled: true });
    await expect(
      runInterviewQuestionSources([
        "disable",
        "--key",
        "devoxx",
        "--note",
        "사용자 요청",
      ]),
    ).resolves.toMatchObject({ source: { url, enabled: false } });
  });
});

describe("인자 오류 글", () => {
  const address = "https://example.com/feed?token=hidden";

  test.each([
    ["옵션 없이 남은 주소", [address], "옵션 이름 없이 남은 인자"],
    ["등호로 붙인 주소", [`--url=${address}`], "--url 의 값은"],
    [
      "모르는 옵션에 붙인 주소",
      [`--feedurl=${address}`],
      "모르는 옵션입니다: --feedurl",
    ],
  ])(
    "%s 는 고칠 곳만 알리고 값을 되풀이하지 않는다",
    async (_name, extra, expected) => {
      useCareerWorkspaceEnv();
      const error = await runInterviewQuestionSources([
        ...addArgs(),
        ...extra,
      ]).catch((caught: unknown) => caught);
      expect(error).toBeInstanceOf(Error);
      expect((error as Error).message).toContain(expected);
      expect((error as Error).message).not.toContain("hidden");
      expect((error as Error).message).not.toContain("example.com");
    },
  );
});

describe("면접 질문 후보 수집", () => {
  const source: InterviewSource = {
    sourceKey: "dynamic-feed",
    title: "동적 feed",
    sourceClass: "official-reference",
    usages: ["answer-authority"],
    topics: ["system-design"],
    url: "https://example.com",
    feedUrl: "https://example.com/feed.xml",
    adapter: "feed",
    enabled: true,
    note: null,
  };

  test("collect 는 켜진 출처만 읽는다", async () => {
    const root = useCareerWorkspaceEnv();
    const kept = ["vllm-docs", "system-design-primer"];
    for (const { sourceKey } of await list())
      if (!kept.includes(sourceKey) && sourceKey !== "toss-tech")
        await runInterviewQuestionSources([
          "disable",
          "--key",
          sourceKey,
          "--note",
          "검사",
        ]);
    const requested: string[] = [];
    globalThis.fetch = (async (input) => {
      requested.push(String(input));
      return new Response("<rss><channel></channel></rss>");
    }) as typeof fetch;

    const output = join(root, "runs", "pool.json");
    expect(
      await runInterviewQuestionSources([
        "collect",
        "--output",
        output,
        "--cache-dir",
        join(root, "runs", "cache"),
      ]),
    ).toEqual({ status: "ok", output, candidates: 2, sources: 3 });
    expect(requested).toEqual(["https://toss.tech/rss.xml"]);
    const pool = JSON.parse(readFileSync(output, "utf8")) as {
      candidates: Array<{ sourceKey: string; kind: string }>;
    };
    expect(
      pool.candidates.map(({ sourceKey, kind }) => [sourceKey, kind]).sort(),
    ).toEqual([
      ["system-design-primer", "source-root"],
      ["vllm-docs", "source-root"],
    ]);
  });

  test("켜진 출처가 없으면 수집하지 않고 까닭을 알린다", async () => {
    const root = useCareerWorkspaceEnv();
    openCareerStore().run("UPDATE interview_sources SET enabled = 0");
    await expect(
      runInterviewQuestionSources([
        "collect",
        "--output",
        join(root, "pool.json"),
        "--cache-dir",
        join(root, "cache"),
      ]),
    ).rejects.toThrow("켜진 면접 출처가 없다.");
  });

  test("동적 feed 출처를 읽을거리 입력 배열로 수집한다", async () => {
    const cacheDir = mkdtempSync(join(tmpdir(), "interview-question-sources."));
    globalThis.fetch = (async (input) => {
      expect(String(input)).toBe("https://example.com/feed.xml");
      return new Response(
        `<?xml version="1.0"?><rss><channel><item><title>동적 질문 출처</title><link>https://example.com/article</link><pubDate>Tue, 01 Sep 2026 00:00:00 GMT</pubDate><description>수집 설명</description></item></channel></rss>`,
        { status: 200 },
      );
    }) as typeof fetch;

    try {
      const pool = await collectInterviewSourceCandidatePool({
        sources: [source],
        cacheDir,
        maxCandidatesPerSource: 1,
        cacheTtlHours: 1,
        timeoutMs: 1_000,
      });

      expect(pool.candidates).toHaveLength(1);
      expect(pool.candidates[0]).toMatchObject({
        sourceKey: "dynamic-feed",
        sourceTitle: "동적 feed",
        sourceClass: "official-reference",
        usages: ["answer-authority"],
        topics: ["system-design"],
        title: "동적 질문 출처",
        url: "https://example.com/article",
        kind: "article",
      });
      expect(pool.collectionLog).toEqual([
        { sourceKey: "dynamic-feed", status: "collected", candidateCount: 1 },
      ]);
    } finally {
      rmSync(cacheDir, { recursive: true, force: true });
    }
  });
});
