import type { Page } from "playwright-core";
import { DeadlineExceeded } from "./operations.ts";
import { ScreenFailure } from "./sites.ts";

const TRANSIENT_NETWORK_ERRORS = new Set([
  "ERR_CONNECTION_REFUSED",
  "ERR_CONNECTION_TIMED_OUT",
  "ERR_DNS_TIMED_OUT",
  "ERR_INTERNET_DISCONNECTED",
]);

const READABLE_REFUSAL_STATUS = new Set([403, 429]);

/** 연결 오류가 나기 전에 요청을 막았거나 첫 주소에서 이미 응답을 받았을 때는 다시 열지 않는다. */
export function guardedNavigationFailure(
  cut: number,
  redirected: boolean,
  error: ScreenFailure,
): ScreenFailure {
  if (cut > 0) return new ScreenFailure("blocked_site");
  return redirected ? new ScreenFailure("page_unreachable") : error;
}

/** 최상위 문서에 닿았는지 확인한다. 일시 장애임을 알 수 있을 때만 재시도를 허용한다. */
export async function navigateDocument(
  page: Pick<Page, "goto">,
  url: string,
  timeout: number,
  signal: AbortSignal,
): Promise<void> {
  const response = await page
    .goto(url, { waitUntil: "commit", timeout })
    .catch((error: unknown) => {
      if (signal.aborted) throw new DeadlineExceeded();
      // Playwright 진단 첫 줄의 오류 코드만 본다. 그 뒤에 붙는 주소나 호출 기록은 보지 않는다.
      const code =
        error instanceof Error
          ? /^page\.goto: net::(ERR_[A-Z_]+)\b/.exec(error.message)?.[1]
          : undefined;
      if (code && TRANSIENT_NETWORK_ERRORS.has(code))
        throw new ScreenFailure("navigation_retryable");
      throw new ScreenFailure("page_unreachable");
    });
  const status = response?.status();
  if (status === 451) throw new ScreenFailure("site_refused");
  if (status !== undefined && READABLE_REFUSAL_STATUS.has(status))
    throw new ScreenFailure("site_refused_screen");
}
