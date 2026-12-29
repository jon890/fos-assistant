const HIDDEN = "[가림]";

function pattern(value: string, ignoreCase: boolean) {
  const escaped = value.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  return new RegExp(escaped, ignoreCase ? "giu" : "gu");
}

/** 연결 값이 주소나 본문에 있어도 도구 결과에 남지 않게 바꾼다. 그 값이 없는 다른 주소는 그대로 둔다. */
export function hideConnectionSecrets<T>(
  value: T,
  secrets: { username: string; password: string },
): T {
  const items = [
    { value: secrets.password, ignoreCase: false },
    { value: secrets.username, ignoreCase: true },
  ]
    .filter((item) => item.value.length > 0)
    .sort((left, right) => right.value.length - left.value.length);
  const hide = (text: string) => {
    let hidden = text;
    for (const item of items)
      hidden = hidden.replace(pattern(item.value, item.ignoreCase), HIDDEN);
    return hidden;
  };
  const walk = (current: unknown): unknown => {
    if (typeof current === "string") return hide(current);
    if (Array.isArray(current)) return current.map(walk);
    if (current && typeof current === "object")
      return Object.fromEntries(
        Object.entries(current).map(([key, item]) => [key, walk(item)]),
      );
    return current;
  };
  return walk(value) as T;
}
