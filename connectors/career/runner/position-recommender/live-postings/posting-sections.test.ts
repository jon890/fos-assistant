import { expect, test } from "bun:test";
import { readPostingSections } from "./posting-sections.ts";

test("업무 제목을 모르는 공고는 공고 제목부터 자격 앞까지를 업무로 남긴다", () => {
  expect(
    readPostingSections(
      "<nav>직무소개</nav><h1>가온 서버 개발</h1><p>접수기간</p><p>상시</p><h3>가온에서의 하루</h3><p>서버를 만듭니다.</p><p><b>자격</b><b>요건</b> 가상 경력 3년</p>",
      "가온 서버 개발",
    ),
  ).toEqual({
    mainTasks: "가온에서의 하루 서버를 만듭니다.",
    requirements: "가상 경력 3년",
    preferred: "",
  });
});

test("본문 전체가 문자 참조로 적힌 공고도 절을 나눈다", () => {
  expect(
    readPostingSections(
      "<div>&lt;p&gt;1. 주요 업무&lt;/p&gt;&lt;p&gt;서버 개발&lt;/p&gt;&lt;p&gt;2. 자격요건 및 우대사항&lt;/p&gt;&lt;p&gt;가상 경력&lt;/p&gt;</div>",
      "가온",
    ),
  ).toEqual({
    mainTasks: "서버 개발",
    requirements: "및 우대사항 가상 경력",
    preferred: "",
  });
});

test("영어 제목으로 나뉜 공고에서 우대 자격을 필수 자격과 섞지 않는다", () => {
  expect(
    readPostingSections(
      "<p>What you'll do</p><p>Build servers</p><p>Minimum Qualifications</p><p>3 years</p><p>Preferred Qualifications</p><p>Kotlin</p><p>Hiring process</p><p>Interview</p>",
      "Gaon Engineer",
    ),
  ).toEqual({
    mainTasks: "Build servers",
    requirements: "3 years",
    preferred: "Kotlin",
  });
});

test("자격 제목만 있는 공고의 업무에 단추와 바닥글을 담지 않는다", () => {
  expect(
    readPostingSections(
      "<h1>가온 서버 개발</h1><p>관심공고등록 공유하기버튼 닫기</p><p>서버를 만듭니다.</p><p>자격요건</p><p>가상 경력</p><p>Copyright © 2026 가온</p><p>가온 주소</p>",
      "가온 서버 개발",
    ),
  ).toEqual({
    mainTasks: "서버를 만듭니다.",
    requirements: "가상 경력",
    preferred: "",
  });
});

test("(c) 로 시작하는 자격 항목부터 뒤를 자르지 않는다", () => {
  expect(
    readPostingSections(
      "<p>담당업무</p><p>가상 서버 개발</p><p>지원자격</p><p>(a) 가상 경력</p><p>(b) 가상 언어</p><p>(c) Kotlin 경험</p><p>(d) 2020년 이후 가상 실무</p><p>우대사항</p><p>(C) 2020년 이후 가상 도구 경험</p><p>(c) 2000명 이상 가상 운영</p><p>(c)2000만 건 가상 처리</p><p>(d) 가상 문서 경험</p>",
      "가온",
    ),
  ).toEqual({
    mainTasks: "가상 서버 개발",
    requirements:
      "(a) 가상 경력 (b) 가상 언어 (c) Kotlin 경험 (d) 2020년 이후 가상 실무",
    preferred:
      "(C) 2020년 이후 가상 도구 경험 (c) 2000명 이상 가상 운영 (c)2000만 건 가상 처리 (d) 가상 문서 경험",
  });
});

for (const footer of [
  "(c) 2026 가온",
  "(C)2026. 가온",
  "(c) 2020-2026 가온",
  "(c) Copyright 가온",
  "(c) 가온 All rights reserved.",
]) {
  test(`저작권 표시 "${footer}" 부터는 자격에 담지 않는다`, () => {
    expect(
      readPostingSections(
        `<p>담당업무</p><p>가상 서버 개발</p><p>자격요건</p><p>가상 경력</p><p>${footer}</p><p>가온 주소</p>`,
        "가상 서버 담당",
      ).requirements,
    ).toBe("가상 경력");
  });
}

test("본문만 넘기면 공고 제목이 없어도 첫 절 앞까지를 업무로 둔다", () => {
  const html =
    "<h3>가온에서의 하루</h3><p>가상 서버를 만듭니다.</p><p>자격요건</p><p>가상 경력</p>";
  expect(readPostingSections(html, "가온 백엔드", { bodyOnly: true })).toEqual({
    mainTasks: "가온에서의 하루 가상 서버를 만듭니다.",
    requirements: "가상 경력",
    preferred: "",
  });
  // 페이지 전체라면 메뉴와 가릴 수 없어 업무를 비운다.
  expect(readPostingSections(html, "가온 백엔드").mainTasks).toBe("");
});

test("본문만 넘기면 자격에 공고 제목과 겹치는 말이 있어도 앞의 글을 버리지 않는다", () => {
  expect(
    readPostingSections(
      "<p>가상 서버를 만듭니다.</p><p>자격요건</p><p>백엔드 개발 가상 경력</p><p>가상 언어</p>",
      "백엔드 개발",
      { bodyOnly: true },
    ),
  ).toEqual({
    mainTasks: "가상 서버를 만듭니다.",
    requirements: "백엔드 개발 가상 경력 가상 언어",
    preferred: "",
  });
});
