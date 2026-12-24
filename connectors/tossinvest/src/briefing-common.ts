import { NAME_MAX_CHARS } from "./constants.ts";
import { withDeadline } from "./rate-limit.ts";
import { isObject, truncateCodePoints, type JsonObject } from "./values.ts";

/** 브리핑 줄 도구(`briefing-tools.ts`, `briefing-orders.ts`)가 함께 쓰는 값과 도우미다. */

export const DAY_MS = 24 * 60 * 60 * 1000;
export const KST_OFFSET_MS = 9 * 60 * 60 * 1000;
/**
 * 도구가 불린 뒤의 시간 예산(ms)이다. 대시보드가 도구 하나를 10초 기다리고, 넘기면 이 플러그인의 줄을 모두 버린다.
 * `optional` 은 장 일정, 환율, 조건주문 쪽 읽기의 마감이다. 진행 중인 요청도 이 시각에 끊고 대신 쓸 값으로 넘어간다.
 * `names` 는 종목 이름 조회의 마감이다. 넘기면 종목 코드를 쓴다. 테스트가 짧게 바꾼다.
 */
export const BRIEFING_BUDGET = { optional: 7_000, names: 8_000 };
export const PAGE_LIMIT = "100";
/** Control Plane 이 플러그인 하나의 줄에 두는 글자 수 상한이다(connectors/README.md 의 「브리핑 선언」). */
export const LINES_MAX_CHARS = 2_000;
export type Line = string | { text: string; reference: true };

export const rows = (value: unknown): JsonObject[] =>
  Array.isArray(value) ? value.filter(isObject) : [];
export const numberOf = (raw: unknown): number | null => {
  const parsed = typeof raw === "string" ? Number(raw) : raw;
  return typeof parsed === "number" && Number.isFinite(parsed) ? parsed : null;
};

/** 시각 글의 epoch ms 다. 글이 아니거나 시각이 아니면 NaN 이다. */
export const timeOf = (raw: unknown): number =>
  typeof raw === "string" ? Date.parse(raw) : NaN;

/** 서비스가 준 종목 이름을 한 줄 글로 다듬는다. */
export const label = (raw: unknown, fallback: string) =>
  typeof raw === "string" && raw.trim() !== ""
    ? truncateCodePoints(raw.replace(/\s+/g, " ").trim(), NAME_MAX_CHARS)
    : fallback;

/** epoch ms 의 Asia/Seoul 날짜(YYYY-MM-DD)다. */
export const kstDate = (time: number) =>
  new Date(time + KST_OFFSET_MS).toISOString().slice(0, 10);
export const kstMinute = (time: number) =>
  new Date(time + KST_OFFSET_MS).toISOString().slice(0, 16).replace("T", " ");

/** 실패하거나 마감을 넘기면 null 이다. 마감은 도구가 불린 시각(`clock`)부터 잰다. */
export async function optional<T>(
  work: Promise<T>,
  deadline: number,
): Promise<T | null> {
  try {
    return await withDeadline(work, deadline);
  } catch {
    return null;
  }
}
