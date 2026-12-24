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

export interface Moment {
  allDay: boolean;
  /** 종일이면 `YYYY-MM-DD`, 아니면 서비스 시간대의 시각이다. */
  value: string;
}

/** 날짜만 있으면 종일, 시각이 있으면 시간 있는 일정의 값으로 읽는다. 시차를 적지 않은 시각은 서비스 시간대로 본다. */
export function moment(value: string): Moment | null {
  if (isDate(value)) return { allDay: true, value };
  const match =
    /^(\d{4}-\d{2}-\d{2})T([01]\d|2[0-3]):([0-5]\d)(?::([0-5]\d)(?:\.\d{1,6})?)?(Z|[+-](?:0\d|1[0-4]):[0-5]\d)?$/.exec(
      value,
    );
  if (!match || !isDate(match[1])) return null;
  const [, date, hour, minute, second = "00", offset = TIME_ZONE_OFFSET] =
    match;
  return {
    allDay: false,
    value: localTime(
      Date.parse(`${date}T${hour}:${minute}:${second}${offset}`),
    ),
  };
}

/** 두 값의 간격이다. 종일이면 날 수, 아니면 밀리초다. */
export function distance(from: Moment, to: Moment) {
  const time = ({ allDay, value }: Moment) =>
    Date.parse(allDay ? `${value}T00:00:00Z` : value);
  return (time(to) - time(from)) / (from.allDay ? DAY_MS : 1);
}

export function shift(from: Moment, by: number): Moment {
  return {
    allDay: from.allDay,
    value: from.allDay
      ? addDays(from.value, by)
      : localTime(Date.parse(from.value) + by),
  };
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
