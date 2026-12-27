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
