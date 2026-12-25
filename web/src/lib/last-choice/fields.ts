import { AMOUNT_BOUND, QUANTITY_MAX } from "./limits.ts";

/** 밖에서 받은 값의 칸 하나를 검사하고 옮기는 도우미다. 어느 칸이 꼭 있어야 하는지는 부르는 쪽이 정한다 */

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

/** 값이 없으면 칸을 빼고, 있으면 검사를 지난 값만 둔다. 틀리면 던진다 */
function optional<K extends string, T>(
  key: K,
  value: unknown,
  check: (value: unknown) => boolean,
): Partial<Record<K, T>> {
  if (value == null) return {};
  if (!check(value)) throw new Error();
  return { [key]: value } as Partial<Record<K, T>>;
}

export const num = <K extends string>(
  key: K,
  value: unknown,
  check: (value: unknown) => boolean = amount,
) => optional<K, number>(key, value, check);
export const str = <K extends string>(
  key: K,
  value: unknown,
  check: (value: unknown) => boolean,
) => optional<K, string>(key, value, check);
export const line = (max: number) => (value: unknown) => text(value, max);

/** 보여 주기만 하는 칸은 모양이 틀리면 그 칸만 버리고 카드는 그린다 */
export const soft = <K extends string>(
  key: K,
  value: unknown,
  check: (value: unknown) => boolean,
): Partial<Record<K, string>> =>
  value != null && check(value)
    ? ({ [key]: value } as Partial<Record<K, string>>)
    : {};

export const softAmount = <K extends string>(
  key: K,
  value: unknown,
): Partial<Record<K, number>> =>
  amount(value) ? ({ [key]: value } as Partial<Record<K, number>>) : {};

export function need<T>(value: T | null): T {
  if (value === null) throw new Error();
  return value;
}

export function object(value: unknown): Record<string, unknown> | null {
  return value !== null && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

export function list(value: unknown, max: number): unknown[] {
  if (!Array.isArray(value) || value.length > max) throw new Error();
  return value;
}

/** 공백이 아닌 한 줄 글이다 */
export function text(value: unknown, max: number): boolean {
  return (
    typeof value === "string" &&
    value.trim().length > 0 &&
    [...value].length <= max &&
    !/[\u0000-\u001f\u007f-\u009f]/.test(value)
  );
}

export function amount(value: unknown): boolean {
  return (
    Number.isSafeInteger(value) &&
    (value as number) >= 0 &&
    (value as number) < AMOUNT_BOUND
  );
}

/** 옵션 추가 금액은 할인 옵션이면 음수일 수 있다 */
export function signedAmount(value: unknown): boolean {
  return (
    Number.isSafeInteger(value) && Math.abs(value as number) < AMOUNT_BOUND
  );
}

export function revision(value: unknown): boolean {
  return Number.isSafeInteger(value) && (value as number) >= 1;
}

export function quantity(value: unknown): boolean {
  return (
    Number.isInteger(value) &&
    (value as number) >= 1 &&
    (value as number) <= QUANTITY_MAX
  );
}

export function uuid(value: unknown): boolean {
  return typeof value === "string" && UUID_PATTERN.test(value);
}

/** 링크와 사진은 https 주소만 그린다 */
export function https(value: unknown): boolean {
  return typeof value === "string" && /^https:\/\/\S{1,2040}$/.test(value);
}
