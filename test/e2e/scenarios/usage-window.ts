/**
 * 사용량 검사가 날짜 경계를 넘겨도 같은 실행을 세는 계산이다.
 *
 * <p>서버를 부르지 않는다. 검사 시작에 고정한 시각 이후만 보고, 자정과 월말과 연말로
 * 서비스 날짜가 바뀌어도 그 구간의 시나리오 실행은 한 묶음으로 남긴다.
 */

/** Control Plane 의 서비스 시간대다. `application.yml` 의 `assistant.time.zone` 과 같다. */
export const USAGE_SERVICE_ZONE = "Asia/Seoul";

export type WindowExecution = {
  id: number;
  conversationId: string | null;
  startedAt: string;
  status: string;
  estimatedCostMicros: number | null;
  costMode: string;
};

export type UsageWindowSplit = {
  /** 시나리오가 남긴 실행. 날짜가 달라도 한 묶음이다. */
  scenario: WindowExecution[];
  /** 날이 바뀌며 기본 대화 요약으로 끼어든 실행. */
  dayRollSummaries: WindowExecution[];
};

function instantOf(value: string): number {
  const parsed = Date.parse(value);
  if (Number.isNaN(parsed)) {
    throw new Error(`실행 시각을 읽지 못했다: ${value}`);
  }
  return parsed;
}

/** 서비스 시간대의 달력 날짜다. `2026-12-31` 형태다. */
export function serviceDate(instant: string, zone: string): string {
  return new Intl.DateTimeFormat("en-CA", {
    timeZone: zone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date(instantOf(instant)));
}

/** 서비스 시간대의 달이다. `2026-12` 형태다. */
export function serviceMonth(instant: string, zone: string): string {
  return serviceDate(instant, zone).slice(0, 7);
}

/**
 * 검사 시작 이후의 실행을 시나리오 실행과 날 바뀜 요약으로 나눈다.
 *
 * <p>서비스 날짜가 하나면 대화 없는 실행도 시나리오에 둔다. 날짜가 둘 이상이고 대화 없는
 * 실행이 `detachedScenarioRuns` 보다 많으면, 시각이 이른 것부터 그 수만큼만 시나리오에
 * 두고 나머지는 날 바뀜 요약으로 둔다. 시작 시각보다 앞선 실행은 어느 쪽에도 넣지 않는다.
 */
export function splitUsageWindow(
  executions: readonly WindowExecution[],
  countedFrom: string,
  detachedScenarioRuns: number,
  zone: string,
): UsageWindowSplit {
  const from = instantOf(countedFrom);
  const inWindow = executions.filter(
    (execution) => instantOf(execution.startedAt) >= from,
  );
  const dates = new Set(
    inWindow.map((execution) => serviceDate(execution.startedAt, zone)),
  );
  if (dates.size < 2) {
    return { scenario: inWindow, dayRollSummaries: [] };
  }
  const detached = inWindow
    .filter((execution) => execution.conversationId === null)
    .slice()
    .sort((left, right) => {
      const byTime = instantOf(left.startedAt) - instantOf(right.startedAt);
      return byTime === 0 ? left.id - right.id : byTime;
    });
  const summaryCount = Math.max(0, detached.length - detachedScenarioRuns);
  const summaryIds = new Set(
    detached
      .slice(detached.length - summaryCount)
      .map((execution) => execution.id),
  );
  return {
    scenario: inWindow.filter((execution) => !summaryIds.has(execution.id)),
    dayRollSummaries: inWindow.filter((execution) =>
      summaryIds.has(execution.id),
    ),
  };
}

/**
 * 이번 달 합계가 세는 실행이다.
 *
 * <p>합계 API 는 서비스 시간대의 그 달만 보고, 도는 중인 실행은 빼 둔다.
 */
export function finishedInMonth(
  executions: readonly WindowExecution[],
  month: string,
  zone: string,
): WindowExecution[] {
  return executions.filter(
    (execution) =>
      execution.status !== "RUNNING" &&
      serviceMonth(execution.startedAt, zone) === month,
  );
}
