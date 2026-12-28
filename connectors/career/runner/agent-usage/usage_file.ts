import { isAbsolute, join } from "node:path";
import { z } from "zod";
import { readJsonFile, writeJsonFileAtomically } from "./json_file.ts";
import type { MonthlyMeasurement } from "./measure.ts";

/**
 * 월별 사용량 기록을 노트북의 JSON 파일 하나에 둔다(ADR-148).
 * 세션 기록이 기기에서 지워진 뒤에는 그 달을 다시 셀 수 없으므로, 이미 기록한 달은 사유 없이 덮어쓰지 않는다.
 */
export const USAGE_FILE_ENV = "CAREER_AGENT_USAGE_FILE";

const count = z.number().int().nonnegative();
const cost = z.number().nonnegative();

/** 한 달 기록에서 달 이름과 바꾸기 전 값을 뺀 칸. 바꾸기 전 값(`previous`)도 같은 꼴로 남긴다. */
const recordedValuesShape = {
  claudeTokens: count,
  codexTokens: count,
  grokTokens: count.default(0),
  claudeCostUsd: cost,
  codexCostUsd: cost,
  sessions: count,
  unpricedTokens: count,
  /** 에이전트 시간을 재기 전에 기록한 달에는 없다. 없으면 그 달의 시간은 기록 없음이다. */
  agentHours: cost.optional(),
  wallHours: cost.optional(),
  measuredOn: z.string().regex(/^\d{4}-\d{2}-\d{2}$/),
  /** MEASURED 는 달 전체를 한 번에 잰 값, DAILY 는 날짜별 기록(`daily.json`)을 더한 값이다. */
  source: z.enum(["MEASURED", "DAILY"]),
  /** 기록을 바꿨을 때의 사유다. */
  note: z.string().min(1).optional(),
  /** 세션 기록이 지워진 날을 남은 날의 하루 평균으로 채운 달이다. 차트와 묶음이 「추정」 으로 보인다. */
  estimated: z.literal(true).optional(),
  /** 날짜별 기록에서 낸 달에서 기록이 남은 날 수. */
  coveredDays: z.number().int().min(0).max(31).optional(),
};

const snapshotSchema = z.object({
  month: z.string().regex(/^\d{4}-(0[1-9]|1[0-2])$/),
  ...recordedValuesShape,
  /** 바로 앞에 바꾸기 전의 값이다. 바꾼 기록을 되돌릴 때 이 값으로 그 달을 다시 쓴다. 한 단계만 남긴다. */
  previous: z.object(recordedValuesShape).optional(),
});

const usageFileSchema = z.object({
  schemaVersion: z.literal(1),
  snapshots: z.array(snapshotSchema),
});

export type UsageSnapshot = z.infer<typeof snapshotSchema>;

/** 다시 잰 토큰이 기록보다 작아 바꾸지 않았다. 세션 기록이 기기에서 지워진 뒤에 다시 재면 이렇게 된다. */
export class UsageShrinkError extends Error {}

/** 기록에 없을 수 있는 칸. `--fill-missing` 은 이 칸만 채운다. */
const FILLABLE_FIELDS = ["agentHours", "wallHours"] as const;
export type FillableField = (typeof FILLABLE_FIELDS)[number];

/** 날짜별 기록에서 낸 한 달 값. 추정한 달이면 `estimated` 와 기록이 남은 날 수를 함께 갖는다. */
export type DailyMonthTotal = MonthlyMeasurement & {
  estimated: boolean;
  coveredDays: number;
};

/** 수집기가 쓰는 만큼의 기록 저장소. 테스트는 대역을 넣는다. */
export type UsageSnapshotStore = {
  /** 기록된 달(`YYYY-MM`) 목록. */
  listMonths(): Promise<string[]>;
  /** `replaceNote` 가 있을 때만 이미 있는 달을 바꾼다. 사유는 그 달이 새로 생길 때도 함께 남긴다. */
  putMeasured(
    measurement: MonthlyMeasurement,
    measuredOn: string,
    options?: { replaceNote?: string },
  ): Promise<{ created: boolean; replaced: boolean }>;
  /**
   * 이미 있는 달에서 기록에 없던 칸만 다시 잰 값으로 채운다. 토큰과 비용처럼 이미 있는 값은 바꾸지 않는다.
   * 다시 잰 토큰이 기록보다 작으면 채운 값이 일부 세션 기록 기준이라고 note 에 남긴다.
   */
  fillMissing(
    measurement: MonthlyMeasurement,
    options: { note: string },
  ): Promise<{ filled: FillableField[] }>;
  /**
   * 날짜별 기록에서 낸 달 값을 쓴다. 기록이 없으면 만든다.
   * 추정이 아닌 기록은 제공자별 토큰이 모두 기록 이상일 때만 바꾼다. 바뀌기 전 값은 `previous` 에 남긴다.
   * 하나라도 작으면 바꾸지 않는다(`kept`). 다른 기기 합계를 더한 기록이나 지워지기 전에 잰 기록을 지키려는 것이다.
   */
  putFromDays(
    total: DailyMonthTotal,
    measuredOn: string,
    note?: string,
  ): Promise<{ created: boolean; replaced: boolean; kept: boolean }>;
};

export function resolveUsageFilePath(
  environment: Record<string, string | undefined>,
  home: string,
): string {
  const configured = environment[USAGE_FILE_ENV]?.trim();
  if (!configured)
    return join(home, ".fos-career", "agent-usage", "snapshots.json");
  if (!isAbsolute(configured))
    throw new Error(`${USAGE_FILE_ENV} 는 절대 경로여야 한다.`);
  return configured;
}

/** 파일이 없으면 빈 목록이다. 꼴이 다르면 던지고 파일을 건드리지 않는다. */
export function readUsageFile(filePath: string): UsageSnapshot[] {
  const json = readJsonFile(filePath);
  if (json === undefined) return [];
  const parsed = usageFileSchema.safeParse(json);
  if (!parsed.success)
    throw new Error(`사용량 파일이 계약과 다르다: ${filePath}`);
  if (
    new Set(parsed.data.snapshots.map((snapshot) => snapshot.month)).size !==
    parsed.data.snapshots.length
  ) {
    throw new Error(`사용량 파일에 같은 달이 두 번 있다: ${filePath}`);
  }
  return parsed.data.snapshots;
}

function writeUsageFile(filePath: string, snapshots: UsageSnapshot[]): void {
  const sorted = [...snapshots].sort((left, right) =>
    left.month.localeCompare(right.month),
  );
  writeJsonFileAtomically(
    filePath,
    { schemaVersion: 1, snapshots: sorted },
    ".snapshots",
  );
}

const formatTokens = (value: number) => value.toLocaleString("en-US");

/** 바꾸기 전 값. 그 앞의 `previous` 는 넣지 않아 한 단계만 남는다. */
function previousOf(
  snapshot: UsageSnapshot,
): z.infer<typeof snapshotSchema>["previous"] {
  const { month: _month, previous: _previous, ...values } = snapshot;
  return values;
}

function joinNote(existing: string | undefined, added: string): string {
  return existing ? `${existing} / ${added}` : added;
}

export function createUsageFileStore(filePath: string): UsageSnapshotStore {
  return {
    async listMonths() {
      return readUsageFile(filePath).map((snapshot) => snapshot.month);
    },
    async putMeasured(measurement, measuredOn, options = {}) {
      const snapshots = readUsageFile(filePath);
      const existing = snapshots.findIndex(
        (snapshot) => snapshot.month === measurement.month,
      );
      const note = options.replaceNote?.trim();
      if (existing >= 0 && !note) return { created: false, replaced: false };
      const before = existing >= 0 ? snapshots[existing]! : undefined;
      if (
        before &&
        (measurement.claudeTokens < before.claudeTokens ||
          measurement.codexTokens < before.codexTokens ||
          measurement.grokTokens < before.grokTokens)
      ) {
        throw new UsageShrinkError(
          `다시 잰 토큰이 기록보다 작아 바꾸지 않았다. ` +
            `Claude 기록 ${formatTokens(before.claudeTokens)}, 다시 잰 값 ${formatTokens(measurement.claudeTokens)}. ` +
            `Codex 기록 ${formatTokens(before.codexTokens)}, 다시 잰 값 ${formatTokens(measurement.codexTokens)}. ` +
            `Grok 기록 ${formatTokens(before.grokTokens)}, 다시 잰 값 ${formatTokens(measurement.grokTokens)}. ` +
            `세션 기록이 지워졌을 수 있다. 기록에 없던 칸만 채우려면 --fill-missing ${measurement.month} --note <사유> 를 쓴다.`,
        );
      }
      const snapshot: UsageSnapshot = snapshotSchema.parse({
        ...monthlyValues(measurement),
        measuredOn,
        source: "MEASURED",
        ...(note ? { note } : {}),
        ...(before ? { previous: previousOf(before) } : {}),
      });
      if (existing >= 0) snapshots[existing] = snapshot;
      else snapshots.push(snapshot);
      writeUsageFile(filePath, snapshots);
      return { created: existing < 0, replaced: existing >= 0 };
    },
    async fillMissing(measurement, options) {
      const snapshots = readUsageFile(filePath);
      const existing = snapshots.findIndex(
        (snapshot) => snapshot.month === measurement.month,
      );
      if (existing < 0)
        throw new Error(
          `${measurement.month} 은 기록이 없어 채울 칸이 없다. 기록이 없는 달은 --fill-missing 없이 수집한다.`,
        );
      const before = snapshots[existing]!;
      const filled = FILLABLE_FIELDS.filter(
        (field) => before[field] === undefined,
      );
      if (filled.length === 0) return { filled };
      const partial =
        measurement.claudeTokens < before.claudeTokens ||
        measurement.codexTokens < before.codexTokens ||
        measurement.grokTokens < before.grokTokens;
      const added =
        `${options.note.trim()} (채운 칸: ${filled.join(", ")}` +
        (partial
          ? ". 다시 잰 토큰이 기록보다 작아 일부 세션 기록 기준이다)"
          : ")");
      snapshots[existing] = snapshotSchema.parse({
        ...before,
        ...Object.fromEntries(
          filled.map((field) => [field, measurement[field]]),
        ),
        note: joinNote(before.note, added),
        previous: previousOf(before),
      });
      writeUsageFile(filePath, snapshots);
      return { filled };
    },
    async putFromDays(total, measuredOn, note) {
      const snapshots = readUsageFile(filePath);
      const existing = snapshots.findIndex(
        (snapshot) => snapshot.month === total.month,
      );
      const before = existing >= 0 ? snapshots[existing]! : undefined;
      if (
        before &&
        !before.estimated &&
        (total.claudeTokens < before.claudeTokens ||
          total.codexTokens < before.codexTokens ||
          total.grokTokens < before.grokTokens)
      ) {
        return { created: false, replaced: false, kept: true };
      }
      const snapshot: UsageSnapshot = snapshotSchema.parse({
        ...monthlyValues(total),
        measuredOn,
        source: "DAILY",
        coveredDays: total.coveredDays,
        ...(total.estimated ? { estimated: true } : {}),
        ...(note ? { note } : {}),
        ...(before ? { previous: previousOf(before) } : {}),
      });
      if (before && sameMonthValues(before, snapshot))
        return { created: false, replaced: false, kept: false };
      if (existing >= 0) snapshots[existing] = snapshot;
      else snapshots.push(snapshot);
      writeUsageFile(filePath, snapshots);
      return { created: !before, replaced: !!before, kept: false };
    },
  };
}

/** 측정값에서 기록 칸만 고른다. 날짜별 합계의 추정 칸 같은 다른 칸이 섞이지 않게 한다. */
function monthlyValues(measurement: MonthlyMeasurement): MonthlyMeasurement {
  const {
    month,
    claudeTokens,
    codexTokens,
    grokTokens,
    claudeCostUsd,
    codexCostUsd,
    sessions,
    unpricedTokens,
    agentHours,
    wallHours,
  } = measurement;
  return {
    month,
    claudeTokens,
    codexTokens,
    grokTokens,
    claudeCostUsd,
    codexCostUsd,
    sessions,
    unpricedTokens,
    agentHours,
    wallHours,
  };
}

/** 날짜별 기록으로 다시 낸 값이 기록과 같은지. 같으면 날마다 돌아도 기록과 previous 를 바꾸지 않는다. */
function sameMonthValues(before: UsageSnapshot, after: UsageSnapshot): boolean {
  const keys = [
    "claudeTokens",
    "codexTokens",
    "grokTokens",
    "claudeCostUsd",
    "codexCostUsd",
    "sessions",
    "unpricedTokens",
    "agentHours",
    "wallHours",
    "source",
    "estimated",
    "coveredDays",
  ] as const;
  return keys.every((key) => before[key] === after[key]);
}
