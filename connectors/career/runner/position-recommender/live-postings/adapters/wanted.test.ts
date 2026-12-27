import { afterEach, expect, test } from "bun:test";
import { judgeCollectionHealth } from "../collection_health.ts";
import type { AdapterCollectionResult } from "../types.ts";
import { recheckWantedDetails, wantedAdapter } from "./wanted.ts";

// 회사와 공고의 내용은 모두 지어냈다.
const UA = "Mozilla/5.0 (fos-assistant position recommender)";
const originalFetch = globalThis.fetch;

afterEach(() => {
  globalThis.fetch = originalFetch;
});

function listItem(id: number, title = "백엔드 개발자") {
  return {
    id,
    position: title,
    company: { name: "가온상점" },
    category_tag: { text: title.includes("영업") ? "영업" : "서버 개발" },
    address: { location: "가상시" },
  };
}

function detailBody(title: string) {
  return {
    job: {
      status: "active",
      position: title,
      company: { name: "가온상점" },
      detail: {
        intro: "가상 상점의 주문 서버를 만듭니다.",
        main_tasks: "주문 API를 만듭니다.",
        requirements: "서버 개발 경험",
        preferred_points: "",
      },
      employee_type_tags: [{ title: "정규직" }],
      skill_tags: [],
      category_tags: [{ title: "백엔드" }],
      due_time: "",
    },
  };
}

type ListPage = { data: unknown[]; next: string | null } | { status: number };

function installFetch(
  onList: (url: URL) => ListPage,
  onDetail?: (
    id: number,
    attempt: number,
  ) => Record<string, unknown> | { status: number; retryAfter?: string },
): string[] {
  const calls: string[] = [];
  const detailAttempts = new Map<number, number>();
  globalThis.fetch = (async (input: unknown, init?: RequestInit) => {
    const href = String(input);
    calls.push(href);
    const ua = new Headers(init?.headers).get("User-Agent");
    if (ua !== UA) throw new Error(`User-Agent ${ua}`);
    if (href.includes("/api/v4/jobs/")) {
      const id = Number(href.split("/").pop());
      if (onDetail) {
        const attempt = (detailAttempts.get(id) ?? 0) + 1;
        detailAttempts.set(id, attempt);
        const body = onDetail(id, attempt);
        if (typeof body.status === "number" && !("job" in body)) {
          const retryAfter =
            "retryAfter" in body && typeof body.retryAfter === "string"
              ? body.retryAfter
              : "60";
          return new Response("no", {
            status: body.status,
            headers: { "Retry-After": retryAfter },
          });
        }
        return Response.json(body);
      }
      const title = id >= 900 ? "영업 매니저" : "백엔드 개발자";
      return Response.json(detailBody(title));
    }
    if (!href.includes("navigation/v1/results")) {
      throw new Error(`unexpected ${href}`);
    }
    const url = new URL(href);
    const limit = Number(url.searchParams.get("limit"));
    if (limit > 20) throw new Error(`limit ${limit}`);
    const page = onList(url);
    if ("status" in page) return new Response("no", { status: page.status });
    return Response.json({ data: page.data, links: { next: page.next } });
  }) as typeof fetch;
  return calls;
}

async function collect(wantedLimit: number): Promise<AdapterCollectionResult> {
  const result = await wantedAdapter.collect({
    targetRoleOnly: true,
    wantedLimit,
  });
  if (!("diagnostics" in result)) throw new Error("진단이 없다");
  return result;
}

function listCalls(calls: string[]): URL[] {
  return calls
    .filter((href) => href.includes("navigation/v1/results"))
    .map((href) => new URL(href));
}

test("다음 쪽 공고를 앞 쪽에 더하고 next 주소는 부르지 않는다", async () => {
  const calls = installFetch((url) => {
    const offset = url.searchParams.get("offset");
    if (offset === "0") {
      return {
        data: Array.from({ length: 20 }, (_, index) => listItem(index + 1)),
        next: "https://evil.example/next",
      };
    }
    return {
      data: [listItem(21), listItem(22)],
      next: null,
    };
  });

  const result = await collect(40);
  const pages = listCalls(calls);
  expect(pages).toHaveLength(2);
  expect(pages[0]?.searchParams.get("limit")).toBe("20");
  expect(pages[0]?.searchParams.get("offset")).toBe("0");
  expect(pages[1]?.searchParams.get("limit")).toBe("20");
  expect(pages[1]?.searchParams.get("offset")).toBe("20");
  expect(calls.some((href) => href.includes("evil.example"))).toBe(false);
  expect(result.postings.map((posting) => posting.identityHash)).toEqual(
    Array.from({ length: 22 }, (_, index) => `wanted:${index + 1}`),
  );
  expect(result.diagnostics).toMatchObject({
    status: "ok",
    collectedCount: 22,
    failedCount: 0,
    listComplete: true,
  });
  expect(result.diagnostics.message).toContain("listed=22");
});

test("요청 상한에 이르면 다음 쪽이 있어도 멈추고 실패로 세지 않는다", async () => {
  const calls = installFetch((url) => {
    const offset = Number(url.searchParams.get("offset"));
    const limit = Number(url.searchParams.get("limit"));
    return {
      data: Array.from({ length: limit }, (_, index) =>
        listItem(offset + index + 1),
      ),
      next: "https://evil.example/more",
    };
  });

  const result = await collect(25);
  const pages = listCalls(calls);
  expect(pages.map((url) => url.searchParams.get("limit"))).toEqual([
    "20",
    "5",
  ]);
  expect(pages.map((url) => url.searchParams.get("offset"))).toEqual([
    "0",
    "20",
  ]);
  expect(calls.some((href) => href.includes("evil.example"))).toBe(false);
  expect(result.postings).toHaveLength(25);
  expect(result.diagnostics).toMatchObject({
    status: "ok",
    collectedCount: 25,
    failedCount: 0,
    listComplete: false,
  });
  expect(result.errors ?? []).toEqual([]);
  expect(result.diagnostics.message).toContain("listed=25");
  expect(result.diagnostics.message).toContain("complete=false");
});

test("쪽 수 상한에 닿았는데 다음 쪽이 있으면 읽은 공고는 남기고 정상으로 둔다", async () => {
  const calls = installFetch((url) => {
    const offset = Number(url.searchParams.get("offset"));
    return {
      data: [listItem(offset + 1)],
      next: "https://evil.example/more",
    };
  });

  const result = await collect(100);
  expect(listCalls(calls)).toHaveLength(6);
  expect(result.postings).toHaveLength(6);
  expect(result.diagnostics).toMatchObject({
    status: "ok",
    collectedCount: 6,
    failedCount: 0,
    listComplete: false,
  });
  expect(result.errors ?? []).toEqual([]);
});

test("두 쪽에 같은 공고가 있으면 한 번만 센다", async () => {
  const calls = installFetch((url) => {
    if (url.searchParams.get("offset") === "0") {
      return {
        data: [listItem(1), listItem(2)],
        next: "https://evil.example/next",
      };
    }
    return { data: [listItem(2), listItem(3)], next: null };
  });

  const result = await collect(30);
  expect(result.postings.map((posting) => posting.identityHash)).toEqual([
    "wanted:1",
    "wanted:2",
    "wanted:3",
  ]);
  const details = calls.filter((href) => href.includes("/api/v4/jobs/"));
  expect(details).toEqual([
    "https://www.wanted.co.kr/api/v4/jobs/1",
    "https://www.wanted.co.kr/api/v4/jobs/2",
    "https://www.wanted.co.kr/api/v4/jobs/3",
  ]);
  expect(result.diagnostics.message).toContain("listed=3");
});

test("첫 쪽이 0건이면 실패로 남기고 수집 0건과 실패가 있는 소스로 본다", async () => {
  const calls = installFetch(() => ({
    data: [],
    next: "https://evil.example/next",
  }));

  const result = await collect(120);
  expect(listCalls(calls)).toHaveLength(1);
  expect(calls.some((href) => href.includes("evil.example"))).toBe(false);
  expect(result.postings).toEqual([]);
  expect(result.errors?.join(" ")).toContain("첫 쪽이 0건");
  expect(result.diagnostics).toMatchObject({
    status: "failed",
    collectedCount: 0,
    failedCount: 1,
    listComplete: false,
  });
  expect(result.diagnostics.message).toContain("listed=0");
  const health = judgeCollectionHealth(
    [{ ...result.diagnostics, importedCount: 0 }],
    2,
    10,
  );
  expect(health.failedSources).toEqual(["wanted"]);
});

test("목록은 왔지만 직무에 맞는 공고가 없으면 정상이다", async () => {
  const calls = installFetch(() => ({
    data: [listItem(901, "영업 매니저"), listItem(902, "영업 매니저")],
    next: null,
  }));

  const result = await collect(20);
  expect(calls.some((href) => href.includes("/api/v4/jobs/"))).toBe(false);
  expect(result.postings).toEqual([]);
  expect(result.diagnostics).toMatchObject({
    status: "ok",
    collectedCount: 0,
    skippedCount: 2,
    failedCount: 0,
    listComplete: true,
  });
  expect(result.diagnostics.message).toContain("listed=2");
  const health = judgeCollectionHealth(
    [{ ...result.diagnostics, importedCount: 0 }],
    2,
    10,
  );
  expect(health.failedSources).toEqual([]);
});

test("앞 쪽이 다음을 알려 준 뒤 그 쪽이 비면 읽은 공고는 남기고 부분 실패로 남긴다", async () => {
  const calls = installFetch((url) => {
    if (url.searchParams.get("offset") === "0") {
      return {
        data: [listItem(1), listItem(2)],
        next: "https://evil.example/next",
      };
    }
    return { data: [], next: "https://evil.example/more" };
  });

  const result = await collect(40);
  const pages = listCalls(calls);
  expect(pages).toHaveLength(2);
  expect(pages[1]?.searchParams.get("offset")).toBe("2");
  expect(calls.some((href) => href.includes("evil.example"))).toBe(false);
  expect(result.postings.map((posting) => posting.identityHash)).toEqual([
    "wanted:1",
    "wanted:2",
  ]);
  expect(result.diagnostics).toMatchObject({
    status: "partial",
    collectedCount: 2,
    failedCount: 1,
    listComplete: false,
  });
  expect(result.errors?.join(" ")).toContain("offset=2");
  expect(result.errors?.join(" ")).toContain("0건");
  expect(result.diagnostics.message).toContain("listed=2");
});

test("상세가 비거나 확인하지 못한 모집 상태는 실패로 세고, 확인한 종료 값 close 는 건너뛴다", async () => {
  const calls = installFetch(
    () => ({
      data: [listItem(1), listItem(2), listItem(3)],
      next: null,
    }),
    (id) => {
      if (id === 1) return {};
      if (id === 2) {
        return {
          job: {
            status: "close",
            id: 2,
            position: "백엔드 개발자",
            company: { name: "가온상점" },
            detail: {
              intro: "가상 상점의 주문 서버를 만듭니다.",
              main_tasks: "주문 API를 만듭니다.",
              requirements: "서버 개발 경험",
              preferred_points: "",
            },
            skill_tags: [],
            category_tags: [{ title: "백엔드" }],
            due_time: "",
            address: { location: "가상시" },
          },
        };
      }
      return {
        job: {
          status: "closed",
          position: "백엔드 개발자",
          company: { name: "가온상점" },
          detail: { intro: "가상 상점의 주문 서버를 만듭니다." },
          skill_tags: [],
          category_tags: [{ title: "백엔드" }],
          due_time: "",
        },
      };
    },
  );

  const result = await collect(20);
  expect(calls.filter((href) => href.includes("/api/v4/jobs/"))).toEqual([
    "https://www.wanted.co.kr/api/v4/jobs/1",
    "https://www.wanted.co.kr/api/v4/jobs/2",
    "https://www.wanted.co.kr/api/v4/jobs/3",
  ]);
  expect(result.postings).toEqual([]);
  expect(result.diagnostics).toMatchObject({
    status: "partial",
    collectedCount: 0,
    skippedCount: 1,
    failedCount: 2,
    listComplete: true,
  });
  expect(result.errors?.join(" ")).toContain("상세가 비어");
  expect(result.errors?.join(" ")).toContain("모집 상태");
  expect(result.errors?.join(" ")).not.toContain("jobs/2");
  expect(result.diagnostics.message).toContain("listed=3");
  expect(result.diagnostics.endedIdentityHashes).toEqual(["wanted:2"]);
  expect(result.wantedListedIdentityHashes).toEqual([
    "wanted:1",
    "wanted:2",
    "wanted:3",
  ]);
});

test("상세에 모집 상태가 없으면 건너뛰지 않고 실패로 센다", async () => {
  installFetch(
    () => ({
      data: [listItem(1)],
      next: null,
    }),
    () => ({
      job: { position: "백엔드 개발자", company: { name: "가온상점" } },
    }),
  );

  const result = await collect(20);
  expect(result.postings).toEqual([]);
  expect(result.diagnostics).toMatchObject({
    status: "partial",
    collectedCount: 0,
    skippedCount: 0,
    failedCount: 1,
    listComplete: true,
  });
  expect(result.errors?.join(" ")).toContain("모집 상태");
  expect(result.diagnostics.message).toContain("listed=1");
});

test("중간 쪽의 공고 형식이 깨지면 앞에서 읽은 공고는 남기고 부분 실패로 남긴다", async () => {
  const calls = installFetch((url) => {
    if (url.searchParams.get("offset") === "0") {
      return {
        data: [listItem(1), listItem(2)],
        next: "https://evil.example/next",
      };
    }
    return { data: [null], next: null };
  });

  const result = await collect(40);
  expect(listCalls(calls)).toHaveLength(2);
  expect(calls.some((href) => href.includes("evil.example"))).toBe(false);
  expect(result.postings.map((posting) => posting.identityHash)).toEqual([
    "wanted:1",
    "wanted:2",
  ]);
  expect(result.diagnostics).toMatchObject({
    status: "partial",
    collectedCount: 2,
    failedCount: 1,
    listComplete: false,
  });
  expect(result.errors?.join(" ")).toContain("형식이 아니다");
  expect(result.diagnostics.message).toContain("listed=2");
});

test("중간 쪽이 실패하면 앞에서 읽은 공고는 남기고 그 요청은 다시 하지 않는다", async () => {
  const calls = installFetch((url) => {
    if (url.searchParams.get("offset") === "0") {
      return {
        data: [listItem(1), listItem(2)],
        next: "https://evil.example/next",
      };
    }
    return { status: 403 };
  });

  const result = await collect(40);
  const pages = listCalls(calls);
  expect(pages).toHaveLength(2);
  expect(pages[1]?.searchParams.get("offset")).toBe("2");
  expect(calls.some((href) => href.includes("evil.example"))).toBe(false);
  expect(result.postings.map((posting) => posting.identityHash)).toEqual([
    "wanted:1",
    "wanted:2",
  ]);
  expect(result.diagnostics).toMatchObject({
    status: "partial",
    collectedCount: 2,
    failedCount: 1,
    listComplete: false,
  });
  expect(result.errors?.join(" ")).toContain("403");
  expect(result.diagnostics.message).toContain("listed=2");
});

test("상세가 한 번 제한을 받아도 나머지를 이어서 확인한다", async () => {
  const calls = installFetch(
    () => ({
      data: [listItem(1), listItem(2), listItem(3)],
      next: null,
    }),
    (id, attempt) => {
      if (id === 2 && attempt === 1) return { status: 429, retryAfter: "0" };
      return detailBody("백엔드 개발자");
    },
  );

  const result = await collect(20);
  expect(calls.filter((href) => href.includes("/api/v4/jobs/"))).toEqual([
    "https://www.wanted.co.kr/api/v4/jobs/1",
    "https://www.wanted.co.kr/api/v4/jobs/2",
    "https://www.wanted.co.kr/api/v4/jobs/2",
    "https://www.wanted.co.kr/api/v4/jobs/3",
  ]);
  expect(result.postings.map((posting) => posting.identityHash)).toEqual([
    "wanted:1",
    "wanted:2",
    "wanted:3",
  ]);
  expect(result.diagnostics).toMatchObject({
    status: "ok",
    collectedCount: 3,
    failedCount: 0,
    listComplete: true,
  });
  expect(result.diagnostics.message).toContain("unchecked=0");
});

test("상세가 다섯 번 연속 실패하면 남은 공고는 부르지 않고 목록을 끝으로 보지 않는다", async () => {
  const calls = installFetch(
    () => ({
      data: Array.from({ length: 8 }, (_, index) => listItem(index + 1)),
      next: null,
    }),
    (id) => {
      if (id >= 2 && id <= 6) return { status: 429 };
      return detailBody("백엔드 개발자");
    },
  );

  const result = await collect(20);
  expect(calls.filter((href) => href.includes("/api/v4/jobs/"))).toEqual([
    "https://www.wanted.co.kr/api/v4/jobs/1",
    "https://www.wanted.co.kr/api/v4/jobs/2",
    "https://www.wanted.co.kr/api/v4/jobs/3",
    "https://www.wanted.co.kr/api/v4/jobs/4",
    "https://www.wanted.co.kr/api/v4/jobs/5",
    "https://www.wanted.co.kr/api/v4/jobs/6",
  ]);
  expect(result.postings.map((posting) => posting.identityHash)).toEqual([
    "wanted:1",
  ]);
  expect(result.diagnostics).toMatchObject({
    status: "partial",
    collectedCount: 1,
    failedCount: 5,
    listComplete: false,
  });
  expect(result.errors?.join(" ")).toContain("429");
  expect(result.errors?.join(" ")).toContain("확인하지 않은 공고 2건");
  expect(result.diagnostics.message).toContain("listed=8");
  expect(result.diagnostics.message).toContain("unchecked=2");
  expect(result.diagnostics.message).toContain("complete=false");
  expect(result.wantedListedIdentityHashes).toEqual(
    Array.from({ length: 8 }, (_, index) => `wanted:${index + 1}`),
  );
});

test("저장된 공고의 404 는 마감이 아니고 연속 실패로 세지 않아 뒤 공고를 계속 본다", async () => {
  const calls = installFetch(
    () => ({ data: [], next: null }),
    (id) => {
      if (id >= 2 && id <= 6) return { status: 404 };
      return detailBody("백엔드 개발자");
    },
  );

  const verdicts = await recheckWantedDetails([1, 2, 3, 4, 5, 6, 7]);
  expect(calls.filter((href) => href.includes("/api/v4/jobs/"))).toEqual([
    "https://www.wanted.co.kr/api/v4/jobs/1",
    "https://www.wanted.co.kr/api/v4/jobs/2",
    "https://www.wanted.co.kr/api/v4/jobs/3",
    "https://www.wanted.co.kr/api/v4/jobs/4",
    "https://www.wanted.co.kr/api/v4/jobs/5",
    "https://www.wanted.co.kr/api/v4/jobs/6",
    "https://www.wanted.co.kr/api/v4/jobs/7",
  ]);
  expect(verdicts).toEqual({
    active: [1, 7],
    ended: [],
    unknown: [],
    notFound: [2, 3, 4, 5, 6],
    failed: [],
    unchecked: [],
  });
});
