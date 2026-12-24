import {
  serviceLocalDateTime,
  serviceWallTimeToIso,
} from "../../packages/shared/src/lib/service-time.ts";

/**
 * 할 일의 기한 입력에 쓰는 시각 변환이다.
 *
 * <p>단위 테스트가 `node --test` 로 직접 읽으므로 상대 경로로 import 한다.
 */

const SEOUL_INPUT = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/;

/**
 * `datetime-local` 입력의 `YYYY-MM-DDTHH:mm` 을 서울의 그 시각으로 읽는다.
 *
 * @returns `toISOString()` 글. 빈 글이거나 형식이 틀리거나 없는 날짜면 `null`
 */
export function seoulInputToIso(value: string): string | null {
  const match = SEOUL_INPUT.exec(value);
  if (!match) return null;
  const [year, month, day, hour, minute] = match.slice(1).map(Number);
  const wall = Date.UTC(year, month - 1, day, hour, minute);
  const parsed = new Date(wall);
  // Date.UTC 는 2월 30일 같은 값을 다음 달로 넘긴다. 넘겼으면 없는 날짜로 본다.
  if (
    parsed.getUTCFullYear() !== year ||
    parsed.getUTCMonth() !== month - 1 ||
    parsed.getUTCDate() !== day ||
    parsed.getUTCHours() !== hour ||
    parsed.getUTCMinutes() !== minute
  ) {
    return null;
  }
  return serviceWallTimeToIso(wall);
}

/**
 * `seoulInputToIso` 의 반대다. 서울의 벽시계로 `datetime-local` 입력값을 만든다.
 *
 * @returns `null` 이거나 읽지 못하는 시각이면 빈 글
 */
export function isoToSeoulInput(iso: string | null): string {
  if (iso === null) return "";
  const time = new Date(iso).getTime();
  if (Number.isNaN(time)) return "";
  return serviceLocalDateTime(new Date(time)).slice(0, 16);
}
