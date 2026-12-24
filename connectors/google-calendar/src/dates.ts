import { RANGE_MAX_DAYS, TIME_ZONE_OFFSET } from "./constants.ts";
import { GoogleCalendarError } from "./errors.ts";

const DAY_MS = 86_400_000;
const OFFSET_MS =
  Date.parse("1970-01-01T00:00:00Z") -
  Date.parse(`1970-01-01T00:00:00${TIME_ZONE_OFFSET}`);

/** `YYYY-MM-DD` 가 실제로 있는 날짜인가. */
export function isDate(value: unknown): value is string {
  if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(value))
    return false;
  const time = Date.parse(`${value}T00:00:00Z`);
  return (
    Number.isFinite(time) && new Date(time).toISOString().slice(0, 10) === value
  );
}

export function addDays(date: string, days: number) {
  return new Date(Date.parse(`${date}T00:00:00Z`) + days * DAY_MS)
    .toISOString()
    .slice(0, 10);
}

/** 서비스 시간대에서 그날이 시작하는 시각이다. */
export function dayStart(date: string) {
  return `${date}T00:00:00${TIME_ZONE_OFFSET}`;
}

/** 시각을 서비스 시간대의 글로 바꾼다. */
export function localTime(time: number) {
  return `${new Date(time + OFFSET_MS).toISOString().slice(0, 19)}${TIME_ZONE_OFFSET}`;
}

/** 마지막 날까지 포함한 날짜 범위를 검사하고, 끝을 포함하지 않는 Google 의 조회 범위로 바꾼다. */
export function dateRange(startDate: string, endDate: string) {
  if (
    !isDate(startDate) ||
    !isDate(endDate) ||
    endDate < startDate ||
    addDays(startDate, RANGE_MAX_DAYS) <= endDate
  )
    throw new GoogleCalendarError("GOOGLE_CALENDAR_INVALID_INPUT");
  return {
    timeMin: dayStart(startDate),
    timeMax: dayStart(addDays(endDate, 1)),
  };
}
