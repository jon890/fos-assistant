/**
 * 끊긴 스트림의 실행 상태를 다시 묻는 간격이다. 보는 창의 조회 주기와 같다.
 */
export const INTERRUPTED_RECHECK_INTERVAL_MS = 3_000;

/**
 * 끊긴 스트림의 실행 상태를 묻는 최대 횟수다. 간격과 곱해 약 2분이다.
 *
 * <p>배포로 웹 서버가 다시 뜨는 동안에는 스트림과 함께 상태 조회와 이력 읽기도 실패한다. 그 사이 서버의 실행은
 * 계속 돌다가 답을 저장한다. 다시 뜰 때까지 묻되, 끝내 닿지 않으면 끊김으로 마무리해 영원히 묻지 않는다.
 */
export const INTERRUPTED_RECHECK_ATTEMPTS = 40;

type RecheckOptions = {
  attempts?: number;
  intervalMs?: number;
  /** 다음 물음까지 기다린다. 테스트가 시간을 건너뛰려고 바꾼다. */
  wait?: (ms: number) => Promise<void>;
};

export const waitFor = (ms: number) =>
  new Promise<void>((resolve) => window.setTimeout(resolve, ms));

/**
 * `ask` 가 답을 알 때까지 간격을 두고 되풀이해 묻는다. `ask` 는 서버에 닿지 못해 모르면 `null` 을 돌려준다.
 * 상한까지 모르면 `null` 을 돌려준다.
 */
export async function recheckUntilKnown<T>(
  ask: () => Promise<T | null>,
  {
    attempts = INTERRUPTED_RECHECK_ATTEMPTS,
    intervalMs = INTERRUPTED_RECHECK_INTERVAL_MS,
    wait = waitFor,
  }: RecheckOptions = {},
): Promise<T | null> {
  for (let attempt = 1; ; attempt += 1) {
    const known = await ask();
    if (known !== null) return known;
    if (attempt >= attempts) return null;
    await wait(intervalMs);
  }
}
