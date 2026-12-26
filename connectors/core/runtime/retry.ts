import { setTimeout as delay } from "node:timers/promises";

type Fetch = (url: string, init: RequestInit) => Promise<Response>;

export function retryDelay(value: string | null, now = Date.now()): number {
  if (!value) return 0;
  if (/^\d+$/.test(value)) return Number(value) * 1000;
  const date = Date.parse(value);
  return Number.isFinite(date) ? Math.max(0, date - now) : 0;
}

function transient(status: number) {
  return status === 429 || (status >= 500 && status < 600);
}

/** 두 요청과 대기가 원래 요청의 시간 상한을 함께 쓴다. 기한을 넘기면 한도 응답을 그대로 돌려준다. */
export async function fetchWithRetry(
  url: string,
  options: Omit<RequestInit, "signal"> & { timeoutMs: number },
  send: Fetch = fetch,
) {
  const { timeoutMs, ...request } = options;
  const deadline = performance.now() + timeoutMs;
  const init = { ...request, signal: AbortSignal.timeout(timeoutMs) };
  const first = await send(url, init);
  if (init.method !== "GET" || !transient(first.status)) return first;
  const wait =
    first.status === 429 ? retryDelay(first.headers.get("retry-after")) : 0;
  if (wait >= deadline - performance.now() || wait > 2_147_483_647)
    return first;
  if (wait > 0) {
    try {
      await delay(wait, undefined, { signal: init.signal });
    } catch {
      return first;
    }
  }
  await first.body?.cancel().catch(() => undefined);
  if (init.signal.aborted || performance.now() >= deadline) return first;
  try {
    return await send(url, init);
  } catch {
    // 두 번째 응답이 없으면 처음 확인한 상태와 대기 시간을 오류 분류에 쓴다.
    return first;
  }
}

/** 서비스가 준 글을 내보내지 않고 최종 조회 오류에만 재시도 정보를 붙인다. */
export function readFailure(method: string | undefined, response: Response) {
  if (method !== "GET" || !transient(response.status)) return undefined;
  const wait = retryDelay(response.headers.get("retry-after"));
  return {
    reason: "retry_exhausted",
    remaining_attempts: 0,
    retry_after_seconds: Number.isSafeInteger(wait)
      ? Math.ceil(wait / 1000)
      : 0,
  };
}

export type ReadFailure = ReturnType<typeof readFailure>;
