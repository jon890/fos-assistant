import { afterEach, expect, test } from "bun:test";
import { positionContentHash } from "../../../lib/career-store/positions/hash.ts";
import { filterEligiblePostings } from "../validator.ts";
import { parseSkPosting, skCareersAdapter } from "./sk-careers.ts";

// 회사 이름은 수집 대상 판정에 필요한 값이고 공고의 내용은 모두 지어냈다.
const job = {
  noticeID: "T1",
  title: "&lt;가온 서비스&gt; 백엔드 개발",
  jobRole: "Software Engineering",
  workingType: "Regular",
  workingArea: "가상시",
  remainDay: 5,
  corpName: "SK플래닛(시험)",
  start: "2026년 12월 1일",
  end: "2027년 1월 31일",
};

const longRequirements = Array.from(
  { length: 80 },
  (_, index) => `<li>- 가상 자격 ${index + 1}번을 갖춘 분</li>`,
).join("");

const html = `<html><head><title>가온 서비스 백엔드 개발</title><script>var a = "<담당업무>";</script></head><body>
<ul><li>직무소개</li><li>메뉴 글</li></ul>
<h2>&lt;가온 서비스&gt; 백엔드 개발</h2>
<p>접수기간</p><p>2026.12.01 ~ 2027.01.31</p>
<h3>[담당업무]</h3><p>응답 시간 &lt; 10ms 인 조회 서버를 만듭니다.</p><p>처리량 &gt; 1만 건을 지킵니다.</p>
<h3>■ 지원자격</h3><ul>${longRequirements}<li>- 고용형태: 정규직</li><li>- 마지막 자격</li></ul>
<h3>우대사항 :</h3><p>가상 도구를 써 본 분</p>
<h3>전형절차</h3><p>서류 &gt; 면접</p></body></html>`;

const originalFetch = globalThis.fetch;
afterEach(() => {
  globalThis.fetch = originalFetch;
});

function stubFetch(detail: () => Response): void {
  globalThis.fetch = (async (url: unknown) =>
    String(url).includes("GetRecruitList")
      ? Response.json({ success: true, list: [job] })
      : detail()) as unknown as typeof fetch;
}

test("SK 공고의 업무와 자격, 우대를 나눠 담고 꺾쇠가 든 글을 지우지 않는다", () => {
  const posting = parseSkPosting(job, html);
  expect(posting?.title).toBe("<가온 서비스> 백엔드 개발");
  expect(posting?.mainTasks).toBe(
    "응답 시간 < 10ms 인 조회 서버를 만듭니다. 처리량 > 1만 건을 지킵니다.",
  );
  expect(posting?.preferred).toBe("가상 도구를 써 본 분");
});

test("SK 공고의 자격이 길어도 마지막 줄까지 담고 전형 안내는 섞지 않는다", () => {
  const requirements = parseSkPosting(job, html)?.requirements ?? "";
  expect(requirements).toStartWith("- 가상 자격 1번");
  expect(requirements).toContain("가상 자격 80번");
  expect(requirements).toEndWith("- 고용형태: 정규직 - 마지막 자격");
});

test("본문 없이 모았던 SK 공고는 본문을 읽으면 내용 해시가 바뀐다", () => {
  const hash = (detail: string) =>
    positionContentHash({ ...parseSkPosting(job, detail)!, id: "T1" });
  expect(hash(html)).not.toBe(hash(""));
  expect(hash(html)).toBe(hash(html));
});

test("SK 수집은 목록과 상세를 이어 본문이 든 공고를 낸다", async () => {
  stubFetch(() => new Response(html));
  const result = await skCareersAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(result).toMatchObject({
    errors: [],
    diagnostics: { status: "ok", collectedCount: 1 },
    postings: [{ preferred: "가상 도구를 써 본 분" }],
  });
});

const refs = (text: string): string =>
  [...text].map((char) => `&#${char.codePointAt(0)};`).join("");
const section = (title: string, body: string): string =>
  `<div><h2 class="detail-content-title">${refs(title)}</h2>${body}</div>`;
const label = (text: string): string =>
  `<strong class="item-label">${refs(text)}</strong>`;
const group = (title: string, item: string): string =>
  `<strong class="asset-title">${refs(title)}</strong><ul class="asset-list"><li>${refs(item)}</li></ul>`;

// 본문이 공고 제목보다 앞에 있고 글자가 숫자 문자 참조로 적힌 실제 구조를 본떴다. 내용은 지어냈다.
const formHtml = `<body><div class="menu">직무소개</div>
<div class="detail-content-wrapper wide"><!-- 공고 소개를 폼으로 작성한 경우 <div> -->
${section("이런 일을 합니다.", label("담당업무") + group("담당 업무", "가상 서버를 만듭니다. 지연 < 10ms") + group("업무 환경 및 문화", "가상 회의가 짧습니다."))}
${section("이런 분과 함께 하고 싶습니다.", label("필수 자격요건") + group("필요 역량 및 경험", "가상 경력 3년") + label("우대사항") + group("성향 및 캐릭터", "가상으로 꼼꼼한 분"))}
${section("이런 경험이 있다면 더 환영합니다.", label("우대사항") + group("담당 업무", "가상 도구 경험"))}
${section("이러한 여정으로 진행됩니다.", label("전형절차") + "<p>가상 면접</p>")}
${section("미리 확인해 주세요.", label("지원자격") + "<p>가상 안내</p>")}
</div>
<ul><li><a>비슷한 Kubernetes 공고</a></li></ul>
<div class="floating-box"><h2 class="box-title">${refs("<가온 서비스> 백엔드 개발")}</h2><button>관심공고등록</button> <button>공유하기버튼</button> <button>닫기</button></div>
<p>Copyright © 2026 가온</p></body>`;

test("SK 본문이 공고 제목보다 앞에 있어도 큰 절로만 업무와 자격, 우대를 나눈다", () => {
  expect(parseSkPosting(job, formHtml)).toMatchObject({
    mainTasks:
      "담당업무 담당 업무 가상 서버를 만듭니다. 지연 < 10ms 업무 환경 및 문화 가상 회의가 짧습니다.",
    requirements:
      "필수 자격요건 필요 역량 및 경험 가상 경력 3년 우대사항 성향 및 캐릭터 가상으로 꼼꼼한 분",
    preferred: "우대사항 담당 업무 가상 도구 경험",
  });
});

test("SK 페이지의 비슷한 공고가 바뀌어도 이 공고의 내용은 같다", () => {
  expect(parseSkPosting(job, formHtml.replace("Kubernetes", "LLM"))).toEqual(
    parseSkPosting(job, formHtml),
  );
});

test("SK 페이지에 단추와 바닥글만 있으면 본문을 비우고 오류로 알린다", async () => {
  stubFetch(
    () =>
      new Response(formHtml.slice(formHtml.indexOf('<div class="floating'))),
  );
  const result = await skCareersAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(result).toMatchObject({
    postings: [{ mainTasks: "", requirements: "", preferred: "" }],
    errors: ["sk-careers detail T1: 업무와 자격을 찾지 못했다"],
  });
});

test("SK 상세를 읽지 못하면 본문을 비우고 실패를 알린다", async () => {
  stubFetch(() => new Response("", { status: 503 }));
  const result = await skCareersAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(result).toMatchObject({
    diagnostics: { status: "partial", failedCount: 1 },
    postings: [{ mainTasks: "", requirements: "", preferred: "" }],
    errors: ["sk-careers detail T1: Error: HTTP 503"],
  });
});

const boxHtml = (body: string): string =>
  `<body><div class="menu">직무소개 메뉴 글</div><div class="detail-content-wrapper">${body}</div>
<div class="floating-box"><h2 class="box-title">${refs("<가온 서비스> 백엔드 개발")}</h2><button>관심공고등록</button></div>
<p>Copyright © 2026 가온</p></body>`;

test("SK 본문 상자에 정해진 큰 절과 아는 업무 제목이 없어도 업무를 담는다", () => {
  const detail = boxHtml(
    "<h3>가온에서의 하루</h3><p>가상 서버를 만듭니다.</p><h3>자격요건</h3><p>가상 경력 3년</p>",
  );
  expect(parseSkPosting(job, detail)).toMatchObject({
    mainTasks: "가온에서의 하루 가상 서버를 만듭니다.",
    requirements: "가상 경력 3년",
    preferred: "",
  });
});

test("SK 본문 상자의 업무 큰 절 이름만 달라져도 자격 앞의 글을 업무로 담는다", () => {
  const detail = boxHtml(
    section("가온에서의 하루", "<p>가상 서버를 만듭니다.</p>") +
      section("이런 분과 함께 하고 싶습니다.", "<p>가상 경력 3년</p>") +
      section("미리 확인해 주세요.", "<p>가상 안내</p>"),
  );
  expect(parseSkPosting(job, detail)).toMatchObject({
    mainTasks: "가온에서의 하루 가상 서버를 만듭니다.",
    requirements: "가상 경력 3년",
    preferred: "",
  });
});

test("SK 직무 분류로만 고른 공고가 공통 필터에서도 남는다", () => {
  const posting = parseSkPosting(
    { ...job, title: "주문 시스템 담당" },
    boxHtml(
      section("이런 일을 합니다.", "<p>가상 주문 흐름을 돌봅니다.</p>") +
        section("이런 분과 함께 하고 싶습니다.", "<p>가상 경력 3년</p>"),
    ),
  );
  expect(posting?.mainTasks).toBe("가상 주문 흐름을 돌봅니다.");
  expect(
    filterEligiblePostings([posting!], new Date("2026-12-27T00:00:00Z")),
  ).toMatchObject({ eligible: [{ title: "주문 시스템 담당" }] });
});
