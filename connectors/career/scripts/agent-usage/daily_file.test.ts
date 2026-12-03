import { expect, test } from "bun:test";
import { mergeDailyRecords, totalFromDays } from "./daily_file.ts";

const first = {
  date: "2026-10-01",
  claudeTokens: 40,
  codexTokens: 20,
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
  const stored = [{ ...first, measuredOn }, { ...second, measuredOn }];
  const result = mergeDailyRecords(stored, [
    { ...first, claudeTokens: 39, codexTokens: 50 },
    { ...first, date: "2026-10-03" },
  ], "2026-11-02");
  expect(result).toEqual({
    days: [...stored, { ...first, date: "2026-10-03", measuredOn: "2026-11-02" }],
    added: 1, updated: 0, kept: 1,
  });
  expect(mergeDailyRecords(stored, [{ ...first, claudeTokens: 41 }], measuredOn).updated).toBe(1);
});

test("끝난 달의 빠진 날은 관측한 날의 평균으로 채운다", () => {
  const current = { ...first, date: "2026-11-01" };
  expect(totalFromDays([first, { ...second, claudeTokens: 60 }, current], measuredOn)).toEqual([{
    month: "2026-10", estimated: true, coveredDays: 2,
    claudeTokens: 1550, codexTokens: 620, claudeCostUsd: 31, codexCostUsd: 62,
    sessions: 93, unpricedTokens: 0, agentHours: 31, wallHours: 15.5,
  }]);
});
