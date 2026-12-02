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
