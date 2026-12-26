/** 회사 tier 실행과 분석 실행을 여닫는 서비스가 함께 지키는 값이다. */

/** 회사 tier 평가 임차권의 길이. 이 시간이 지나면 처리 중 표시를 회수한다. */
export const COMPANY_TIER_LEASE_MS = 2 * 60 * 60 * 1000;

/** 회사 tier 실행이 없는 옛 수집을 해석할 때 쓰는 계약 버전이다. 요청 schema 의 기본값과 같다. */
export const DEFAULT_ANALYSIS_CONTRACT_VERSION = 1;

export function dateOnlyAfterDays(iso: string, days: number): string {
  const date = new Date(iso);
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}
