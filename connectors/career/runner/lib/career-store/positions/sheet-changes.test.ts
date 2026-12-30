import { expect, test } from "bun:test";
import { positionIdentity } from "./hash.ts";
import { planSheetChanges } from "./sheet-changes.ts";

const a = {
  source: "wanted",
  url: "https://example.test/100",
  identityHash: "a",
} as const;
const b = { source: "wanted", url: "https://example.test/200" } as const;
const c = { source: "wanted", url: "https://example.test/300" } as const;
const labels = {
  identity: "번호",
  url: "주소",
  info: "공고",
  fitScore: "점수",
  reason: "이유",
  preparation: "준비",
  status: "공고 상태",
};
const headers = [
  "내 태그",
  "점수",
  "메모",
  "주소",
  "지원 상태",
  "번호",
  "준비",
  "공고 상태",
  "이유",
  "공고",
];
const first = [
  "관심",
  70,
  "내일 확인",
  a.url,
  "서류",
  positionIdentity(a),
  "준비",
  "",
  "이유",
  "내용",
];
const second = ["", 60, "면접 질문", b.url, "면접", positionIdentity(b)];
const user = ["직접 추가", null, "따로 쓴 메모"];
const sheet = {
  labels,
  headers,
  rows: [second, user, first],
  previous: [a, b],
};
const current = {
  posting: a,
  outcome: "current",
  fitScore: 88,
  reason: "이유",
  preparation: "준비",
  info: "내용",
  status: "",
} as const;

test("줄을 정렬하고 사용자 열을 옮겨도 해당 공고의 바뀐 점수만 고친다", () => {
  const before = structuredClone(sheet);
  expect(planSheetChanges(sheet, [current])).toEqual([
    { row: 2, column: 1, value: 88 },
  ]);
  expect(sheet).toEqual(before);
  expect(planSheetChanges(sheet, [{ ...current, fitScore: 70 }])).toEqual([]);
});

test("새 공고는 사용자가 넣은 마지막 줄 뒤에 비서 열만 한 번 채운다", () => {
  expect(
    planSheetChanges({ ...sheet, rows: [first, user] }, [
      { ...current, posting: c },
    ]),
  ).toEqual([
    { row: 2, column: 5, value: positionIdentity(c) },
    { row: 2, column: 3, value: c.url },
    { row: 2, column: 9, value: "내용" },
    { row: 2, column: 1, value: 88 },
    { row: 2, column: 8, value: "이유" },
    { row: 2, column: 6, value: "준비" },
  ]);
});

test("지운 줄은 복구하지 않고 조회 실패와 확인한 마감은 상태만 따로 바꾼다", () => {
  expect(
    planSheetChanges({ ...sheet, previous: [a, b, c] }, [
      { ...current, posting: c },
      { posting: b, outcome: "closed" },
      { posting: a, outcome: "unreadable" },
    ]),
  ).toEqual([
    { row: 0, column: 7, value: "마감됨" },
    { row: 2, column: 7, value: "확인 못 함" },
  ]);
  expect(planSheetChanges(sheet, [{ posting: c, outcome: "closed" }])).toEqual(
    [],
  );
});

test("이력이 없거나 공고 줄이 전부 사라지면 첫 갱신으로 추정하지 않는다", () => {
  expect(planSheetChanges({ ...sheet, previous: null }, [current])).toBeNull();
  expect(planSheetChanges({ ...sheet, rows: [user] }, [current])).toBeNull();
  expect(
    planSheetChanges({ ...sheet, rows: [], previous: [] }, [current])?.[0],
  ).toEqual({ row: 0, column: 5, value: positionIdentity(a) });
});

test("사용자 열을 포함해 머리글이 중복되거나 필요한 열이 빠지면 중단한다", () => {
  for (const names of [
    [...headers, "점수"],
    [...headers, "메모"],
    [...headers, "  "],
    [...headers, " 점수 "],
    headers.slice(0, -1),
    headers.with(1, "평점"),
  ]) {
    expect(
      planSheetChanges({ ...sheet, headers: names }, [current]),
    ).toBeNull();
  }
});

test("표나 이력에 번호가 중복되거나 번호와 주소가 어긋나면 변경 목록을 만들지 않는다", () => {
  for (const row of [
    second,
    first.with(3, c.url),
    first.with(5, ""),
    first.with(3, ""),
    first.with(5, "다른 번호"),
  ]) {
    expect(
      planSheetChanges({ ...sheet, rows: [second, row] }, [current]),
    ).toBeNull();
  }
  expect(
    planSheetChanges({ ...sheet, previous: [a, a, b] }, [current]),
  ).toBeNull();
  expect(
    planSheetChanges({ ...sheet, rows: [first.with(3, b.url), second] }, [
      current,
    ]),
  ).toBeNull();
});

test("뒤의 분석이 앞과 중복되거나 이전 주소 또는 번호와 충돌하면 앞의 변경도 버린다", () => {
  for (const posting of [
    a,
    { ...a, url: c.url },
    { ...c, url: a.url },
    { ...b, identityHash: "다른 번호" },
    { ...a, identityHash: "b", url: b.url },
  ]) {
    expect(
      planSheetChanges(sheet, [current, { ...current, posting }]),
    ).toBeNull();
  }
  expect(
    planSheetChanges(sheet, [{ ...current, posting: { ...a, url: c.url } }]),
  ).toBeNull();
});
