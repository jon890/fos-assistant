import { VALUE_MAX_CHARS } from "./constants.ts";

/** 모양을 아직 모르는 JSON 객체다. 칸의 값은 읽는 쪽이 좁힌다. */
export type JsonObject = Record<string, unknown>;

export const isObject = (value: unknown): value is JsonObject =>
  Boolean(value) && typeof value === "object" && !Array.isArray(value);

/** 응답의 `result` 가 객체면 그대로, 아니면 undefined 다. */
export const objectResult = (
  envelope: JsonObject | null,
): JsonObject | undefined =>
  isObject(envelope?.result) ? envelope.result : undefined;

/** 응답 목록에서 한 칸이 `value` 와 같은 첫 객체다. */
export const findRow = (
  list: unknown,
  key: string,
  value: unknown,
): JsonObject | undefined =>
  Array.isArray(list)
    ? list.filter(isObject).find((row) => row[key] === value)
    : undefined;

export const truncateCodePoints = (value: string, limit: number) =>
  Array.from(value).slice(0, limit).join("");

/**
 * 서비스가 준 값 하나를 결과에 담는다. 외부에서 온 글이므로 길이를 자른다.
 * 금액, 수량, 비율은 API 가 준 10진수 글 그대로 둔다. 숫자로 바꾸지 않는다.
 * 글과 유한한 숫자만 통과시키고 객체, 배열, null 같은 그 밖의 꼴은 null 이다.
 */
export const serviceValue = (raw: unknown): string | number | null => {
  if (typeof raw === "string") return truncateCodePoints(raw, VALUE_MAX_CHARS);
  if (typeof raw === "number" && Number.isFinite(raw)) return raw;
  return null;
};

const DECIMAL = /^-?\d+(\.\d+)?$/;

/**
 * 가격, 금액, 수량, 비율, 수수료, 세금처럼 10진수 글로 오는 값이다. 자르면 값이 바뀌므로 자르지 않는다.
 * 10진수 꼴이고 상한 안인 글과 유한한 숫자만 그대로 두고, 그 밖(상한 초과 포함)은 null 이다.
 */
export const decimalValue = (raw: unknown): string | number | null => {
  if (typeof raw === "string")
    return raw.length <= VALUE_MAX_CHARS && DECIMAL.test(raw) ? raw : null;
  if (typeof raw === "number" && Number.isFinite(raw)) return raw;
  return null;
};
