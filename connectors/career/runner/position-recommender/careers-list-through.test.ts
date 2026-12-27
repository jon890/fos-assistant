import { afterEach, expect, test } from "bun:test";
import { contextVersion } from "../lib/career-store/context.ts";
import { PositionStore } from "../lib/career-store/positions/store.ts";
import {
  cleanupCareerWorkspaces,
  createCareerWorkspace,
} from "../lib/career-store/test-support.ts";
import { cjCareersAdapter } from "./live-postings/adapters/cj-careers.ts";
import { kakaobankCareersAdapter } from "./live-postings/adapters/kakaobank-careers.ts";
import { woowahanCareersAdapter } from "./live-postings/adapters/woowahan-careers.ts";
import { buildPostingCandidatePool } from "./live-postings/candidate_pool.ts";
import type { AdapterCollectionResult } from "./live-postings/types.ts";

const originalFetch = globalThis.fetch;
const title = "백엔드 개발자";
const html =
  "<h1>백엔드 개발자</h1><h2>담당할 업무</h2><p>주문 서버를 개발합니다.</p><h2>지원자격</h2><p>Java 개발 경험</p>";

afterEach(() => {
  globalThis.fetch = originalFetch;
  cleanupCareerWorkspaces();
});

const sites = [
  {
    name: "우아한형제들",
    adapter: woowahanCareersAdapter,
    pageSize: 200,
    confirmsZero: true,
    page(url: URL) {
      const page = url.searchParams.get("page");
      return page === null ? null : Number(page) + 1;
    },
    list(ids: (number | null)[], page: number, total: number) {
      return {
        code: "2000",
        data: {
          list: ids.map((id) =>
            id === null
              ? null
              : {
                  recruitNumber: String(id),
                  recruitName: title,
                },
          ),
          pageNumber: page,
          totalSize: total,
          totalPageNumber: Math.ceil(total / this.pageSize),
        },
      };
    },
    detail(url: URL) {
      return Response.json({
        code: "2000",
        data: {
          recruitNumber: url.pathname.split("/").at(-1),
          recruitName: title,
          recruitContents: html,
        },
      });
    },
  },
  {
    name: "CJ",
    adapter: cjCareersAdapter,
    pageSize: 120,
    confirmsZero: false,
    page(url: URL, init?: RequestInit) {
      return url.pathname.endsWith("/searchNewGonggoList.fo")
        ? Number((init?.body as URLSearchParams).get("pageVal"))
        : null;
    },
    list(ids: (number | null)[], _page: number, total: number) {
      return {
        ErrorCode: 0,
        ds_newRecruitList: ids.map((id) =>
          id === null
            ? null
            : {
                zz_jo_num: String(id),
                zz_title: title,
                zz_open_yn: "Y",
                zz_close_yn: "N",
                zz_till_hire: "Y",
                company: "F97",
                compnm: "가온상점",
                tot_cnt: total,
              },
        ),
      };
    },
    detail() {
      return new Response(html);
    },
  },
  {
    name: "카카오뱅크",
    adapter: kakaobankCareersAdapter,
    pageSize: 100,
    confirmsZero: true,
    page(url: URL, init?: RequestInit) {
      return url.pathname.endsWith("/search")
        ? (JSON.parse(String(init?.body)).pageNumber as number)
        : null;
    },
    list(ids: (number | null)[], page: number, total: number) {
      return {
        list: ids.map((id) =>
          id === null
            ? null
            : {
                recruitNoticeSn: id,
                recruitNoticeName: title,
                recruitClassName: "서버 개발",
                receiveStartDatetime: "",
                receiveEndDatetime: "",
              },
        ),
        paging: {
          pageNumber: page,
          totalPages: Math.ceil(total / this.pageSize),
          totalElements: total,
        },
      };
    },
    detail() {
      return Response.json({ contents: html });
    },
  },
] as const;

async function collect(
  site: (typeof sites)[number],
  listing: (page: number) => unknown,
  detailOverride?: (url: URL) => Response,
) {
  globalThis.fetch = (async (input: unknown, init?: RequestInit) => {
    const url = new URL(String(input));
    const page = site.page(url, init);
    if (page !== null) {
      const response = listing(page);
      return response instanceof Response ? response : Response.json(response);
    }
    return detailOverride ? detailOverride(url) : site.detail(url);
  }) as typeof fetch;
  const result = await site.adapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  if (Array.isArray(result)) throw new Error("수집 진단이 없다");
  return result;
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

const woowahan = sites[0];
const ambiguousTitle = "주문 시스템 담당";

function woowahanListWithTitle(title: string) {
  const response = woowahan.list([1], 1, 1);
  return {
    ...response,
    data: {
      ...response.data,
      list: [{ recruitNumber: "1", recruitName: title }],
    },
  };
}

function woowahanDetailWithBody(title: string, contents: string | null) {
  return Response.json({
    code: "2000",
    data: { recruitNumber: "1", recruitName: title, recruitContents: contents },
  });
}

for (const [description, contents] of [
  ["null", null],
  ["빈 문자열", ""],
  ["이미지", '<img alt="" src="/poster.png">'],
] as const) {
  test(`우아한형제들의 직무를 알 수 없는 제목에 본문이 ${description}이면 지난 공고를 유지한다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    const listing = () => woowahanListWithTitle(ambiguousTitle);
    const yesterday = await collect(woowahan, listing, () =>
      woowahanDetailWithBody(
        ambiguousTitle,
        "<h2>담당 업무</h2><p>Java 백엔드 서버를 개발합니다.</p>",
      ),
    );
    expect(yesterday.postings).toHaveLength(1);
    await save(store, yesterday, "2026-08-01T00:00:00.000Z");

    const result = await collect(woowahan, listing, () =>
      woowahanDetailWithBody(ambiguousTitle, contents),
    );
    expect(result).toMatchObject({
      postings: [],
      diagnostics: { status: "partial", listComplete: true, failedCount: 1 },
    });
    expect(result.errors?.[0]).toContain("제목만으로 직무를 판단할 수 없다");
    await save(store, result, "2026-08-02T00:00:00.000Z");
    const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
      SELECT lifecycle FROM positions
    `;
    expect(rows).toEqual([{ lifecycle: "active" }]);
  });
}

test("우아한형제들은 계약직 제목을 정상적으로 제외하고 상세를 요청하지 않는다", async () => {
  let detailRequests = 0;
  const result = await collect(
    woowahan,
    () => woowahanListWithTitle("주문 시스템 담당 (계약직)"),
    () => {
      detailRequests++;
      return woowahanDetailWithBody("주문 시스템 담당 (계약직)", null);
    },
  );
  expect(detailRequests).toBe(0);
  expect(result).toMatchObject({
    postings: [],
    diagnostics: {
      status: "ok",
      listComplete: true,
      skippedCount: 1,
      failedCount: 0,
    },
  });
});

for (const site of sites.filter(
  ({ adapter }) => adapter.id !== "kakaobank-careers",
)) {
  test(`${site.name}의 본문 절을 확인하지 못해도 이번 공고는 남기고 목록에서 빠진 공고는 내린다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    const yesterday = await collect(site, (page) => site.list([1, 2], page, 2));
    await save(store, yesterday, "2026-08-01T00:00:00.000Z");

    const result = await collect(
      site,
      (page) => site.list([1], page, 1),
      () =>
        site.adapter.id === "woowahan-careers"
          ? Response.json({
              code: "2000",
              data: {
                recruitNumber: "1",
                recruitName: title,
                recruitContents: null,
              },
            })
          : new Response('<img alt="" src="/poster.png">'),
    );
    expect(result.diagnostics).toMatchObject({
      status: "ok",
      listComplete: true,
      failedCount: 0,
    });
    expect(result.errors?.[0]).toContain("업무와 자격을 찾지 못했다");
    expect(result.diagnostics.message).toContain("detail_warnings=1");
    await save(store, result, "2026-08-02T00:00:00.000Z");

    const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
      SELECT lifecycle FROM positions ORDER BY identity_hash
    `;
    expect(rows).toEqual([{ lifecycle: "active" }, { lifecycle: "not_seen" }]);
  });
}

for (const site of sites) {
  test(`${site.name}는 필수 항목이 빠진 행만 건너뛰고 어제 공고를 유지한다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    const yesterday = await collect(site, (page) => site.list([9], page, 1));
    await save(store, yesterday, "2026-08-01T00:00:00.000Z");
    const result = await collect(site, (page) => site.list([null, 1], page, 2));
    expect(result.diagnostics).toMatchObject({
      status: "partial",
      listComplete: false,
      failedCount: 1,
    });
    expect(result.errors?.[0]).toContain("필수 항목이 빠진 공고 1건");
    expect(result.postings.map(({ identityHash }) => identityHash)).toEqual([
      `${site.adapter.id}:1`,
    ]);
    await save(store, result, "2026-08-02T00:00:00.000Z");
    const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
      SELECT lifecycle FROM positions WHERE identity_hash = ${`${site.adapter.id}:9`}
    `;
    expect(rows).toEqual([{ lifecycle: "active" }]);
  });

  test(`${site.name}는 둘째 쪽이 막혀도 첫 쪽 공고를 저장하고 어제 공고를 유지한다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    const yesterday = await collect(site, (page) => site.list([9], page, 1));
    await save(store, yesterday, "2026-08-01T00:00:00.000Z");
    const result = await collect(site, (page) =>
      page === 1
        ? site.list([1], page, site.pageSize + 1)
        : new Response("", { status: 403 }),
    );
    expect(result.diagnostics).toMatchObject({
      status: "partial",
      listComplete: false,
      failedCount: 1,
    });
    expect(result.errors?.[0]).toContain("목록 2쪽: Error: HTTP 403");
    expect(result.postings.map(({ identityHash }) => identityHash)).toEqual([
      `${site.adapter.id}:1`,
    ]);
    await save(store, result, "2026-08-02T00:00:00.000Z");
    const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
      SELECT lifecycle FROM positions ORDER BY identity_hash
    `;
    expect(rows).toEqual([{ lifecycle: "active" }, { lifecycle: "active" }]);
  });

  test(`${site.name}는 읽은 건수가 전체와 다르거나 전체 건수가 바뀌면 읽은 공고를 유지한다`, async () => {
    const fewer = await collect(site, (page) => site.list([1], page, 2));
    expect(fewer.diagnostics).toMatchObject({
      status: "ok",
      listComplete: false,
      failedCount: 0,
    });
    expect(fewer.diagnostics.message).toContain(
      "읽은 공고 수와 전체 건수가 다르다",
    );
    expect(fewer.postings).toHaveLength(1);

    const changed = await collect(site, (page) =>
      site.list([page], page, site.pageSize + page),
    );
    expect(changed.diagnostics).toMatchObject({
      status: "ok",
      listComplete: false,
      failedCount: 0,
    });
    expect(changed.diagnostics.message).toContain(
      "전체 건수나 쪽 수가 달라졌다",
    );
    expect(changed.postings.map(({ identityHash }) => identityHash)).toEqual([
      `${site.adapter.id}:1`,
      `${site.adapter.id}:2`,
    ]);
  });

  test(`${site.name}는 같은 공고만 다시 나오는 쪽에서 읽기를 멈춘다`, async () => {
    const seenPages: number[] = [];
    const result = await collect(site, (page) => {
      seenPages.push(page);
      return site.list([1], page, site.pageSize * 3);
    });
    expect(seenPages).toEqual([1, 2]);
    expect(result.diagnostics).toMatchObject({
      status: "ok",
      listComplete: false,
      failedCount: 0,
    });
    expect(result.diagnostics.message).toContain(
      "같은 공고가 목록에 다시 나왔다",
    );
    expect(result.postings).toHaveLength(1);
  });

  test(`${site.name}의 빈 목록과 응답 형식 변경, 상세 요청 실패는 어제 공고를 내리지 않는다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    const yesterday = await collect(site, (page) => site.list([1], page, 1));
    expect(yesterday.postings).toHaveLength(1);
    expect(yesterday.diagnostics).toMatchObject({
      status: "ok",
      listComplete: true,
    });
    await save(store, yesterday, "2026-08-01T00:00:00.000Z");

    const empty = await collect(site, (page) => site.list([], page, 1));
    const malformed = await collect(site, () => ({}));
    const detailFailed = await collect(
      site,
      (page) => site.list([2], page, 1),
      () => new Response("{}", { status: 503 }),
    );
    for (const [index, result] of [empty, malformed, detailFailed].entries()) {
      expect(result.diagnostics).toMatchObject(
        index < 2
          ? { status: "failed", listComplete: false }
          : { status: "partial", listComplete: true },
      );
      expect(result.errors?.length).toBeGreaterThan(0);
      await save(store, result, `2026-08-02T00:00:0${index}.000Z`);
      const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
        SELECT lifecycle FROM positions WHERE identity_hash = ${`${site.adapter.id}:1`}
      `;
      expect(rows).toEqual([{ lifecycle: "active" }]);
    }
  });

  test(`${site.name}의 다음 쪽을 읽고, 상한 뒤에 남은 쪽이 있으면 어제 공고를 유지한다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    const total = site.pageSize + 1;
    const seenPages: number[] = [];
    const complete = await collect(site, (page) => {
      seenPages.push(page);
      return site.list(
        page === 1
          ? Array.from({ length: site.pageSize }, (_, index) => index + 1)
          : [total],
        page,
        total,
      );
    });
    expect(seenPages).toEqual([1, 2]);
    expect(complete.diagnostics).toMatchObject({
      status: "ok",
      listComplete: true,
    });
    expect(complete.postings.at(-1)?.identityHash).toBe(
      `${site.adapter.id}:${total}`,
    );
    await save(store, complete, "2026-08-01T00:00:00.000Z");

    seenPages.length = 0;
    const capped = await collect(site, (page) => {
      seenPages.push(page);
      return site.list(
        Array.from(
          { length: site.pageSize },
          (_, index) => 1000 + (page - 1) * site.pageSize + index,
        ),
        page,
        site.pageSize * 21,
      );
    });
    expect(seenPages).toHaveLength(20);
    expect(capped.diagnostics).toMatchObject({
      status: "ok",
      listComplete: false,
    });
    expect(capped.postings.length).toBeGreaterThan(0);
    await save(store, capped, "2026-08-02T00:00:00.000Z");
    const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
      SELECT lifecycle FROM positions WHERE identity_hash = ${`${site.adapter.id}:${total}`}
    `;
    expect(rows).toEqual([{ lifecycle: "active" }]);
  });

  test(`${site.name}의 빈 목록은 전체 0건을 명시할 때만 어제 공고를 내린다`, async () => {
    const { db } = createCareerWorkspace();
    const store = new PositionStore(db);
    const yesterday = await collect(site, (page) => site.list([1], page, 1));
    await save(store, yesterday, "2026-08-01T00:00:00.000Z");
    const result = await collect(site, (page) => site.list([], page, 0));
    expect(result.postings).toEqual([]);
    expect(result.diagnostics).toMatchObject(
      site.confirmsZero
        ? { status: "ok", listComplete: true }
        : { status: "failed", listComplete: false },
    );
    await save(store, result, "2026-08-02T00:00:00.000Z");
    const rows = await db.queryRaw<Array<{ lifecycle: string }>>`
      SELECT lifecycle FROM positions WHERE identity_hash = ${`${site.adapter.id}:1`}
    `;
    expect(rows).toEqual([
      { lifecycle: site.confirmsZero ? "not_seen" : "active" },
    ]);
  });
}
