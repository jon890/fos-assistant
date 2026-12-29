import type {
  ReadingSource,
  ReadingSourceAdapterId,
} from "../../reading_contracts.js";
import type { ReadingCandidateKind } from "../../reading_contracts.js";

export type { ReadingSourceAdapterId } from "../../reading_contracts.js";

export interface CollectedReading {
  title: string;
  url: string;
  published: string;
  excerpt?: string;
  kind: ReadingCandidateKind;
}

export interface ReadingSourceAdapterContext {
  cacheDir: string;
  cacheTtlHours: number;
  timeoutMs: number;
  maxCandidatesPerSource: number;
  /**
   * 소스를 읽지 못한 까닭 낱말을 받는다. 어댑터는 실패해도 빈 목록을 돌려 다른 소스 수집을 이어 가므로,
   * 「글이 없음」 과 「읽지 못함」 을 가르는 것은 이 목록뿐이다. 값은 `<단계>_http_<상태>` 나 `<단계>_<예외 종류>` 다.
   */
  onFailure?: (failure: string) => void;
}

/** 실패 까닭 낱말. 상태가 있으면 `<단계>_http_<상태>`, 없으면 소문자 예외 종류를 붙인다. 예외 메시지와 주소는 담지 않는다. */
export function failureWord(stage: string, cause: unknown): string {
  if (typeof cause === "number") return `${stage}_http_${cause}`;
  if (cause instanceof HttpStatusError) return `${stage}_http_${cause.status}`;
  if (!(cause instanceof Error)) return `${stage}_failed`;
  const name =
    cause.name && cause.name !== "Error" ? cause.name : cause.constructor.name;
  return `${stage}_${name.toLowerCase()}`;
}

/** 실패한 HTTP 상태를 담는 예외. 메시지에 주소를 넣지 않는다. */
export class HttpStatusError extends Error {
  constructor(readonly status: number) {
    super(`HTTP ${status}`);
  }
}

/** 잠깐의 장애로도 나오는 상태라 수집 끝에 그 소스만 다시 읽는다. */
export const RETRYABLE_HTTP_STATUSES: readonly number[] = [404, 500, 503];
/** 다시 읽기 전에 기다리는 시간. 원소 수가 다시 읽는 횟수다. */
export const DEFAULT_RETRY_DELAYS_MS: readonly number[] = [5_000, 15_000];

export interface ReadingSourceAdapter {
  id: ReadingSourceAdapterId;
  supports(source: ReadingSource): boolean;
  collect(
    source: ReadingSource,
    context: ReadingSourceAdapterContext,
  ): Promise<CollectedReading[]>;
}
