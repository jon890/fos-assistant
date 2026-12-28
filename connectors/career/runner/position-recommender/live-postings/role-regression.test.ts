import { expect, test } from "bun:test";
import { postingFromTossApiJob } from "./adapters/toss.ts";
import { parseDaangnJob } from "./adapters/daangn-careers.ts";
import { isKoreaEngineeringJob } from "./adapters/line-careers.ts";
import { postingFromWantedDetail } from "./adapters/wanted.ts";
import {
  parseWoowahanRecruit,
  woowahanListCandidates,
} from "./adapters/woowahan-careers.ts";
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

// 2026-11-21 브리핑 상위 공고의 제목·업무 형태와 REQ1의 추가 양성 사례.
for (const [company, title, mainTasks] of [
  [
    "당근",
    "백엔드 엔지니어 (Content & User Understanding)",
    "LLM API로 콘텐츠를 분류하고 분류 품질을 평가한다.",
  ],
  [
    "크래프톤",
    "AI Native Full Stack Engineer",
    "Kotlin과 Python으로 AI 제품을 만들고 추론을 연결한다.",
  ],
  [
    "42dot",
    "Software Engineer (Personalized & Proactive Agent)",
    "대화의 맥락을 기억하고 먼저 제안하는 기능과 Agent 평가를 구현한다.",
  ],
  ["당근", "AI Platform Engineer", "Agent Runtime과 MCP 연동 기능을 개발한다."],
  [
    "LINE Pay Plus",
    "Software Engineer (AI/Data Platform)",
    "Spring과 Kafka를 쓰는 서비스에 RAG 검색을 붙인다.",
  ],
  [
    "당근",
    "백엔드 엔지니어 (피드 ML Data Platform)",
    "실서비스 추천 엔진과 임베딩 플랫폼을 개발하고 운영한다.",
  ],
  ["가상서비스", "MLOps Engineer", "LLM 서빙의 배포와 운영을 자동화한다."],
  ["가상서비스", "Software Engineer", "LLM 서빙 API와 모델 배포를 운영한다."],
  ["가상서비스", "AI Product Engineer", ""],
  ["가상서비스", "Software Engineer (AI Assistant)", ""],
  [
    "가상서비스",
    "백엔드 엔지니어",
    "실서비스 피드에 사용자 임베딩을 적용하고 운영한다.",
  ],
  ["가상서비스", "Software Engineer", "대화형 에이전트를 개발한다."],
  ["가상서비스", "Backend Engineer", "서비스의 ML 추천 기능을 개발한다."],
  [
    "가상서비스",
    "검색 서버 개발자",
    "벡터 검색과 임베딩을 이용한 검색 서버를 운영한다.",
  ],
  ["가상서비스", "플랫폼 엔지니어", "모델 추론 서빙 플랫폼을 운영한다."],
  ["가상서비스", "피드 서버 개발자", "개인화 추천 피드 서버를 개발한다."],
]) {
  test(`${company} ${title} 공고가 공통 직무 필터를 통과한다`, () => {
    expect(
      policy.evaluate(posting({ company, title, mainTasks }), now),
    ).toEqual({
      eligible: true,
    });
  });
}

// 설계 REQ7: 개발 조직의 기술 직무는 AI 업무가 없어도, PM·PO·기획·리드·연구직이어도, 제목만으로 직무를 몰라도 후보로 남긴다.
for (const [title, mainTasks] of [
  ["SRE", "서비스 지표와 장애 대응 체계를 운영한다."],
  ["DevOps Engineer", "빌드와 릴리스 워크플로를 자동화한다."],
  ["Infra Service Engineer", "서버와 스토리지를 증설한다."],
  ["백엔드 엔지니어 (광고)", "광고 입찰 API와 메모리를 최적화한다."],
  [
    "Backend Engineer",
    "AI 코딩 도구와 GitHub Copilot을 활용해 결제 API를 개발한다.",
  ],
  ["Frontend Engineer", "웹 결제 화면을 만든다."],
  ["iOS Developer", "앱의 주문 흐름을 개발한다."],
  ["Android 개발자", "모바일 앱을 개발한다."],
  ["QA Engineer", "결제 기능의 테스트 자동화를 맡는다."],
  ["QA", ""],
  ["보안 엔지니어", "클라우드 보안 정책을 운영한다."],
  ["Data Engineer", "데이터 파이프라인을 운영한다."],
  ["Data Scientist", "LLM으로 사용자 데이터를 분석한다."],
  ["데이터 분석가", "서비스 지표를 분석한다."],
  ["AI Model Research Engineer", "LLM 모델 학습 기법을 연구한다."],
  ["Research Scientist", "추천 모델을 연구한다."],
  ["연구원", "음성 인식 모델을 연구한다."],
  ["Technical Product Manager", "결제 플랫폼의 로드맵을 정한다."],
  ["PO (커머스)", "주문 서비스의 우선순위를 정한다."],
  ["서비스 기획자", "앱 기능을 기획한다."],
  ["Engineering Manager", "백엔드 조직을 이끈다."],
  ["Tech Lead", "서버 아키텍처를 이끈다."],
  ["팀장 (플랫폼)", "플랫폼 개발 조직을 이끈다."],
  ["임베디드 SW 개발자", "차량 제어기 펌웨어를 개발한다."],
  ["게임 클라이언트 프로그래머", "Unity 로 클라이언트를 개발한다."],
  ["Builder", "결제 서버를 개발하고 운영한다."],
  ["토스페이먼츠 합류 제안", ""],
]) {
  test(`${title} 공고가 공통 직무 필터를 통과한다 (${mainTasks || "업무 칸 없음"})`, () => {
    expect(policy.evaluate(posting({ title, mainTasks }), now)).toEqual({
      eligible: true,
    });
  });
}

// 알려진 비기술 직무는 본문에 기술 낱말이 있어도 제외한다.
for (const [title, mainTasks] of [
  ["Category MD", "상품 추천 시스템 개발 조직과 협업한다."],
  ["Executive Assistant", "임원 일정과 회의를 관리한다."],
  ["Product Designer", "앱 화면을 디자인한다."],
  ["B2B 영업 매니저", "개발사 고객사를 발굴한다."],
  ["Sales Manager", "SaaS 플랫폼을 판매한다."],
  ["퍼포먼스 마케터", "데이터 기반 광고를 운영한다."],
  ["Marketing Manager", "개발자 커뮤니티 캠페인을 운영한다."],
  ["경영지원 담당자", "개발 조직의 비용을 관리한다."],
  ["Recruiter (Tech)", "개발자 채용을 맡는다."],
  ["법무 담당", "서비스 약관을 검토한다."],
  ["고객상담 매니저", "앱 문의에 답한다."],
]) {
  test(`${title} 공고를 공통 직무 필터에서 제외한다`, () => {
    expect(
      policy.evaluate(posting({ title, mainTasks }), now).rejectionCode,
    ).toBe("not_target_role");
  });
}

test("제목만으로 모르는 공고라도 업무에 기술 직무 신호가 없으면 제외한다", () => {
  const item = posting({
    title: "물류센터 매니저",
    mainTasks: "입고와 출고 일정을 관리한다.",
  });
  expect(policy.evaluate(item, now).rejectionCode).toBe("not_target_role");
});

test("업무 칸의 지원 조건에만 기술 낱말이 있으면 업무 신호로 보지 않는다", () => {
  const mainTasks = "입고와 출고 일정을 관리한다. 우대사항: 데이터 분석 경험";
  expect(
    policy.evaluate(posting({ title: "물류센터 매니저", mainTasks }), now)
      .rejectionCode,
  ).toBe("not_target_role");
});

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

test("분류 전에 마감과 비정규 고용을 확인한다", () => {
  const item = posting({ title: "LLM Platform Engineer" });
  expect(
    policy.evaluate({ ...item, postingStatus: "unknown" }, now).rejectionCode,
  ).toBe("unverified_status");
  expect(
    policy.evaluate({ ...item, closesAt: "2026-11-20" }, now).rejectionCode,
  ).toBe("expired_deadline");
  expect(
    policy.evaluate({ ...item, employmentType: "계약직" }, now).rejectionCode,
  ).toBe("ineligible_employment");
  expect(
    policy.evaluate({ ...item, title: "LLM Platform Engineer 인턴" }, now)
      .rejectionCode,
  ).toBe("ineligible_employment");
});

test("일반 서버 업무도 어댑터 수집 뒤 공통 직무 필터를 통과한다", () => {
  for (const title of ["Server(배차시스템)", "Software Engineer, Search"]) {
    const item = parseWoowahanRecruit(
      { recruitSeq: 1, recruitNumber: "synthetic-1", recruitName: title },
      "서버 API 개발 및 운영",
    );
    expect(item).not.toBeNull();
    expect(policy.evaluate(item!, now)).toEqual({ eligible: true });
  }
});

test("토스 어댑터는 리드 공고를 빼지 않고 비기술 제목은 뺀다", () => {
  const lead = postingFromTossApiJob(
    {},
    {
      id: 2,
      title: "Server Tech Lead",
      company_name: "가상서비스",
      content: "주요 업무 결제 서버 설계를 이끈다.",
    },
    true,
  );
  expect(lead.posting).toBeDefined();
  const sales = postingFromTossApiJob(
    {},
    {
      id: 3,
      title: "Sales Manager",
      company_name: "가상서비스",
      content: "주요 업무 결제 플랫폼을 판매한다.",
    },
    true,
  );
  expect(sales.reject).toBe("not_target_title");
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
    true,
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
    true,
  );
  expect(item).not.toBeNull();
  expect(policy.evaluate(item!, now)).toEqual({ eligible: true });
});

test("LINE 어댑터는 서버 분야가 아닌 기술 직무도 공통 직무 필터로 넘긴다", () => {
  const job = (title: string, field: string, unit = "Engineering") => ({
    strapiId: 1,
    title,
    publish: true,
    is_public: true,
    employment_type: [{ name: "Full-time" }],
    job_unit: [{ name: unit }],
    job_fields: [{ name: field }],
    cities: [{ name: "Bundang" }],
  });
  expect(isKoreaEngineeringJob(job("Frontend Engineer", "Client-side"))).toBe(
    true,
  );
  expect(isKoreaEngineeringJob(job("QA Engineer", "QA"))).toBe(true);
  expect(isKoreaEngineeringJob(job("Product Designer", "Design"))).toBe(false);
  expect(
    isKoreaEngineeringJob(job("Frontend Engineer", "Client-side", "Business")),
  ).toBe(false);
});

test("우아한형제들 목록은 서버 제목이 아닌 기술 공고도 상세 조회 후보로 남긴다", () => {
  const names = [
    "iOS 개발자",
    "QA 엔지니어",
    "프로덕트 오너",
    "브랜드 마케터",
    "서버 개발자",
  ];
  const kept = woowahanListCandidates(
    names.map((recruitName) => ({ recruitName })),
  );
  expect(kept.map((item) => item.recruitName)).toEqual([
    "iOS 개발자",
    "QA 엔지니어",
    "프로덕트 오너",
    "서버 개발자",
  ]);
  const item = parseWoowahanRecruit(
    {
      recruitSeq: 1,
      recruitNumber: "synthetic-ios",
      recruitName: "iOS 개발자",
    },
    "<h2>주요 업무</h2><p>배달 앱의 주문 화면을 개발합니다.</p>",
  );
  expect(item).not.toBeNull();
  expect(policy.evaluate(item!, now)).toEqual({ eligible: true });
});

// 제목과 업무 어디에도 기술 낱말이 없는 공고다. 직무 분류만 바꿔 본다.
const plain = {
  title: "주문 시스템 담당",
  mainTasks: "가상 주문 흐름을 돌본다.",
};

for (const category of [
  "백엔드개발",
  "서버 개발자",
  "Software Engineering",
  "Data/AI",
  "SRE",
  "IT개발",
  "웹 개발자",
  "SW 개발",
  "S/W 개발",
  "S/W개발",
  "응용개발",
  "솔루션 개발",
  "개발",
  "Web Development",
  "AI 연구",
]) {
  test(`직무 분류 "${category}" 만으로 공통 직무 필터를 통과한다`, () => {
    expect(policy.evaluate(posting({ ...plain, category }), now)).toEqual({
      eligible: true,
    });
  });
}

// 수집기가 모든 공고에 똑같이 넣는 값과, 기술 직무라고 볼 수 없는 분류다.
for (const category of [
  "",
  "기타",
  "기술",
  "Tech",
  "Engineering",
  "Engineering & Technology",
  "경영기획",
  "상품기획",
  "식품 품질",
  "상품개발",
  "인재개발",
  "식품연구",
  "Product Development",
  "Market Research",
  "사업개발",
  "Business Development",
  "마케팅 플랫폼",
]) {
  test(`직무 분류 "${category}" 는 제목과 업무의 판정을 바꾸지 않는다`, () => {
    expect(
      policy.evaluate(posting({ ...plain, category }), now).rejectionCode,
    ).toBe("not_target_role");
    expect(
      policy.evaluate(
        posting({ ...plain, mainTasks: "가상 서버를 돌본다.", category }),
        now,
      ),
    ).toEqual({ eligible: true });
  });
}

for (const source of [
  "toss-careers",
  "daangn-careers",
  "krafton-careers",
] as const) {
  test(`${source} 의 category 는 부서 이름이라 직무 신호로 보지 않는다`, () => {
    expect(
      policy.evaluate(
        posting({ ...plain, source, category: "AI Platform" }),
        now,
      ).rejectionCode,
    ).toBe("not_target_role");
  });
}

test("직무 분류가 기술 직무여도 비기술 제목은 제외한다", () => {
  expect(
    policy.evaluate(
      posting({ ...plain, title: "브랜드 마케터", category: "백엔드개발" }),
      now,
    ).rejectionCode,
  ).toBe("not_target_role");
});
