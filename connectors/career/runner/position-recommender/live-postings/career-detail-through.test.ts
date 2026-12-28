import { afterEach, expect, setSystemTime, test } from "bun:test";
import { contextVersion } from "../../lib/career-store/context.ts";
import { PositionStore } from "../../lib/career-store/positions/store.ts";
import {
  cleanupCareerWorkspaces,
  createCareerWorkspace,
} from "../../lib/career-store/test-support.ts";
import {
  coupangCareersAdapter,
  DETAIL_FAILURE_LIMIT,
  DETAIL_TIME_LIMIT_MS,
  MAX_DETAIL_FETCH,
} from "./adapters/coupang-careers.ts";
import { kakaomobilityAdapter } from "./adapters/kakaomobility.ts";
import { kakaopayAdapter } from "./adapters/kakaopay.ts";
import { kurlyCareersAdapter } from "./adapters/kurly-careers.ts";
import { daangnCareersAdapter } from "./adapters/daangn-careers.ts";
import { samsungCareersAdapter } from "./adapters/samsung-careers.ts";
import { naverCareersAdapter } from "./adapters/naver-careers.ts";
import { tossAdapter } from "./adapters/toss.ts";
import { buildPostingCandidatePool } from "./candidate_pool.ts";
import { closeWindow } from "./policy.ts";
import type { AdapterCollectionResult, SourceAdapter } from "./types.ts";

const originalFetch = globalThis.fetch;
afterEach(() => {
  globalThis.fetch = originalFetch;
  setSystemTime();
  cleanupCareerWorkspaces();
});

async function save(
  store: PositionStore,
  result: AdapterCollectionResult,
  day: number,
) {
  const collectedAt = `2026-08-0${day}T00:00:00.000Z`;
  const source = result.diagnostics.source;
  const { pool, validationErrors } = buildPostingCandidatePool(
    result.postings,
    {
      collectionRunId: `${source}:${collectedAt}`,
      collectedAt,
      requestedSource: source,
      configuredSources: [source],
      wantedLimit: 0,
      includeTossArticles: false,
      sourceDiagnostics: [
        { ...result.diagnostics, importedCount: result.postings.length },
      ],
      errors: result.errors ?? [],
    },
  );
  expect(validationErrors).toEqual([]);
  await store.saveCollection(
    {
      schemaVersion: 2,
      analysisContractVersion: 1,
      candidateContextVersion: contextVersion(
        "position-preferences",
        "- 백엔드",
      ),
      candidateOrder: pool.candidates.map(({ id }) => id),
      pool,
    },
    pool.collectionRunId,
  );
}

async function collectAndSave(
  adapter: SourceAdapter,
  respond: (url: string) => Response,
  previousIds = ["1"],
) {
  const { db } = createCareerWorkspace();
  const store = new PositionStore(db);
  const source = adapter.id;
  await save(
    store,
    {
      postings: previousIds.map((id) => ({
        source,
        identityHash: `${source}:${id}`,
        url: `https://example.org/jobs/${id}`,
        company: "가온상점",
        title: "백엔드 개발자",
        discoveryMode: "official-detail",
        linkType: "direct_posting",
        postingStatus: "open",
        activeEvidence: "공식 상세에서 확인했다",
        openedAt: "",
        ...closeWindow(""),
        category: "개발",
        summary: "주문 서비스 개발",
        tags: [],
        skills: ["Java"],
        dueTime: "",
        mainTasks: "주문 서비스 개발",
        requirements: "",
        preferred: "",
      })),
      diagnostics: {
        source,
        status: "ok",
        collectedCount: previousIds.length,
        skippedCount: 0,
        failedCount: 0,
        discoveryModes: ["official-detail"],
        message: "이전 공고 수집",
      },
    },
    1,
  );

  globalThis.fetch = (async (url: unknown) =>
    respond(String(url))) as typeof fetch;
  const result = await adapter.collect({
    wantedLimit: 0,
  });
  if (Array.isArray(result)) throw new Error("수집 진단이 없다");
  await save(store, result, 2);
  const rows = await db.queryRaw<
    Array<{ identity_hash: string; lifecycle: string }>
  >`
    SELECT identity_hash, lifecycle FROM positions
  `;
  const lifecycles = Object.fromEntries(
    rows.map(({ identity_hash, lifecycle }) => [
      identity_hash.slice(source.length + 1),
      lifecycle,
    ]),
  );
  return { result, lifecycles };
}

const greetingList = () => new Response('<a href="/ko/o/1">채용 공고</a>');
const sitemap = (ids: number[]) =>
  new Response(
    `<urlset>${ids.map((id) => `<url><loc>https://www.coupang.jobs/en/jobs/${id}/backend-engineer/</loc></url>`).join("")}</urlset>`,
  );

const titleOnlyCases: [
  string,
  SourceAdapter,
  (url: string) => Response | undefined,
][] = [
  [
    "컬리",
    kurlyCareersAdapter,
    (url) => (url.endsWith("/recruiting") ? greetingList() : undefined),
  ],
  [
    "카카오모빌리티",
    kakaomobilityAdapter,
    (url) => (url.endsWith("/guide") ? greetingList() : undefined),
  ],
  [
    "카카오페이",
    kakaopayAdapter,
    (url) =>
      url.includes("job-list")
        ? Response.json({ jobList: [], totalJobCount: 0, totalPage: 0 })
        : url.endsWith("/main")
          ? greetingList()
          : undefined,
  ],
  [
    "쿠팡",
    coupangCareersAdapter,
    (url) => (url.endsWith("/sitemap.xml") ? sitemap([1]) : undefined),
  ],
  [
    "네이버",
    naverCareersAdapter,
    (url) =>
      url.includes("loadJobList")
        ? Response.json({
            result: "Y",
            totalSize: 1,
            list: [{ annoId: 1, annoSubject: "주문 시스템 담당" }],
          })
        : undefined,
  ],
  [
    "토스",
    tossAdapter,
    (url) => {
      if (url.includes("job-groups")) {
        return Response.json({
          success: [
            {
              jobs: [
                {
                  id: 2,
                  title: "목록에서 숨긴 공고",
                  content: "Java 개발",
                  metadata: [{ name: "ShouldHiddenForList", value: "true" }],
                },
              ],
            },
          ],
        });
      }
      if (url.includes("/posts")) {
        return Response.json({
          success: {
            results: [{ cta: "/career/job-detail?job_id=1" }],
            next: null,
          },
        });
      }
      if (url.includes("/job-detail")) return undefined;
      return new Response("<html></html>");
    },
  ],
];

for (const [company, adapter, response] of titleOnlyCases) {
  test(`${company} 상세에 회사 이름이 붙은 제목 태그만 있으면 이전 활성 공고를 유지한다`, async () => {
    const title = `<title>백엔드 개발자 - ${company}</title>`;
    const { result, lifecycles } = await collectAndSave(
      adapter,
      (url) =>
        response(url) ??
        new Response(
          company === "쿠팡"
            ? title
            : `<html><head>${title}</head><body></body></html>`,
        ),
    );
    expect(lifecycles).toEqual({ "1": "active" });
    expect(result.postings).toEqual([]);
    expect(result.diagnostics.status).toBe("partial");
    expect(result.errors?.join(" ")).toContain("읽을 본문이 없어");
  });
}

test("쿠팡은 상세 조회 상한에 걸려도 사이트맵에서 사라진 공고만 내린다", async () => {
  const ids = Array.from(
    { length: MAX_DETAIL_FETCH + 1 },
    (_, index) => index + 1,
  );
  const details: string[] = [];
  const { result, lifecycles } = await collectAndSave(
    coupangCareersAdapter,
    (url) => {
      if (url.endsWith("/sitemap.xml")) return sitemap(ids);
      details.push(url);
      return new Response("<main>Location New York Apply now</main>");
    },
    ["1", String(MAX_DETAIL_FETCH + 1), String(MAX_DETAIL_FETCH + 2)],
  );
  expect(lifecycles).toEqual({
    "1": "active",
    [MAX_DETAIL_FETCH + 1]: "active",
    [MAX_DETAIL_FETCH + 2]: "not_seen",
  });
  expect(result.diagnostics.listComplete).toBe(false);
  expect(details).toHaveLength(MAX_DETAIL_FETCH);
  expect(details.some((url) => url.includes(`/${MAX_DETAIL_FETCH + 1}/`))).toBe(
    false,
  );
});

for (const [name, response] of [
  ["비어 있으면", () => sitemap([])],
  ["HTTP 오류를 반환하면", () => new Response(null, { status: 503 })],
  [
    "중간에서 잘리면",
    () =>
      new Response(
        "<urlset><url><loc>https://www.coupang.jobs/en/jobs/2/backend-engineer/</loc></url>",
      ),
  ],
] as const) {
  test(`쿠팡 사이트맵이 ${name} 이전 공고를 유지한다`, async () => {
    const { result, lifecycles } = await collectAndSave(
      coupangCareersAdapter,
      (url) => {
        if (!url.endsWith("/sitemap.xml")) throw new Error("상세를 요청했다");
        return response();
      },
    );
    expect(lifecycles).toEqual({ "1": "active" });
    expect(result.diagnostics).toMatchObject({
      status: "failed",
      listComplete: false,
    });
  });
}

test("쿠팡 사이트맵에서 읽은 식별자는 상세 조회가 실패해도 보존한다", async () => {
  const { result, lifecycles } = await collectAndSave(
    coupangCareersAdapter,
    (url) =>
      url.endsWith("/sitemap.xml")
        ? new Response(`<urlset>
        <url><loc>https://www.coupang.jobs/en/jobs/1/backend-engineer/</loc></url>
        <url><loc>https://www.coupang.jobs/en/jobs/2/delivery-driver/</loc></url>
        </urlset>`)
        : new Response(null, { status: 503 }),
    ["1", "2", "3"],
  );
  expect(result.diagnostics.status).toBe("partial");
  expect(lifecycles).toEqual({ "1": "active", "2": "active", "3": "not_seen" });
});

test("쿠팡은 제목과 무관하게 최근에 바뀐 공고부터 상세를 읽고, 연속으로 막히면 멈춘다", async () => {
  const details: string[] = [];
  const total = MAX_DETAIL_FETCH;
  const { result } = await collectAndSave(coupangCareersAdapter, (url) => {
    if (url.endsWith("/sitemap.xml"))
      return new Response(
        `<urlset>${Array.from(
          { length: total },
          (_, index) =>
            `<url><loc>https://www.coupang.jobs/en/jobs/${index + 1}/delivery-driver/</loc><lastmod>${index + 1 === total ? "2026-12-02" : "2026-12-01"}</lastmod></url>`,
        ).join("")}</urlset>`,
      );
    details.push(url);
    return new Response(null, { status: 503 });
  });
  expect(details[0]).toContain(`/${total}/`);
  expect(details.length).toBeGreaterThanOrEqual(DETAIL_FAILURE_LIMIT);
  expect(details.length).toBeLessThan(DETAIL_FAILURE_LIMIT * 2);
  expect(result.diagnostics).toMatchObject({
    status: "partial",
    listComplete: false,
  });
  expect(result.errors?.at(-1)).toContain("확인하지 않은 공고");
});

test("쿠팡은 상세 조회 시간이 상한을 넘으면 멈추고 남은 공고 수를 알린다", async () => {
  let detailCount = 0;
  const { result } = await collectAndSave(coupangCareersAdapter, (url) => {
    if (url.endsWith("/sitemap.xml"))
      return sitemap(Array.from({ length: 50 }, (_, index) => index + 1));
    detailCount++;
    setSystemTime(new Date(Date.now() + DETAIL_TIME_LIMIT_MS));
    return new Response("<main>Location New York Apply now</main>");
  });
  expect(detailCount).toBeLessThan(50);
  expect(result.diagnostics.listComplete).toBe(false);
  expect(result.errors?.at(-1)).toContain(
    `확인하지 않은 공고 ${50 - detailCount}건`,
  );
});

const emptyBodyCases: [string, SourceAdapter, (url: string) => Response][] = [
  [
    "네이버",
    naverCareersAdapter,
    (url) =>
      url.includes("loadJobList")
        ? Response.json({
            result: "Y",
            totalSize: 1,
            list: [{ annoId: 1, annoSubject: "마케팅 담당" }],
          })
        : new Response("<html><body></body></html>"),
  ],
  [
    "당근",
    daangnCareersAdapter,
    () =>
      Response.json({
        jobs: [
          {
            id: 1,
            title: "마케팅 담당",
            content: "",
            location: { name: "SEOUL" },
          },
        ],
        meta: { total: 1 },
      }),
  ],
  [
    "토스",
    tossAdapter,
    (url) => {
      if (url.includes("job-groups"))
        return Response.json({
          success: [{ jobs: [{ id: 1, title: "마케팅 담당", content: "" }] }],
        });
      if (url.includes("/posts"))
        return Response.json({ success: { results: [], next: null } });
      return new Response("<html></html>");
    },
  ],
  [
    "삼성",
    samsungCareersAdapter,
    (url) =>
      url.includes("detail.data")
        ? Response.json({
            data: { result: { title: "마케팅 담당" }, items: [] },
          })
        : new Response(
            '<ul><li><div><a data-value="1"></a><h3 class="title">마케팅 담당</h3></div></li></ul>',
          ),
  ],
];

for (const [company, adapter, respond] of emptyBodyCases) {
  test(`${company}는 본문이 빈 공고는 남기고 목록에서 사라진 공고는 내린다`, async () => {
    const { result, lifecycles } = await collectAndSave(adapter, respond, [
      "1",
      "2",
    ]);
    expect(result.diagnostics).toMatchObject({
      status: "partial",
      listComplete: true,
    });
    expect(lifecycles).toEqual({ "1": "active", "2": "not_seen" });
  });
}

for (const [name, stop, failure, complete] of [
  ["조회 상한에서 다음 쪽이 남으면 지난 공고를 유지한다", 40, false, false],
  ["둘째 쪽이 실패하면 지난 공고를 유지한다", 2, true, false],
  ["기존 상한을 지나 마지막 쪽까지 읽으면 빠진 공고를 내린다", 20, false, true],
] as const) {
  test(`토스 기사 목록은 ${name}`, async () => {
    const pages: number[] = [];
    const { result, lifecycles } = await collectAndSave(tossAdapter, (url) => {
      if (url.includes("job-groups")) {
        return Response.json({
          success: [
            {
              jobs: [
                {
                  id: 2,
                  title: "백엔드 개발자",
                  content: "Java 주문 서비스 개발",
                },
              ],
            },
          ],
        });
      }
      if (url.includes("/posts")) {
        const page = Number(new URL(url).searchParams.get("page"));
        pages.push(page);
        if (failure && page === stop)
          return new Response(null, { status: 503 });
        return Response.json({
          success: {
            results:
              page === (complete ? stop : 1)
                ? [{ cta: "/career/job-detail?job_id=3" }]
                : [],
            next: complete && page === stop ? null : `?page=${page + 1}`,
          },
        });
      }
      if (url.includes("job_id=3")) {
        return new Response(
          "<html><title>백엔드 개발자 - 토스</title><body>지원하기 Java 백엔드 주문 서비스 개발</body></html>",
        );
      }
      return new Response("<html></html>");
    });
    expect(lifecycles["1"]).toBe(complete ? "not_seen" : "active");
    expect(result.diagnostics.listComplete).toBe(complete);
    expect(pages).toEqual(
      Array.from({ length: stop }, (_, index) => index + 1),
    );
    if (failure) {
      expect(result.diagnostics.status).toBe("partial");
      expect(result.errors?.join(" ")).toContain(
        "기사 목록 2쪽: Error: HTTP 503",
      );
    }
    expect(lifecycles["3"]).toBe("active");
  });
}

for (const [name, listedCount] of [
  ["공식 목록과 기사에서 같은 공고를 찾아도 수집 건수를 유지한다", 1],
  [
    "전체 후보가 상세 상한을 넘어도 공식 목록을 빼고 상한 이내면 완료로 기록한다",
    80,
  ],
] as const) {
  test(`토스는 ${name}`, async () => {
    const listedIds = Array.from(
      { length: listedCount },
      (_, index) => index + 2,
    );
    const articleOnlyId = 1000;
    const detailIds: number[] = [];
    const { result, lifecycles } = await collectAndSave(tossAdapter, (url) => {
      if (url.includes("job-groups")) {
        return Response.json({
          success: [
            {
              jobs: listedIds.map((id) => ({
                id,
                title: "백엔드 개발자",
                content: "Java 주문 서비스 개발",
              })),
            },
          ],
        });
      }
      if (url.includes("/posts")) {
        return Response.json({
          success: {
            results: [...listedIds, articleOnlyId].map((id) => ({
              cta: `/career/job-detail?job_id=${id}`,
            })),
            next: null,
          },
        });
      }
      if (url.includes("/job-detail")) {
        const id = Number(new URL(url).searchParams.get("job_id"));
        detailIds.push(id);
        return id === articleOnlyId
          ? new Response(
              "<title>백엔드 개발자 - 토스</title><body>지원하기 Java 주문 서비스 개발</body>",
            )
          : new Response(null, { status: 404 });
      }
      return new Response("<html></html>");
    });
    expect(result.diagnostics).toMatchObject({
      status: "ok",
      listComplete: true,
      collectedCount: listedCount + 1,
    });
    expect(detailIds).toEqual([articleOnlyId]);
    expect(lifecycles["1"]).toBe("not_seen");
    for (const id of [...listedIds, articleOnlyId])
      expect(lifecycles[id]).toBe("active");
  });
}

test("네이버는 처음 상세가 차단된 공고와 뒤 공고를 모두 목록 근거로 저장한다", async () => {
  const detailIds: Array<string | null> = [];
  const { result, lifecycles } = await collectAndSave(
    naverCareersAdapter,
    (url) => {
      if (url.includes("loadJobList")) {
        return Response.json({
          result: "Y",
          totalSize: 3,
          list: [1, 2, 3].map((annoId) => ({
            annoId,
            annoSubject: "백엔드 개발자",
          })),
        });
      }
      const id = new URL(url).searchParams.get("annoId");
      detailIds.push(id);
      return id === "1"
        ? new Response("<main>Java 주문 서비스 개발 담당</main>")
        : new Response(null, { status: 403 });
    },
    ["4"],
  );
  expect(lifecycles).toEqual({
    "1": "active",
    "2": "active",
    "3": "active",
    "4": "active",
  });
  expect(detailIds).toEqual(["1", "2"]);
  expect(result.diagnostics).toMatchObject({
    status: "partial",
    listComplete: false,
    failedCount: 1,
  });
  expect(result.postings).toMatchObject([
    {
      identityHash: "naver-careers:1",
      discoveryMode: "official-detail",
      mainTasks: "Java 주문 서비스 개발 담당",
    },
    {
      identityHash: "naver-careers:2",
      discoveryMode: "official-listing",
      activeEvidence: "NAVER Careers 공식 목록에서 공고를 확인했다",
      mainTasks: "",
    },
    {
      identityHash: "naver-careers:3",
      discoveryMode: "official-listing",
      activeEvidence: "NAVER Careers 공식 목록에서 공고를 확인했다",
      mainTasks: "",
    },
  ]);
});
