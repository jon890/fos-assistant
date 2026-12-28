import { basename, dirname, join } from "node:path";
import { z } from "zod";
import type { DailyMonthTotal } from "./usage_file.ts";
import { readJsonFile, writeJsonFileAtomically } from "./json_file.ts";

/**
 * 이 기기의 날짜별 사용량을 노트북의 JSON 파일 하나에 쌓는다.
 * Claude Code 는 기본값으로 30일이 지난 세션 기록을 지운다. 달이 끝난 뒤에 그 달을 재면 앞부분이 이미 지워져 있으므로,
 * 수집기가 날마다 날짜별 값을 받아 여기에 쌓고 달 합계는 이 파일에서 낸다.
 * 이미 쌓은 날짜를 다시 잰 값이 작으면 그 사이 세션 기록이 지워진 것이라 바꾸지 않는다.
 */

const count = z.number().int().nonnegative();
const cost = z.number().nonnegative();

const DATE = /^\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$/;

const dayValuesShape = {
  claudeTokens: count,
  codexTokens: count,
  grokTokens: count.default(0),
  claudeCostUsd: cost,
  codexCostUsd: cost,
  /** Claude Code 와 Codex 세션 수. 여러 날에 걸친 세션은 날마다 센다. */
  sessions: count,
  unpricedTokens: count,
  agentSeconds: count,
  wallSeconds: count,
  /** Claude 기록 보존 기간 밖의 Grok 단독 기록은 월의 관측 일수에서 뺀다. */
  grokOnly: z.literal(true).optional(),
};

const dailyRecordSchema = z.object({
  /** 이 기기의 현지 날짜. */
  date: z.string().regex(DATE),
  ...dayValuesShape,
  measuredOn: z.string().regex(/^\d{4}-\d{2}-\d{2}$/),
});

const dailyFileSchema = z.object({
  schemaVersion: z.literal(1),
  days: z.array(dailyRecordSchema),
});

export type DailyRecord = z.infer<typeof dailyRecordSchema>;
/** 측정 스크립트가 낸 날짜 하나. 쌓을 때 `measuredOn` 을 붙인다. */
export type DailyMeasurement = Omit<DailyRecord, "measuredOn">;

/** 날짜별 파일은 월별 기록 파일과 같은 디렉터리에 둔다. */
export function dailyFilePathFor(usageFilePath: string): string {
  return join(
    dirname(usageFilePath),
    basename(usageFilePath) === "snapshots.json"
      ? "daily.json"
      : `${basename(usageFilePath)}.daily.json`,
  );
}

/** 파일이 없으면 빈 목록이다. 꼴이 다르거나 같은 날짜가 두 번 있으면 던지고 파일을 건드리지 않는다. */
export function readDailyFile(filePath: string): DailyRecord[] {
  const json = readJsonFile(filePath);
  if (json === undefined) return [];
  const parsed = dailyFileSchema.safeParse(json);
  if (!parsed.success)
    throw new Error(`날짜별 사용량 파일이 계약과 다르다: ${filePath}`);
  if (
    new Set(parsed.data.days.map((day) => day.date)).size !==
    parsed.data.days.length
  ) {
    throw new Error(`날짜별 사용량 파일에 같은 날짜가 두 번 있다: ${filePath}`);
  }
  return parsed.data.days;
}

export type DailyMergeResult = {
  days: DailyRecord[];
  /** 새로 쌓은 날짜 수. */
  added: number;
  /** 다시 잰 값이 기록 이상이고 달라져 바꾼 날짜 수. 오늘처럼 아직 기록이 늘어나는 날이 여기에 든다. */
  updated: number;
  /** 다시 잰 토큰이 기록보다 작아 바꾸지 않은 날짜 수. */
  kept: number;
};

function sameValues(left: DailyMeasurement, right: DailyMeasurement): boolean {
  return (
    Object.keys(dayValuesShape) as Array<keyof typeof dayValuesShape>
  ).every((key) => left[key] === right[key]);
}

/**
 * 다시 잰 날짜별 값을 쌓은 기록에 합친다. 날짜 단위로 보며 측정에 없는 날짜는 그대로 둔다.
 * 다시 잰 제공자별 토큰이 줄면 저장한 값을 보존한다. 새로 찾은 Grok 토큰과 그 단가 미상분은 보탠다.
 */
export function mergeDailyRecords(
  stored: readonly DailyRecord[],
  measured: readonly DailyMeasurement[],
  measuredOn: string,
): DailyMergeResult {
  const byDate = new Map(stored.map((record) => [record.date, record]));
  let added = 0;
  let updated = 0;
  let kept = 0;
  for (const measurement of measured) {
    const before = byDate.get(measurement.date);
    if (!before) {
      byDate.set(
        measurement.date,
        dailyRecordSchema.parse({ ...measurement, measuredOn }),
      );
      added += 1;
      continue;
    }
    if (
      measurement.claudeTokens < before.claudeTokens ||
      measurement.codexTokens < before.codexTokens ||
      measurement.grokTokens < before.grokTokens
    ) {
      if (measurement.grokTokens > before.grokTokens) {
        byDate.set(measurement.date, {
          ...before,
          grokTokens: measurement.grokTokens,
          unpricedTokens:
            before.unpricedTokens + measurement.grokTokens - before.grokTokens,
        });
        updated += 1;
        continue;
      }
      kept += 1;
      continue;
    }
    if (sameValues(before, measurement)) continue;
    byDate.set(
      measurement.date,
      dailyRecordSchema.parse({ ...measurement, measuredOn }),
    );
    updated += 1;
  }
  const days = [...byDate.values()].sort((left, right) =>
    left.date.localeCompare(right.date),
  );
  return { days, added, updated, kept };
}

/** 수집기가 쓰는 만큼의 날짜별 저장소. 테스트는 대역을 넣는다. */
export type DailyUsageStore = {
  list(): Promise<DailyRecord[]>;
  merge(
    measured: readonly DailyMeasurement[],
    measuredOn: string,
  ): Promise<Omit<DailyMergeResult, "days">>;
};

export function createDailyFileStore(filePath: string): DailyUsageStore {
  return {
    async list() {
      return readDailyFile(filePath);
    },
    async merge(measured, measuredOn) {
      const { days, ...counts } = mergeDailyRecords(
        readDailyFile(filePath),
        measured,
        measuredOn,
      );
      if (counts.added + counts.updated > 0)
        writeJsonFileAtomically(filePath, { schemaVersion: 1, days }, ".daily");
      return counts;
    },
  };
}

/** 측정 출력의 이름을 파일에 쓰는 이름으로 바꾸고, 모든 줄을 쓰기 전에 검증한다. */
export function parseDailyMeasurement(stdout: string): DailyMeasurement[] {
  const keys = {
    date: "date",
    claude_tokens: "claudeTokens",
    codex_tokens: "codexTokens",
    grokTokens: "grokTokens",
    claude_cost: "claudeCostUsd",
    codex_cost: "codexCostUsd",
    sessions: "sessions",
    unpriced_tokens: "unpricedTokens",
    agent_seconds: "agentSeconds",
    wall_seconds: "wallSeconds",
  } as const;
  const { days } = z
    .object({ days: z.array(z.record(z.string(), z.unknown())) })
    .parse(JSON.parse(stdout));
  return days.map((day) =>
    dailyRecordSchema
      .omit({ measuredOn: true })
      .parse(
        Object.fromEntries(
          Object.entries(keys).map(([input, output]) => [output, day[input]]),
        ),
      ),
  );
}

export function localDate(date: Date): string {
  return new Intl.DateTimeFormat("en-CA").format(date);
}

/** 끝난 달만 계산한다. 기록이 하나도 없는 달은 기존처럼 기록 없음으로 둔다. */
export function totalFromDays(
  days: readonly DailyMeasurement[],
  today: string,
): DailyMonthTotal[] {
  const byMonth = new Map<string, DailyMeasurement[]>();
  for (const day of days) {
    const month = day.date.slice(0, 7);
    if (month >= today.slice(0, 7)) continue;
    const monthDays = byMonth.get(month) ?? [];
    monthDays.push(day);
    byMonth.set(month, monthDays);
  }
  const observedMonths = [...byMonth.entries()].filter(([, monthDays]) =>
    monthDays.some(
      ({ sessions, claudeTokens, codexTokens, grokTokens, agentSeconds }) =>
        sessions + claudeTokens + codexTokens + grokTokens + agentSeconds > 0,
    ),
  );
  return observedMonths.map(([month, monthDays]) => {
    const [year, number] = month.split("-").map(Number);
    const calendarDays = new Date(Date.UTC(year!, number!, 0)).getUTCDate();
    const commonDays = monthDays.filter((day) => !day.grokOnly);
    const factor = commonDays.length > 0 ? calendarDays / commonDays.length : 1;
    const sum = (
      records: readonly DailyMeasurement[],
      key: Exclude<keyof typeof dayValuesShape, "grokOnly">,
    ) => records.reduce((total, day) => total + day[key], 0);
    const commonTotal = (key: Parameters<typeof sum>[1]) =>
      sum(commonDays, key) * factor;
    // Grok 은 남아 있는 기록을 전부 읽으므로 사용하지 않은 날까지 평균으로 채우지 않는다.
    const grokTokens = sum(monthDays, "grokTokens");
    // 공통 기록의 시간 추정치가 이미 관측한 전체 시간보다 작으면 관측값을 쓴다.
    const timeTotal = (key: "agentSeconds" | "wallSeconds") =>
      Math.max(commonTotal(key), sum(monthDays, key));
    return {
      month,
      estimated: commonDays.length < calendarDays,
      coveredDays: commonDays.length,
      claudeTokens: Math.round(commonTotal("claudeTokens")),
      codexTokens: Math.round(commonTotal("codexTokens")),
      grokTokens,
      claudeCostUsd: Math.round(commonTotal("claudeCostUsd") * 100) / 100,
      codexCostUsd: Math.round(commonTotal("codexCostUsd") * 100) / 100,
      sessions: Math.round(commonTotal("sessions")),
      unpricedTokens:
        Math.round(commonTotal("unpricedTokens") - commonTotal("grokTokens")) +
        grokTokens,
      agentHours: Math.round(timeTotal("agentSeconds") / 360) / 10,
      wallHours: Math.round(timeTotal("wallSeconds") / 360) / 10,
    };
  });
}

/** 마지막 정상 수집 이후 보존 기간 안에서 사용하지 않은 날을 0으로 남긴다. */
export function withInactiveDays(
  measured: readonly DailyMeasurement[],
  stored: readonly DailyRecord[],
  now: Date,
): DailyMeasurement[] {
  if (measured.length === 0 && stored.length === 0) return [];
  const known = new Set([...measured, ...stored].map((day) => day.date));
  const lastCollection = stored.reduce(
    (latest, day) => (day.measuredOn > latest ? day.measuredOn : latest),
    "",
  );
  const retentionBoundary = new Date(now);
  retentionBoundary.setDate(retentionBoundary.getDate() - 30);
  const oldestDay = localDate(retentionBoundary);
  const storedByDate = new Map(stored.map((day) => [day.date, day]));
  const days = measured.map((day): DailyMeasurement => {
    const before = storedByDate.get(day.date);
    if (
      day.date <= oldestDay &&
      (!before || before.grokOnly) &&
      day.grokTokens + day.agentSeconds > 0 &&
      day.claudeTokens + day.codexTokens + day.sessions === 0
    ) {
      return { ...day, grokOnly: true };
    }
    return day;
  });
  // Claude Code 기본 보존 기간인 30일의 경계 당일은 일부 기록부터 지워질 수 있다.
  const cursor = new Date(now);
  for (let age = 1; age < 30; age += 1) {
    cursor.setDate(cursor.getDate() - 1);
    const date = localDate(cursor);
    if (age > 1 && date < lastCollection) break;
    if (age > 1 && !lastCollection) break;
    if (known.has(date)) continue;
    days.push({
      date,
      claudeTokens: 0,
      codexTokens: 0,
      grokTokens: 0,
      claudeCostUsd: 0,
      codexCostUsd: 0,
      sessions: 0,
      unpricedTokens: 0,
      agentSeconds: 0,
      wallSeconds: 0,
    });
  }
  return days;
}
