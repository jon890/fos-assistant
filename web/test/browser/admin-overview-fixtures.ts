const SEOUL_MONTH = new Intl.DateTimeFormat("en-CA", {
  timeZone: "Asia/Seoul",
  year: "numeric",
  month: "2-digit",
});

/** 러너의 시간대가 아니라 서울 달력을 쓴다. */
export function seoulMonth(date: Date): string {
  return SEOUL_MONTH.format(date);
}

/** 실제로 읽은 달에 들어가는 준비 데이터의 개수를 센다. */
export function executionsInMonth(startedAt: string[], month: string): number {
  return startedAt.filter((iso) => seoulMonth(new Date(iso)) === month).length;
}

/** 이번 달과 다음 달 서울 월초에 각각 한 건을 심을 시각이다. 검사 도중 월이 바뀌어도 같은 기대를 확인한다. */
export function monthStartFixtures(now: Date): string[] {
  const parts = SEOUL_MONTH.formatToParts(now);
  const year = Number(parts.find((part) => part.type === "year")!.value);
  const month = Number(parts.find((part) => part.type === "month")!.value);
  return [month - 1, month].map((index) =>
    new Date(Date.UTC(year, index, 1, -9)).toISOString(),
  );
}
