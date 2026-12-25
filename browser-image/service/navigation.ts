import type { CDPSession, Page } from "playwright-core";
import { guardSession } from "./connection.ts";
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

/**
 * 이동을 시작하고, 시간이 지나거나 요청이 끝나 기다리기를 그만두면 그 이동도 끊는다.
 * Playwright 는 기다리기만 그만둔다. 응답을 기다리는 이동이 탭에 남아 있으면 Chromium 은 렌더러가 답할 명령(문서 묻기,
 * 식 실행)에 답하지 않아 다음 이동과 읽기가 모두 마감으로 끝난다(2026-12-25 실측).
 *
 * @param open 이동을 시작하고 문서가 바뀔 때까지 기다린다. signal 이 끝나면 기다리기를 그만둔다
 * @param kept 이동을 남겨야 하는가. 닫지 않고 남긴 창에 멈춘 이동은 사람이나 비서가 답하면 이어진다. 앞 화면의 제출이 응답을 기다리면 함께 끊긴다
 * @param stopped 끊은 뒤에 부른다
 */
export async function cutStalled<T>(
  session: CDPSession,
  signal: AbortSignal,
  kept: () => boolean,
  open: () => Promise<T>,
  stopped: () => void = () => {},
): Promise<T> {
  signal.throwIfAborted();
  try {
    return await open();
  } catch (error) {
    const stalled = signal.aborted || (error as Error).name === "TimeoutError";
    // 동작의 세션은 마감에 떼므로 감시 세션으로 보낸다. 이 명령은 브라우저 프로세스가 답해 막힌 탭에서도 끝난다
    if (stalled && !kept()) {
      await guardSession(session)
        .send("Page.stopLoading")
        .catch(() => {});
      stopped();
    }
    throw error;
  }
}

/** 최상위 문서에 닿았는지 확인한다. 일시 장애임을 알 수 있을 때만 재시도를 허용한다. */
export async function navigateDocument(
  page: Pick<Page, "goto">,
  url: string,
  timeout: number,
  signal: AbortSignal,
): Promise<void> {
  const response = await page
    .goto(url, { waitUntil: "commit", timeout, signal })
    .catch((error: unknown) => {
      if (signal.aborted) throw new DeadlineExceeded();
      if (error instanceof ScreenFailure) throw error;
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
