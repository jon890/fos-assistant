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
