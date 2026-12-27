import { expect, test } from "bun:test";
import {
  parseKakaoBankPosting,
  readKakaoBankNotices,
} from "./kakaobank-careers.ts";

const notice = {
  recruitNoticeSn: 257562,
  recruitNoticeName: "신용리스크 시스템 개발자",
  recruitClassName: "Core Banking",
  receiveStartDatetime: "2026-06-19 00:00:00",
  receiveEndDatetime: "2026-07-10 23:59:59",
};
const detailHtml = `<h1>신용리스크 시스템 개발자</h1><p>지원하기</p><h2>담당할 업무</h2><p>Java와 Spring Boot 기반 신용리스크 시스템을 개발하고 운영합니다.</p><h2>필수 경험과 역량</h2><p>Java, Spring Boot 기반 백엔드 개발 경험과 RDBMS 설계 역량이 필요합니다.</p><h2>우대사항</h2><p>금융 리스크 시스템 경험이 있으면 좋습니다.</p><h2>근무 관련 정보</h2><p>정규직</p>`;

test("카카오뱅크 공식 공고를 서버 역할 Posting으로 정규화한다", () => {
  const posting = parseKakaoBankPosting(notice, detailHtml);
  expect(posting).toMatchObject({
    source: "kakaobank-careers",
    company: "카카오뱅크",
    title: "신용리스크 시스템 개발자",
    postingStatus: "open",
  });
  expect(posting?.url).toBe("https://recruit.kakaobank.com/jobs/257562");
  expect(posting?.skills).toEqual(
    expect.arrayContaining(["Java", "Spring", "Spring Boot"]),
  );
});

test("계약직 공고는 수집하지 않는다", () => {
  expect(
    parseKakaoBankPosting(
      { ...notice, recruitNoticeName: "시스템 개발자 (계약직)" },
      detailHtml,
    ),
  ).toBeNull();
});

test("공고 목록을 마지막 쪽까지 읽고 겹친 공고는 한 번만 담는다", async () => {
  const pages = [
    [1, 2],
    [2, 3],
  ];
  const read = await readKakaoBankNotices(async (pageNumber) => ({
    ok: true,
    status: 200,
    data: {
      paging: { pageNumber, totalPages: 2, totalElements: 3 },
      list: pages[pageNumber - 1].map((sn) => ({
        ...notice,
        recruitNoticeSn: sn,
      })),
    },
  }));
  expect(read.rows.map((row) => row.recruitNoticeSn)).toEqual([1, 2, 3]);
  expect(read.listComplete).toBe(false);
  expect(read.failedCount).toBe(0);
});

test("목록이 404 이거나 꼴이 다르면 공고 0건으로 보지 않고 실패로 알린다", async () => {
  const missing = await readKakaoBankNotices(async () => ({
    ok: false,
    status: 404,
    data: {},
  }));
  expect(missing).toMatchObject({ listingFailed: true, listComplete: false });
  expect(missing.errors[0]).toContain("HTTP 404");
  const malformed = await readKakaoBankNotices(async () => ({
    ok: true,
    status: 200,
    data: {},
  }));
  expect(malformed).toMatchObject({ listingFailed: true, listComplete: false });
  expect(malformed.errors[0]).toContain("꼴이 다르다");
});

test("진행 중인 공고가 정말 없으면 실패 없이 0건이다", async () => {
  expect(
    await readKakaoBankNotices(async () => ({
      ok: true,
      status: 200,
      data: {
        paging: { pageNumber: 1, totalPages: 0, totalElements: 0 },
        list: [],
      },
    })),
  ).toMatchObject({ rows: [], listComplete: true });
});
