/** 계약의 커밋이거나 기록이 없으면 null 이다. 잘못된 응답은 undefined 로 구분한다. */
export function sourceCommit(value: unknown): string | null | undefined {
  if (value === null) return null;
  if (
    typeof value === "string" &&
    value.length === 40 &&
    /^[0-9a-f]{40}$/.test(value)
  )
    return value;
  return undefined;
}
