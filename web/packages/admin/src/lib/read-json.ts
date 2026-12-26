/** 응답의 JSON 을 읽는다. 요청이 실패했거나 거절됐으면 `null` 이다. */
export async function readJson<T>(
  response: Promise<Response>,
): Promise<T | null> {
  try {
    const resolved = await response;
    return resolved.ok ? ((await resolved.json()) as T) : null;
  } catch {
    return null;
  }
}

export type Found<T> =
  | { kind: "ready"; value: T }
  | { kind: "missing" }
  | { kind: "failed" };

/** 하나를 가리켜 읽은 응답이다. 없는 것(404)과 읽지 못한 것을 나눈다. */
export async function readFound<T>(
  response: Promise<Response>,
): Promise<Found<T>> {
  try {
    const resolved = await response;
    if (resolved.status === 404) return { kind: "missing" };
    return resolved.ok
      ? { kind: "ready", value: (await resolved.json()) as T }
      : { kind: "failed" };
  } catch {
    return { kind: "failed" };
  }
}
