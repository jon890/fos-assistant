import { afterEach, expect, test } from "bun:test";
import { contextVersion } from "../lib/career-store/context.ts";
import { PositionStore } from "../lib/career-store/positions/store.ts";
import {
  cleanupCareerWorkspaces,
  createCareerWorkspace,
} from "../lib/career-store/test-support.ts";
import { parseCjPosting } from "./live-postings/adapters/cj-careers.ts";
import { coupangCareersAdapter } from "./live-postings/adapters/coupang-careers.ts";
import { daangnCareersAdapter } from "./live-postings/adapters/daangn-careers.ts";
import { kakaomobilityAdapter } from "./live-postings/adapters/kakaomobility.ts";
import { kakaopayAdapter } from "./live-postings/adapters/kakaopay.ts";
import { kraftonCareersAdapter } from "./live-postings/adapters/krafton-careers.ts";
import { kurlyCareersAdapter } from "./live-postings/adapters/kurly-careers.ts";
import { lineCareersAdapter } from "./live-postings/adapters/line-careers.ts";
import { naverCareersAdapter } from "./live-postings/adapters/naver-careers.ts";
import { samsungCareersAdapter } from "./live-postings/adapters/samsung-careers.ts";
import { skCareersAdapter } from "./live-postings/adapters/sk-careers.ts";
import { tossAdapter } from "./live-postings/adapters/toss.ts";
import { buildPostingCandidatePool } from "./live-postings/candidate_pool.ts";
import type {
  AdapterCollectionResult,
  Posting,
  SourceAdapter,
} from "./live-postings/types.ts";

const originalFetch = globalThis.fetch;
afterEach(() => {
  globalThis.fetch = originalFetch;
  cleanupCareerWorkspaces();
});

const emptyHtml = () => new Response("<html><body></body></html>");
const cases: [string, SourceAdapter, (url: string) => Response][] = [
  ["당근", daangnCareersAdapter, () => Response.json({ jobs: [] })],
  ["크래프톤", kraftonCareersAdapter, () => Response.json({ jobs: [] })],
  [
    "LINE",
    lineCareersAdapter,
    () => Response.json({ result: { data: { allStrapiJobs: { edges: [] } } } }),
  ],
  [
    "SK",
    skCareersAdapter,
    () => Response.json({ success: true, totalCount: 1, list: [] }),
  ],
  ["컬리", kurlyCareersAdapter, emptyHtml],
  ["삼성", samsungCareersAdapter, emptyHtml],
  [
    "네이버",
    naverCareersAdapter,
    () => Response.json({ result: "Y", totalSize: 1, list: [] }),
  ],
  ["쿠팡", coupangCareersAdapter, () => new Response("<urlset/>")],
  [
    "카카오페이",
    kakaopayAdapter,
    (url) =>
      url.includes("job-list")
        ? Response.json({ jobList: [], totalJobCount: 1, totalPage: 1 })
        : emptyHtml(),
  ],
  ["카카오모빌리티", kakaomobilityAdapter, emptyHtml],
  [
    "토스",
    tossAdapter,
    (url) =>
      url.includes("job-groups")
        ? Response.json({ success: [] })
        : url.includes("/posts")
          ? Response.json({ success: { results: [] } })
          : emptyHtml(),
  ],
];

function postingFor(source: Posting["source"]): Posting {
  const posting = parseCjPosting(
    {
      zz_jo_num: "1",
      zz_title: "백엔드 개발자",
      zz_open_yn: "Y",
      zz_close_yn: "N",
      zz_till_hire: "Y",
      company: "F97",
      compnm: "가온상점",
    },
    "",
  );
  if (!posting) throw new Error("시험용 공고가 없다");
  return {
    ...posting,
    source,
    identityHash: `${source}:1`,
    url: "https://example.org/jobs/1",
  };
}

async function save(
  store: PositionStore,
  result: AdapterCollectionResult,
  collectedAt: string,
) {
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
    `collection:${pool.collectionRunId}`,
  );
}

function savePrevious(store: PositionStore, source: SourceAdapter["id"]) {
  return save(
    store,
    {
      postings: [postingFor(source)],
      diagnostics: {
        source: source,
        status: "ok",
        listComplete: true,
        collectedCount: 1,
        skippedCount: 0,
        failedCount: 0,
        discoveryModes: ["official-listing"],
        message: "이전 공고 수집",
      },
    },
    "2026-08-01T00:00:00.000Z",
  );
}

for (const [name, adapter, response] of cases) {
  test(`${name}의 근거 없는 빈 목록을 저장해도 지난 공고는 활성 상태로 남는다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    await savePrevious(store, adapter.id);

    globalThis.fetch = (async (url: unknown) =>
      response(String(url))) as typeof fetch;
    const result = await adapter.collect({
      targetRoleOnly: true,
      wantedLimit: 0,
    });
    if (Array.isArray(result)) throw new Error("수집 진단이 없다");
    await save(store, result, "2026-08-02T00:00:00.000Z");
    const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
      SELECT lifecycle FROM positions WHERE identity_hash = ${`${adapter.id}:1`}
    `;
    expect(rows).toEqual([{ lifecycle: "active" }]);
    expect(result.diagnostics).toMatchObject({
      status: "failed",
      listComplete: false,
    });
    expect(result.errors?.length).toBeGreaterThan(0);
  });
}

const verifiedEmptyCases: [string, SourceAdapter, unknown][] = [
  ["당근", daangnCareersAdapter, { jobs: [], meta: { total: 0 } }],
  ["크래프톤", kraftonCareersAdapter, { jobs: [], meta: { total: 0 } }],
  ["SK", skCareersAdapter, { success: true, totalCount: 0, list: [] }],
  ["네이버", naverCareersAdapter, { result: "Y", totalSize: 0, list: [] }],
];

for (const [name, adapter, response] of verifiedEmptyCases) {
  test(`${name}는 공식 전체 건수가 0이면 빈 목록을 완료로 기록한다`, async () => {
    globalThis.fetch = (async (_url: unknown) =>
      Response.json(response)) as typeof fetch;
    const result = await adapter.collect({
      targetRoleOnly: true,
      wantedLimit: 0,
    });
    expect(result).toMatchObject({
      postings: [],
      diagnostics: { status: "ok", listComplete: true },
    });
  });
}

test("카카오페이는 둘째 쪽이 실패해도 첫 쪽 공고를 계속 확인한다", async () => {
  const job = {
    realId: "1",
    companyCodeId: "kpay",
    statusCode: "PROGRESS",
    closeFlag: false,
    notApplyFlag: false,
    jobOfferTitle: "백엔드 개발자",
    introduction:
      '<a href="https://kakaopay.career.greetinghr.com/ko/o/1">지원</a>',
  };
  const requests: string[] = [];
  globalThis.fetch = (async (input: unknown) => {
    const url = new URL(String(input));
    const page = url.searchParams.get("page");
    if (page) requests.push(page);
    if (page === "1") {
      return Response.json({ jobList: [job], totalJobCount: 2, totalPage: 2 });
    }
    if (page === "2") return new Response("", { status: 403 });
    if (url.pathname.endsWith("/job-detail")) return Response.json(job);
    return emptyHtml();
  }) as typeof fetch;
  const result = await kakaopayAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(requests).toEqual(["1", "2"]);
  expect(result).toMatchObject({
    postings: [{ identityHash: "kakaopay:1" }],
    diagnostics: { status: "partial", listComplete: false },
  });
});

test("네이버가 전체 건수보다 적은 공고를 보내면 수집한 공고가 있어도 목록 완료로 보지 않는다", async () => {
  globalThis.fetch = (async (input: unknown) => {
    if (String(input).includes("loadJobList")) {
      return Response.json({
        result: "Y",
        totalSize: 2,
        list: [
          { annoId: 1, annoSubject: "백엔드 개발자", empTypeCdNm: "정규직" },
        ],
      });
    }
    return new Response(
      "<h1>백엔드 개발자</h1><p>Java와 Spring으로 서버를 개발합니다.</p>",
    );
  }) as typeof fetch;
  const result = await naverCareersAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(result).toMatchObject({
    diagnostics: { status: "ok", listComplete: false },
  });
});

test("네이버는 더보기와 같은 목록 위치를 요청해 마지막 쪽 공고까지 확인한다", async () => {
  const offsets: number[] = [];
  globalThis.fetch = (async (input: unknown) => {
    const url = new URL(String(input));
    const firstIndex = url.searchParams.get("firstIndex");
    if (firstIndex === null) return new Response("<h1>백엔드 개발자</h1>");
    const offset = Number(firstIndex);
    offsets.push(offset);
    return Response.json({
      result: "Y",
      totalSize: 21,
      list: Array.from({ length: offset === 20 ? 1 : 10 }, (_, index) => ({
        annoId: offset + index + 1,
        annoSubject: "백엔드 개발자",
      })),
    });
  }) as typeof fetch;
  const result = await naverCareersAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(offsets).toEqual([0, 10, 20]);
  expect(result).toMatchObject({
    diagnostics: { status: "ok", listComplete: true, collectedCount: 21 },
  });
});

test("네이버는 다음 목록이 차단되면 첫 쪽을 넘기고 목록을 미완료로 기록한다", async () => {
  const offsets: number[] = [];
  let detailRequests = 0;
  globalThis.fetch = (async (input: unknown) => {
    const url = new URL(String(input));
    const firstIndex = url.searchParams.get("firstIndex");
    if (firstIndex === null) {
      detailRequests++;
      return new Response("<h1>백엔드 개발자</h1>");
    }
    const offset = Number(firstIndex);
    offsets.push(offset);
    if (offset !== 0) return new Response("", { status: 403 });
    return Response.json({
      result: "Y",
      totalSize: 21,
      list: [{ annoId: 1, annoSubject: "백엔드 개발자" }],
    });
  }) as typeof fetch;
  const result = await naverCareersAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(offsets).toEqual([0, 10]);
  expect(detailRequests).toBe(0);
  expect(result).toMatchObject({
    postings: [{ identityHash: "naver-careers:1" }],
    diagnostics: { status: "partial", listComplete: false },
  });
});

test("삼성이 공고가 없다는 안내를 모든 회사에서 보내면 목록 완료로 기록한다", async () => {
  globalThis.fetch = (async (_url: unknown) =>
    new Response(
      '<div data-value="0"><p>진행 중인 채용 공고가 없습니다.</p></div>',
    )) as typeof fetch;
  const result = await samsungCareersAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(result).toMatchObject({
    postings: [],
    diagnostics: { status: "ok", listComplete: true },
  });
});

const ambiguousTitle = "주문 시스템 담당";
const imageOnly = () => new Response('<img alt="" src="/poster.png">');
const greetingList = () => new Response('<a href="/ko/o/1">채용 공고</a>');
const kakaoPayJob = {
  realId: "1",
  companyCodeId: "kpay",
  statusCode: "PROGRESS",
  closeFlag: false,
  notApplyFlag: false,
  jobOfferTitle: ambiguousTitle,
};
const incompleteDetailCases: typeof cases = [
  [
    "당근",
    daangnCareersAdapter,
    () =>
      Response.json({
        jobs: [
          {
            id: 1,
            title: ambiguousTitle,
            location: { name: "서울" },
            content: "<img src='/poster.png'>",
          },
        ],
        meta: { total: 1 },
      }),
  ],
  [
    "삼성",
    samsungCareersAdapter,
    (url) =>
      url.includes("/list.data")
        ? new Response(
            `<li><div><a data-value="1"></a><h3 class="title">${ambiguousTitle}</h3></div></li>`,
          )
        : Response.json({
            success: true,
            data: {
              result: {
                title: ambiguousTitle,
                introKr: "<img src='/poster.png'>",
              },
            },
          }),
  ],
  [
    "네이버",
    naverCareersAdapter,
    (url) =>
      url.includes("loadJobList")
        ? Response.json({
            result: "Y",
            totalSize: 1,
            list: [{ annoId: 1, annoSubject: ambiguousTitle }],
          })
        : new Response(
            `<title>${ambiguousTitle}</title><main><img src="/poster.png"></main>`,
          ),
  ],
  [
    "컬리",
    kurlyCareersAdapter,
    (url) => (url.endsWith("/recruiting") ? greetingList() : imageOnly()),
  ],
  [
    "카카오모빌리티",
    kakaomobilityAdapter,
    (url) => (url.endsWith("/guide") ? greetingList() : imageOnly()),
  ],
  [
    "카카오페이 채용 페이지",
    kakaopayAdapter,
    (url) =>
      url.includes("job-list")
        ? Response.json({ jobList: [], totalJobCount: 0, totalPage: 0 })
        : url.endsWith("/main")
          ? greetingList()
          : imageOnly(),
  ],
  [
    "카카오페이 API",
    kakaopayAdapter,
    (url) =>
      url.includes("job-list")
        ? Response.json({
            jobList: [kakaoPayJob],
            totalJobCount: 1,
            totalPage: 1,
          })
        : url.includes("job-detail")
          ? Response.json({})
          : url.endsWith("/main")
            ? greetingList()
            : new Response("<main>마감된 공고입니다.</main>"),
  ],
  [
    "쿠팡",
    coupangCareersAdapter,
    (url) =>
      url.endsWith("/sitemap.xml")
        ? new Response(
            "<urlset><url><loc>https://www.coupang.jobs/en/jobs/1/backend-engineer/</loc></url></urlset>",
          )
        : imageOnly(),
  ],
  [
    "토스 공식 목록",
    tossAdapter,
    (url) =>
      url.includes("job-groups")
        ? Response.json({
            success: [
              {
                jobs: [
                  {
                    id: 1,
                    title: ambiguousTitle,
                    content: "<img src='/poster.png'>",
                  },
                ],
              },
            ],
          })
        : url.includes("/posts")
          ? Response.json({ success: { results: [] } })
          : emptyHtml(),
  ],
  [
    "토스 상세 페이지",
    tossAdapter,
    (url) =>
      url.includes("job-groups")
        ? Response.json({
            success: [
              {
                jobs: [
                  {
                    id: 2,
                    title: "백엔드 개발자",
                    content: "Java 서비스 개발",
                  },
                ],
              },
            ],
          })
        : url.includes("/posts")
          ? Response.json({ success: { results: [] } })
          : url.includes("/job-detail")
            ? imageOnly()
            : new Response('<a href="/career/job-detail?job_id=1">공고</a>'),
  ],
];

for (const [name, adapter, response] of incompleteDetailCases) {
  test(`${name}의 목록에는 있지만 상세가 비어 있으면 이전 활성 공고를 유지한다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    await savePrevious(store, adapter.id);

    globalThis.fetch = (async (url: unknown) =>
      response(String(url))) as typeof fetch;
    const result = await adapter.collect({
      targetRoleOnly: true,
      wantedLimit: 0,
    });
    if (Array.isArray(result)) throw new Error("수집 진단이 없다");
    expect(result.diagnostics).toMatchObject({
      status: "partial",
      listComplete: true,
    });
    expect(result.diagnostics.failedCount).toBeGreaterThan(0);
    expect(result.errors?.join(" ")).toContain("읽을 본문이 없어");
    await save(store, result, "2026-08-02T00:00:00.000Z");
    const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
      SELECT lifecycle FROM positions WHERE identity_hash = ${`${adapter.id}:1`}
    `;
    expect(rows).toEqual([{ lifecycle: "active" }]);
  });
}

for (const [title, expectedCount] of [
  ["백엔드 개발자", 1],
  ["백엔드 개발자 (계약직)", 0],
] as const) {
  test(`토스는 본문이 비어도 제목으로 판정 가능한 ${title} 공고를 실패로 세지 않는다`, async () => {
    globalThis.fetch = (async (input: unknown) => {
      const url = String(input);
      if (url.includes("job-groups"))
        return Response.json({
          success: [{ jobs: [{ id: 1, title, content: "" }] }],
        });
      if (url.includes("/posts"))
        return Response.json({ success: { results: [] } });
      return emptyHtml();
    }) as typeof fetch;
    const result = await tossAdapter.collect({
      targetRoleOnly: true,
      wantedLimit: 0,
    });
    expect(result).toMatchObject({
      diagnostics: {
        status: "ok",
        listComplete: true,
        failedCount: 0,
        collectedCount: expectedCount,
      },
    });
  });
}
