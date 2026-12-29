/**
 * 사용량 검사가 날짜 경계를 넘겨도 같은 실행을 세는 계산이다.
 *
 * <p>서버를 부르지 않는다. 검사 시작에 고정한 시각 이후만 보고, 추천과 요약은
 * 합성 실행기가 구별하는 입력 표지로 나눈다. 등록 순서로 이름을 붙이지 않는다.
 */

/** Control Plane 의 서비스 시간대다. `application.yml` 의 `assistant.service-time.zone` 과 같다. */
export const USAGE_SERVICE_ZONE = "Asia/Seoul";

export type WindowExecution = {
  id: number;
  conversationId: string | null;
  startedAt: string;
  status: string;
  /**
   * 합성 실행기에 보낸 입력이다.
   *
   * <p>추천과 요약 표지가 있으면 그 실행의 종류다. 사용량 API 는 이 칸을 주지 않아 비어 있을 수 있다.
   */
  input?: string;
};

/** 합성 실행기가 입력 첫 줄로 구별하는 표지다. fake Hermes 의 상수와 같은 글을 넘긴다. */
export type UsageMarkText = {
  starter: string;
  summary: string;
};

export type UsageMarkCount = {
  starters: number;
  summaries: number;
};

export type UsageWindowSplit<T> = {
  /** 시나리오가 남긴 실행. 날짜가 달라도 한 묶음이다. */
  scenario: T[];
  /** 입력 표지가 날짜 변경 요약인 실행. */
  dayRollSummaries: T[];
  /**
   * 날짜가 둘 이상인데 대화도 없고 추천·요약 표지도 없는 실행.
   *
   * <p>요약으로 이름 붙이지 않는다. 호출하는 쪽이 실패로 본다.
   */
  unmarked: T[];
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

/** 입력 첫 줄의 표지로 추천과 요약 수를 센다. 순서와 무관하다. */
export function countMarks(
  inputs: readonly string[],
  marks: UsageMarkText,
): UsageMarkCount {
  let starters = 0;
  let summaries = 0;
  for (const input of inputs) {
    if (input.startsWith(marks.summary)) summaries += 1;
    else if (input.startsWith(marks.starter)) starters += 1;
  }
  return { starters, summaries };
}

/**
 * 추천이 기대와 다르거나, 대화 없는 실행이 추천과 요약의 합과 다르면 오류 글을 돌려준다.
 *
 * <p>같으면 `null` 이다. 누락과 중복을 건수나 단가로 넘기지 않게 한다.
 */
export function detachedAccountingError(
  detachedCount: number,
  marks: UsageMarkCount,
  expectedStarters: number,
): string | null {
  if (marks.starters !== expectedStarters) {
    return `추천 실행이 ${expectedStarters}건이어야 하는데 ${marks.starters}건이다`;
  }
  const expectedDetached = marks.starters + marks.summaries;
  if (detachedCount !== expectedDetached) {
    return `대화 없는 실행 ${detachedCount}건이 추천 ${marks.starters}건과 요약 ${marks.summaries}건의 합이 아니다`;
  }
  return null;
}

function isSummary(execution: WindowExecution, marks: UsageMarkText): boolean {
  return (execution.input ?? "").startsWith(marks.summary);
}

function isStarter(execution: WindowExecution, marks: UsageMarkText): boolean {
  return (execution.input ?? "").startsWith(marks.starter);
}

/** 검사 시작 시각 이후의 실행이다. 같은 시각은 포함한다. 입력 필드는 그대로 둔다. */
export function inCountedWindow<T extends { startedAt: string }>(
  executions: readonly T[],
  countedFrom: string,
): T[] {
  const from = instantOf(countedFrom);
  return executions.filter(
    (execution) => instantOf(execution.startedAt) >= from,
  );
}

/**
 * 검사 시작 이후의 실행을 시나리오 실행과 날 바뀜 요약으로 나눈다.
 *
 * <p>요약은 입력 표지로만 고른다. 대화 없는 실행이라고 시각이 늦다고 요약으로 두지 않는다.
 * 날짜가 하나면 표지 없는 대화 없는 실행도 시나리오에 둔다. 날짜가 둘 이상이면 그 실행은
 * `unmarked` 로 남겨 요약 수를 채우지 않는다.
 */
export function splitUsageWindow<T extends WindowExecution>(
  executions: readonly T[],
  countedFrom: string,
  marks: UsageMarkText,
  zone: string,
): UsageWindowSplit<T> {
  const inWindow = inCountedWindow(executions, countedFrom);
  const dates = new Set(
    inWindow.map((execution) => serviceDate(execution.startedAt, zone)),
  );
  const dayRollSummaries: T[] = [];
  const scenario: T[] = [];
  const unmarked: T[] = [];
  for (const execution of inWindow) {
    if (isSummary(execution, marks)) {
      dayRollSummaries.push(execution);
      continue;
    }
    const detached = execution.conversationId === null;
    if (detached && !isStarter(execution, marks) && dates.size >= 2) {
      unmarked.push(execution);
      continue;
    }
    scenario.push(execution);
  }
  return { scenario, dayRollSummaries, unmarked };
}

/**
 * 이번 달 합계가 세는 실행이다.
 *
 * <p>합계 API 는 서비스 시간대에 그 달에 시작한 실행만 보고, 도는 중인 실행은 빼 둔다.
 * 완료 시각은 보지 않는다. 검사 시작보다 앞선 실행도 그 달이면 포함한다.
 */
export function finishedInMonth<
  T extends { startedAt: string; status: string },
>(executions: readonly T[], month: string, zone: string): T[] {
  return executions.filter(
    (execution) =>
      execution.status !== "RUNNING" &&
      serviceMonth(execution.startedAt, zone) === month,
  );
}
