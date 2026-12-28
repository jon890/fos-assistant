import { dailyFilePathFor, readDailyFile } from "./daily_file.ts";
import { readJsonFile, writeJsonFileAtomically } from "./json_file.ts";

const TWO_DAYS_MS = 2 * 24 * 60 * 60 * 1000;
const statusFile = (usageFile: string) => `${usageFile}.collection.json`;

/** 날짜별 값이 바뀌지 않은 날도 수집이 끝난 시각을 저장한다. */
export function recordCollection(usageFile: string, now: Date): void {
  writeJsonFileAtomically(
    statusFile(usageFile),
    now.toISOString(),
    ".collection",
  );
}

export function staleCollectionWarning(
  usageFile: string,
  now: Date,
): string | undefined {
  const stored = readJsonFile(statusFile(usageFile));
  let last = typeof stored === "string" ? Date.parse(stored) : NaN;
  if (!Number.isFinite(last)) {
    // 수집 시각을 따로 남기기 전의 기록은 마지막 측정 날짜로 판단한다.
    const date = readDailyFile(dailyFilePathFor(usageFile)).reduce(
      (latest, day) => (day.measuredOn > latest ? day.measuredOn : latest),
      "",
    );
    last = Date.parse(`${date}T00:00:00`);
  }
  if (now.getTime() - last > TWO_DAYS_MS)
    return "수집 지연: 마지막 날짜별 사용량 수집이 이틀 넘게 지났습니다.";
}
