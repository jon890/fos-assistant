export const SERVICE_TIME_ZONE = "Asia/Seoul";
export const SERVICE_TIME_ZONE_LABEL = "한국 시간";

const serviceClock = new Intl.DateTimeFormat("sv-SE", {
  timeZone: SERVICE_TIME_ZONE,
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});

/** 순간을 서비스 시간대의 시간대 없는 날짜와 시각으로 바꾼다. */
export function serviceLocalDateTime(date: Date): string {
  return serviceClock.format(date).replace(" ", "T");
}

/** UTC 값에 담은 벽시계 날짜와 시각을 바꾼다. 전환이 없는 고정 오프셋 구간을 전제로 한다. */
export function serviceWallTimeToIso(wall: number): string {
  const rendered = Date.parse(serviceLocalDateTime(new Date(wall)) + "Z");
  return new Date(wall - (rendered - wall)).toISOString();
}

const serviceDay = new Intl.DateTimeFormat("ko-KR", {
  timeZone: SERVICE_TIME_ZONE,
  month: "long",
  day: "numeric",
});

/** 서비스 시간대에 속한 순간을 월과 일로 표시한다. */
export function formatServiceDay(date: Date): string {
  return serviceDay.format(date);
}

/** 서버가 이미 묶은 달력 날짜를 월과 일로 표시한다. */
export function formatServiceCalendarDay(value: string): string {
  const wall = Date.parse(value + "T12:00:00Z");
  if (Number.isNaN(wall)) return value;
  return formatServiceDay(new Date(serviceWallTimeToIso(wall)));
}
