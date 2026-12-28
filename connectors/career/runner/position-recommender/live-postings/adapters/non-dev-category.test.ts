import { afterEach, expect, test } from "bun:test";
import { coupangCareersAdapter } from "./coupang-careers.ts";
import { parseKraftonJob } from "./krafton-careers.ts";
import { naverCareersAdapter } from "./naver-careers.ts";
import { samsungCareersAdapter } from "./samsung-careers.ts";
import type { AdapterCollectionResult, SourceAdapter } from "../types.ts";

const originalFetch = globalThis.fetch;
afterEach(() => {
  globalThis.fetch = originalFetch;
});

async function firstPosting(
  adapter: SourceAdapter,
  respond: (url: string) => Response,
) {
  globalThis.fetch = (async (url: unknown) =>
    respond(String(url))) as typeof fetch;
  const result = (await adapter.collect({
    wantedLimit: 0,
  })) as AdapterCollectionResult;
  return result.postings[0];
}

test("크래프톤 마케팅 공고의 요약과 분류는 사이트가 준 부서다", () => {
  const job = {
    id: 1,
    title: "Game Marketing Manager",
    absolute_url: "https://job-boards.greenhouse.io/krafton/jobs/1",
    content: "&lt;p&gt;게임 마케팅&lt;/p&gt;",
  };
  expect(
    parseKraftonJob({ ...job, departments: [{ name: "Marketing" }] }),
  ).toMatchObject({ category: "Marketing", summary: "Marketing" });
  expect(parseKraftonJob(job)).toMatchObject({ category: "", summary: "" });
});

test("쿠팡 마케팅 공고에 기술 직무 분류가 붙지 않는다", async () => {
  const url = "https://www.coupang.jobs/en/jobs/1/marketing-manager/";
  const posting = await firstPosting(coupangCareersAdapter, (requested) =>
    requested.endsWith("/sitemap.xml")
      ? new Response(`<urlset><url><loc>${url}</loc></url></urlset>`)
      : new Response(
          "<h1>Marketing Manager</h1><p>Description 브랜드 광고를 맡는다 Location Seoul, South Korea Apply now</p>",
        ),
  );
  expect(posting).toMatchObject({ category: "" });
  expect(posting?.summary).not.toMatch(/AI|Engineering|Technology/);
});

test("네이버 경영지원 공고에 기술 직무 분류가 붙지 않는다", async () => {
  const posting = await firstPosting(naverCareersAdapter, (requested) =>
    requested.includes("loadJobList")
      ? Response.json({
          result: "Y",
          totalSize: 1,
          list: [{ annoId: 1, annoSubject: "경영지원 담당" }],
        })
      : new Response('<div class="detail_wrap">총무와 계약 관리</div>'),
  );
  expect(posting).toMatchObject({
    category: "",
    summary: "NAVER Careers 공식 공고",
  });
});

test("삼성 마케팅 공고에 기술 직무 분류가 붙지 않는다", async () => {
  const posting = await firstPosting(samsungCareersAdapter, (requested) =>
    requested.includes("list.data")
      ? new Response(
          '<li><div><a data-value="1"></a><h3 class="title">마케팅 담당</h3></div></li>',
        )
      : Response.json({
          data: {
            result: { title: "마케팅 담당", introKr: "브랜드 마케팅 조직" },
          },
        }),
  );
  expect(posting).toMatchObject({
    category: "",
    summary: "브랜드 마케팅 조직",
  });
});
