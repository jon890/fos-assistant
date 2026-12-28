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
  unpricedTokens: 3,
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
      grokTokens: 6,
      claudeCostUsd: 31,
      codexCostUsd: 62,
      sessions: 93,
      unpricedTokens: 6,
      agentHours: 31,
      wallHours: 15.5,
    },
  ]);
});

test("월 합계에서 Claude Code의 단가 미상 토큰만 추정하고 Grok은 관측값을 더한다", () => {
  const common = { ...first, unpricedTokens: 13 };
  const grokOnly = {
    ...second,
    claudeTokens: 0,
    codexTokens: 0,
    claudeCostUsd: 0,
    codexCostUsd: 0,
    sessions: 0,
    grokTokens: 7,
    unpricedTokens: 7,
    grokOnly: true as const,
  };
  // 공통 기록의 Claude Code 토큰 10개를 31일로 추정하고, Grok 관측값 3개와 7개를 더한다.
  expect(totalFromDays([common, grokOnly], measuredOn)[0]).toMatchObject({
    estimated: true,
    coveredDays: 1,
    grokTokens: 10,
    unpricedTokens: 320,
  });
});

test("오래된 Grok 단독 날짜를 추가해도 기존 Claude 추정치와 관측 일수는 줄지 않는다", () => {
  const oldGrok = {
    ...second,
    claudeTokens: 0,
    codexTokens: 0,
    claudeCostUsd: 0,
    codexCostUsd: 0,
    sessions: 0,
    grokTokens: 100,
    unpricedTokens: 100,
  };
  const marked = withInactiveDays(
    [oldGrok],
    [{ ...first, measuredOn }],
    new Date(2026, 11, 1),
  );
  const today = "2026-12-01";
  const [original] = totalFromDays([first], today);
  const [withGrok] = totalFromDays([first, ...marked], today);
  expect(withGrok).toMatchObject({
    claudeTokens: original!.claudeTokens,
    coveredDays: original!.coveredDays,
    grokTokens: first.grokTokens + oldGrok.grokTokens,
    agentHours: original!.agentHours,
    wallHours: original!.wallHours,
  });
});

test("오래된 Grok 단독 날짜가 월을 채워도 기존 시간 추정치를 낮추지 않는다", () => {
  const records = Array.from({ length: 30 }, (_, index) => ({
    ...first,
    date: `2026-11-${String(index + 1).padStart(2, "0")}`,
    claudeTokens: index < 10 ? first.claudeTokens : 0,
    codexTokens: index < 10 ? first.codexTokens : 0,
    grokTokens: 100,
    unpricedTokens: 100,
    agentSeconds: index < 10 ? 36_000 : 360,
    wallSeconds: index < 10 ? 18_000 : 180,
    ...(index >= 10 ? { grokOnly: true as const } : {}),
  }));
  expect(totalFromDays(records, "2026-12-01")[0]).toMatchObject({
    claudeTokens: 1200,
    grokTokens: 3000,
    unpricedTokens: 3000,
    agentHours: 300,
    wallHours: 150,
  });
});

test("Grok 기록만 남은 달에는 실제로 센 토큰과 시간만 넣는다", () => {
  expect(
    totalFromDays(
      [{ ...first, claudeTokens: 0, codexTokens: 0, grokOnly: true }],
      measuredOn,
    )[0],
  ).toMatchObject({
    grokTokens: 3,
    unpricedTokens: 3,
    agentHours: 1,
    wallHours: 0.5,
  });
});

test("관측한 전체 시간이 공통 기록의 추정치보다 길면 관측 시간을 쓴다", () => {
  const grokOnly = {
    ...second,
    claudeTokens: 0,
    codexTokens: 0,
    grokOnly: true as const,
    agentSeconds: 432_000,
    wallSeconds: 216_000,
  };
  expect(totalFromDays([first, grokOnly], measuredOn)[0]).toMatchObject({
    agentHours: 121,
    wallHours: 60.5,
  });
});

test("Claude 기록이 지워진 날은 새 Grok 토큰과 단가 미상 토큰만 보탠다", () => {
  const before = { ...first, measuredOn };
  const { days, updated } = mergeDailyRecords(
    [before],
    [{ ...first, claudeTokens: 0, grokTokens: 20, agentSeconds: 1 }],
    "2026-12-01",
  );
  expect(updated).toBe(1);
  expect(days).toEqual([{ ...before, grokTokens: 20, unpricedTokens: 20 }]);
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
