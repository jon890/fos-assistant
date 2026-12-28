import { afterEach, expect, test } from "bun:test";
import { filterEligiblePostings } from "../validator.ts";
import { cjCareersAdapter, parseCjPosting } from "./cj-careers.ts";

// 회사와 공고의 내용은 모두 지어냈다.
const job = {
  zz_jo_num: "T2",
  compnm: "가온상점",
  company: "F97",
  zz_title: "가온상점 백엔드 개발자",
  job_cd_nm: "백엔드개발",
  location_cd_nm: "가상시",
  zz_open_yn: "Y",
  zz_close_yn: "N",
  zz_till_hire: "Y",
};

const html = `<body><h2>가온상점 백엔드 개발자</h2>
<table><tr><th>담당업무</th><td>가상 상점의 주문 서버를 만듭니다.<br>혜택(쿠폰) 서비스를 운영합니다.</td></tr>
<tr><th>지원자격</th><td>- 주요 업무와 비슷한 일을 해 본 분<br>- 응답 &lt; 1초를 지켜 본 분<br>- 우대사항에 없는 일도 배우는 분</td></tr>
<tr><th>우대사항</th><td>- 가상 언어 경험</td></tr>
<tr><td>기타 안내사항</td></tr><tr><td>- 가상 접수 기한과 첨부 안내</td></tr>
<tr><th>근무지</th><td>가상시</td></tr></table></body>`;

const originalFetch = globalThis.fetch;
afterEach(() => {
  globalThis.fetch = originalFetch;
});

test("CJ 공고는 페이지에 적힌 업무와 지원자격, 우대사항을 담고 기타 안내에서 끝낸다", () => {
  expect(parseCjPosting(job, html)).toMatchObject({
    mainTasks:
      "가상 상점의 주문 서버를 만듭니다. 혜택(쿠폰) 서비스를 운영합니다.",
    requirements:
      "- 주요 업무와 비슷한 일을 해 본 분 - 응답 < 1초를 지켜 본 분 - 우대사항에 없는 일도 배우는 분",
    preferred: "- 가상 언어 경험",
  });
});

test("CJ 상세에 공고 본문이 없으면 문장을 지어내지 않고 비워 알린다", async () => {
  globalThis.fetch = (async (url: unknown) =>
    String(url).includes("searchNewGonggoList")
      ? Response.json({
          ErrorCode: 0,
          ds_newRecruitList: [{ ...job, tot_cnt: 1 }],
        })
      : new Response(
          "<body><p>잠시 뒤 다시 이용해 주세요</p></body>",
        )) as unknown as typeof fetch;
  const result = await cjCareersAdapter.collect({
    targetRoleOnly: true,
    wantedLimit: 0,
  });
  expect(result).toMatchObject({
    postings: [{ mainTasks: "", requirements: "", preferred: "" }],
    diagnostics: { status: "ok", listComplete: true, failedCount: 0 },
    errors: ["cj-careers detail T2: 업무와 자격을 찾지 못했다"],
  });
});

test("CJ 직무 분류로만 고른 공고가 공통 필터에서도 남는다", () => {
  const posting = parseCjPosting(
    { ...job, zz_title: "주문 시스템 담당" },
    "<h2>주문 시스템 담당</h2><p>담당업무</p><p>가상 주문 흐름을 돌봅니다.</p><p>지원자격</p><p>가상 경력</p>",
  );
  expect(posting?.mainTasks).toBe("가상 주문 흐름을 돌봅니다.");
  expect(filterEligiblePostings([posting!]).eligible).toHaveLength(1);
});
