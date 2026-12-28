import { expect, test } from "bun:test";
import { postingFromTossApiJob } from "./adapters/toss.ts";
import { parseDaangnJob } from "./adapters/daangn-careers.ts";
import { isOpenKoreaJob } from "./adapters/line-careers.ts";
import { postingFromWantedDetail } from "./adapters/wanted.ts";
import { parseWoowahanRecruit } from "./adapters/woowahan-careers.ts";
import { buildPostingCandidatePool } from "./candidate_pool.ts";
import type { Posting } from "./types.ts";
import { createPostingEligibilityPolicy } from "./validator.ts";

const policy = createPostingEligibilityPolicy();
const now = new Date("2026-11-21T00:00:00Z");

function posting(overrides: Partial<Posting>): Posting {
  return {
    source: "woowahan-careers",
    discoveryMode: "official-listing",
    company: "가상서비스",
    title: "백엔드 개발자",
    url: "https://example.com/jobs/1",
    linkType: "direct_posting",
    postingStatus: "open",
    activeEvidence: "합성 공고",
    openedAt: "",
    closesAt: "no_deadline",
    daysUntilClose: "no_deadline",
    closeUrgency: "no_deadline",
    category: "기술",
    summary: "",
    tags: [],
    skills: [],
    dueTime: "",
    mainTasks: "",
    requirements: "",
    preferred: "",
    ...overrides,
  };
}

// 낱말 목록으로 거르던 때 빠지던 공고다. 맞는지는 모델이 고르므로 코드는 모두 남긴다.
for (const overrides of [
  { title: "HR 플랫폼 백엔드 개발자" },
  { title: "Smart Contract Engineer" },
  { title: "마케팅 플랫폼 서버 개발자" },
  { title: "주문 시스템 담당", mainTasks: "가상 주문 흐름을 돌본다." },
  { title: "백엔드 개발자 (인턴)", employmentType: "인턴" },
  { title: "Product Designer" },
]) {
  test(`${overrides.title} 공고를 직무나 고용 형태로 빼지 않는다`, () => {
    expect(policy.evaluate(posting(overrides), now)).toEqual({
      eligible: true,
    });
  });
}

test("당근 어댑터에서 업무 헤더 앞의 LLM 서빙 설명을 후보풀까지 보존한다", () => {
  const item = parseDaangnJob({
    id: 1,
    title: "Software Engineer",
    location: { name: "서울" },
    content:
      "<p>LLM 서빙을 운영하는 팀입니다.</p><h2>이런 일을 해요</h2><p>배포 API를 개발해요.</p>",
  });
  expect(item).not.toBeNull();
  expect(policy.evaluate(item!, now)).toEqual({ eligible: true });
  const result = buildPostingCandidatePool([item!], {
    collectionRunId: "synthetic-run",
    collectedAt: now.toISOString(),
    requestedSource: "daangn-careers",
    configuredSources: ["daangn-careers"],
    wantedLimit: 1,
    includeTossArticles: false,
    sourceDiagnostics: [],
    errors: [],
  });
  expect(result.validationErrors).toEqual([]);
  expect(result.pool.candidates).toHaveLength(1);
});

test("당근 어댑터에서 AI 업무가 없는 백엔드 공고도 후보로 남긴다", () => {
  const item = parseDaangnJob({
    id: 2,
    title: "백엔드 엔지니어",
    location: { name: "서울" },
    content:
      "<p>광고 송출 API를 운영합니다.</p><h2>우대 사항</h2><p>LLM 서비스 개발 경험</p>",
  });
  expect(item).not.toBeNull();
  expect(policy.evaluate(item!, now)).toEqual({ eligible: true });
});

test("토스 어댑터에서도 일반 제목과 소개에 적힌 AI 업무를 통과시킨다", () => {
  const { posting: item } = postingFromTossApiJob(
    {},
    {
      id: 1,
      title: "Software Engineer",
      company_name: "가상서비스",
      content:
        "LLM 서빙 팀입니다. 주요 업무는 배포 API 개발입니다. 지원 자격 서버 개발 경험",
    },
  );
  expect(item).toBeDefined();
  expect(policy.evaluate(item!, now)).toEqual({ eligible: true });
});

test("우아한형제들 공고의 소개에서 업무 근거를 읽는다", () => {
  const item = parseWoowahanRecruit(
    {
      recruitSeq: 1,
      recruitNumber: "synthetic-1",
      recruitName: "Software Engineer",
    },
    "<p>LLM 서빙 팀입니다.</p><h2>주요 업무</h2><p>배포 API를 개발합니다.</p><h2>자격 요건</h2>서버 개발 경험",
  );
  expect(item).not.toBeNull();
  expect(policy.evaluate(item!, now)).toEqual({ eligible: true });
});

test("원티드 상세의 소개에서 AI 업무를 읽는다", () => {
  const item = postingFromWantedDetail(
    1,
    {
      status: "active",
      company: { name: "가상서비스" },
      position: "Software Engineer",
      detail: {
        intro: "LLM 서빙 팀입니다.",
        main_tasks: "배포 API를 개발합니다.",
      },
    },
    "broad",
  );
  expect(item).not.toBeNull();
  expect(policy.evaluate(item!, now)).toEqual({ eligible: true });
});

test("토스 어댑터는 직무, 일반 제목, 고용 형태로 빼지 않고 고용 형태를 남긴다", () => {
  for (const [title, employmentType] of [
    ["Server Developer", "정규직"],
    ["Sales Manager", "정규직"],
    ["HR Platform Backend Engineer", "계약직"],
  ]) {
    const { posting: item } = postingFromTossApiJob(
      {},
      {
        id: 2,
        title,
        company_name: "토스",
        content: "주요 업무 결제 플랫폼을 맡는다.",
        metadata: [{ name: "Employment_Type", value: employmentType }],
      },
    );
    expect(item).toMatchObject({ title, employmentType });
  }
});

test("LINE 어댑터는 공개된 한국 근무 공고만 남기고 직무와 고용 형태로 빼지 않는다", () => {
  const job = (overrides: Partial<Parameters<typeof isOpenKoreaJob>[0]>) => ({
    strapiId: 1,
    title: "Product Designer",
    publish: true,
    is_public: true,
    employment_type: [{ name: "Contract" }],
    job_unit: [{ name: "Business" }],
    cities: [{ name: "Bundang" }],
    ...overrides,
  });
  expect(isOpenKoreaJob(job({}))).toBe(true);
  expect(isOpenKoreaJob(job({ cities: [{ name: "Tokyo" }] }))).toBe(false);
  expect(isOpenKoreaJob(job({ is_public: false }))).toBe(false);
});
