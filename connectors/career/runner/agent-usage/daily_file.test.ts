import { expect, test } from "bun:test";
import {
  mergeDailyRecords,
  totalFromDays,
  withInactiveDays,
} from "./daily_file.ts";

const first = {
  date: "2026-10-01",
  claudeTokens: 40,
  codexTokens: 20,
  grokTokens: 3,
  claudeCostUsd: 1,
  codexCostUsd: 2,
  sessions: 3,
  unpricedTokens: 0,
  agentSeconds: 3600,
  wallSeconds: 1800,
};
const second = { ...first, date: "2026-10-02" };
const measuredOn = "2026-11-01";

test("날짜가 없거나 한 도구의 토큰이 줄면 기존 기록을 보존한다", () => {
  const stored = [
    { ...first, measuredOn },
    { ...second, measuredOn },
  ];
  const result = mergeDailyRecords(
    stored,
    [
      { ...first, claudeTokens: 39, codexTokens: 50 },
      { ...first, date: "2026-10-03" },
    ],
    "2026-11-02",
  );
  expect(result).toEqual({
    days: [
      ...stored,
      { ...first, date: "2026-10-03", measuredOn: "2026-11-02" },
    ],
    added: 1,
    updated: 0,
    kept: 1,
  });
  expect(
    mergeDailyRecords(stored, [{ ...first, claudeTokens: 41 }], measuredOn)
      .updated,
  ).toBe(1);
});

test("끝난 달의 빠진 날은 관측한 날의 평균으로 채운다", () => {
  const current = { ...first, date: "2026-11-01" };
  expect(
    totalFromDays(
      [first, { ...second, claudeTokens: 60 }, current],
      measuredOn,
    ),
  ).toEqual([
    {
      month: "2026-10",
      estimated: true,
      coveredDays: 2,
      claudeTokens: 1550,
      codexTokens: 620,
      grokTokens: 93,
      claudeCostUsd: 31,
      codexCostUsd: 62,
      sessions: 93,
      unpricedTokens: 0,
      agentHours: 31,
      wallHours: 15.5,
    },
  ]);
});

test("금요일 이후 월요일에 다시 수집하면 사용하지 않은 주말을 0으로 남긴다", () => {
  const stored = [{ ...first, date: "2026-10-02", measuredOn: "2026-10-02" }];
  const monday = { ...first, date: "2026-10-05" };
  const measured = withInactiveDays([monday], stored, new Date(2026, 9, 5, 10));
  expect(measured.slice(1)).toEqual([
    expect.objectContaining({
      date: "2026-10-04",
      claudeTokens: 0,
      sessions: 0,
    }),
    expect.objectContaining({
      date: "2026-10-03",
      claudeTokens: 0,
      sessions: 0,
    }),
  ]);
});

test("오래 쉬면 보존 기간의 경계와 지난 날을 0으로 채우지 않는다", () => {
  const stored = [{ ...first, measuredOn: "2026-10-01" }];
  const recovered = withInactiveDays([], stored, new Date(2026, 11, 3, 10));
  expect(recovered.at(-1)?.date).toBe("2026-11-04");
  expect(recovered.every((day) => day.claudeTokens === 0)).toBe(true);
});
