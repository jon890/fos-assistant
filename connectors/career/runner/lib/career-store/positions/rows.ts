/** 질의 결과 행의 칸을 읽고 쓰는 도구다. 대상마다의 행 변환은 그 저장소 파일이 갖는다. */

export type RawRow = Record<string, unknown>;

export function iso(value: unknown): string {
  if (value instanceof Date) return value.toISOString();
  const text = String(value);
  return /Z$|[+-]\d\d:\d\d$/.test(text)
    ? new Date(text).toISOString()
    : new Date(`${text}Z`).toISOString();
}

/**
 * `DATE` 열을 `YYYY-MM-DD` 로 읽는다.
 *
 * `toISOString()` 은 UTC 로 바꾸므로 프로세스 시간대가 UTC 가 아니면 하루가 밀린다.
 * 드라이버가 `DATE` 를 지역 시간 자정의 `Date` 로 주기 때문이다.
 * 진입점이 시간대를 고정하는 순서에 기대지 않도록 지역 시간 필드를 그대로 읽는다.
 */
/** `DATE` 열이 비었으면 null 이다. `String(null)` 은 `"null"` 이 되어 날짜로 쓰면 안 된다. */
export function nullableDateOnly(value: unknown): string | null {
  if (value == null) return null;
  return dateOnly(value);
}

export function dateOnly(value: unknown): string {
  if (!(value instanceof Date)) return String(value).slice(0, 10);
  const month = String(value.getMonth() + 1).padStart(2, "0");
  const day = String(value.getDate()).padStart(2, "0");
  return `${value.getFullYear()}-${month}-${day}`;
}

/** 시각은 UTC ISO 문자열로 저장한다. 폭이 같아 문자열 비교가 시간 순서와 같다. */
export function at(value: string): string {
  return new Date(value).toISOString();
}

export function number(value: unknown): number {
  return Number(value);
}

export function jsonValue<T>(value: unknown): T {
  return (typeof value === "string" ? JSON.parse(value) : value) as T;
}

export function optionalText(value: unknown): string | undefined {
  return value === null || value === undefined ? undefined : String(value);
}
