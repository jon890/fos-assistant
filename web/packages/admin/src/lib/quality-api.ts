/** 관리자 「품질」 화면이 주고받는 모양과 서버 라우트 호출이다. 칸의 뜻은 `docs/features/admin/agent-quality/design.md` 의 「관리자 API」 가 갖는다. */

/** 확인 줄의 공개 식별자 형식이다. 서버 라우트가 경로에 넣기 전에 본다. */
export const PUBLIC_ID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** 기능 하나의 결과다. 대화와 실행 번호는 실패한 기능에만 30일 동안 있다. */
export type QualityFeatureResult = {
  feature: string;
  status: "PASSED" | "FAILED" | "TIMED_OUT";
  reasonCode: string | null;
  elapsedMs: number;
  conversationPublicId: string | null;
  executionIds: number[];
};

/**
 * 배포 뒤 확인 한 번이다. 도는 동안 `finishedAt` 과 `elapsedMs` 는 null 이다.
 * `environmentError` 는 통과하지 못한 기능이 모두 평가 비서의 Control Plane 연결이 없던 환경 오류라는 뜻이다. 규칙 미달과 섞이면 거짓이다.
 */
export type QualityCheck = {
  publicId: string;
  trigger: "PIPELINE" | "ADMIN";
  status: "RUNNING" | "PASSED" | "FAILED";
  startedAt: string;
  finishedAt: string | null;
  elapsedMs: number | null;
  itemCount: number;
  modelCallCount: number;
  results: QualityFeatureResult[];
  environmentError: boolean;
};

export type QualityCheckPage = {
  items: QualityCheck[];
  nextCursor: string | null;
};

/** 평가 전용 사용자의 준비 상태다. `missing` 이 비었으면 준비됐다. */
export type EvaluationUserStatus = {
  ready: boolean;
  hermesProfile: string | null;
  missing: string[];
};

/** 기능 이름이다. 알림 본문(`DeployCheckRuns.featureLabel`)과 같은 이름을 쓴다. */
export const FEATURE_LABELS: Record<string, string> = {
  SEARCH: "검색과 출처",
  DELEGATION: "위임",
  FILE_PUT: "내 파일 넣기",
  IMAGE: "그림 만들기",
  MEMORY_READ: "기억 읽기",
  TASK_FIRE: "예약 작업 발화",
  PHOTO_INSPECT: "원본 사진 조회",
  TOOL_DISCOVERY: "도구 찾기",
};

/** 통과하지 못한 까닭이다. 모르는 코드는 코드를 그대로 보인다. 관리자 화면이라 내부 코드를 보여도 된다. */
export const REASON_LABELS: Record<string, string> = {
  TIMED_OUT: "기능 마감(10분)을 넘겼어요",
  HERMES_TIMEOUT: "Hermes 를 기다리다 시간이 다 됐어요",
  RUN_FAILED: "실행이 실패했어요",
  APPROVAL_REQUESTED: "승인 카드가 떴어요",
  BUSY: "실행 한도나 대화 잠금에 걸렸어요",
  INTERRUPTED: "서버가 다시 떠 끊겼어요",
  NO_SEARCH: "웹 검색이 끝나지 않았어요",
  NO_SOURCES: "답 끝 출처에 링크가 없어요",
  NO_CHILD: "위임 실행이 없어요",
  CHILD_FAILED: "위임 실행이 실패했어요",
  NOT_DELIVERED: "위임 결과가 대화에 전해지지 않았어요",
  NO_VAULT_ROW: "파일 공간에 파일이 생기지 않았어요",
  NO_IMAGE: "답에 그림이 붙지 않았어요",
  FACT_MISSING: "미리 넣은 기억이 답에 없어요",
  TASK_NOT_SUCCEEDED: "예약 작업 발화가 성공하지 못했어요",
  NO_INSPECT: "원본 사진 조회 도구가 끝나지 않았어요",
  MARKER_MISSING: "사진의 글자가 답에 없어요",
  NO_TOOL:
    "도구 이름을 적지 않은 질문에서 Control Plane 도구를 찾아 부르지 않았어요",
  ENVIRONMENT:
    "평가 비서의 Control Plane 연결이 없었어요. 연결 문제(배포 직후라면 Control Plane 회귀일 수 있음)부터 보세요",
};

/** 평가 사용자 준비에서 빠진 것이다. */
export const MISSING_LABELS: Record<string, string> = {
  USER: "평가 사용자가 없어요",
  PRIMARY_AGENT: "기본 비서가 없어요",
  DELEGATE_AGENT: "위임 대상 에이전트가 없어요",
  MEMORY: "미리 넣는 기억이 없어요",
  POLICY_REGISTRATION_REQUIRED:
    "실행 공간과 사진 정책에 평가 profile 등록이 필요해요",
  TOOLS_UNREADABLE: "기본 비서의 도구 목록을 읽지 못했어요",
};

export function fetchQualityChecks(cursor?: string): Promise<Response> {
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
  return fetch(`/api/admin/quality/checks${query}`, { cache: "no-store" });
}

export function startQualityCheck(): Promise<Response> {
  return fetch("/api/admin/quality/checks", { method: "POST" });
}

export function retryQualityCheck(publicId: string): Promise<Response> {
  return fetch(`/api/admin/quality/checks/${publicId}/retry`, {
    method: "POST",
  });
}

export function fetchEvaluationUser(): Promise<Response> {
  return fetch("/api/admin/quality/evaluation-user", { cache: "no-store" });
}

/** `hermesProfile` 은 운영이 실행 공간과 첨부 정책에 등록한 profile 이름이다. 이미 준비된 사용자가 있으면 서버가 무시한다. */
export function prepareEvaluationUser(
  hermesProfile: string,
): Promise<Response> {
  return fetch("/api/admin/quality/evaluation-user", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ hermesProfile: hermesProfile.trim() }),
  });
}

/** 평가 전용 사용자의 실행 트리다. 다른 사용자의 실행이면 404 다. */
export function fetchQualityExecutionTree(
  executionId: number,
): Promise<Response> {
  return fetch(`/api/admin/quality/executions/${executionId}/tree`, {
    cache: "no-store",
  });
}

/** 한 주(서비스 시간대 월요일 시작)에 끝난 구매 일의 값이다. 비율은 그만둠과 판정하지 못한 일을 뺀 분모가 0 이면 null 이다. */
export type TaskOutcomeWeek = {
  weekStart: string;
  tasks: number;
  oneShot: number;
  retried: number;
  handedOff: number;
  failed: number;
  abandoned: number;
  undecided: number;
  oneShotRate: number | null;
  tokensPerTask: number | null;
  playbookVersions?: string[];
  playbookChangeDates?: string[];
};

/** 사 달라고 맡긴 구매 일의 플러그인별 주간 판정이다. 모든 그룹을 합친 값이고 사용자와 본문은 없다. */
export type TaskOutcomeReport = {
  weeks: number;
  connectors: {
    connector: string;
    title: string;
    version: number;
    pending: number;
    weeks: TaskOutcomeWeek[];
  }[];
};

export function fetchTaskOutcomes(weeks = 8): Promise<Response> {
  return fetch(`/api/admin/quality/task-outcomes?weeks=${weeks}`, {
    cache: "no-store",
  });
}

/**
 * 한 주(서비스 시간대 월요일 시작)에 시작한 실행 가운데 화면 도구를 쓴 실행의 값이다.
 * `undecided` 는 이름을 모르는 중계 호출 때문에 판정하지 못한 실행 수이고 `runs` 에 들지 않는다. `rate` 는 `runs` 가 0 이면 null 이다.
 */
export type BrowserGuideWeek = {
  weekStart: string;
  runs: number;
  readFirst: number;
  undecided: number;
  rate: number | null;
  guideChangeDates: string[];
};

/** 브라우저 공통 요령을 먼저 읽은 비율이다. 모든 그룹을 합친 값이고 실행이 없는 주도 최근 주부터 든다. */
export type BrowserGuideReport = {
  weeks: BrowserGuideWeek[];
};

export function fetchBrowserGuide(weeks = 8): Promise<Response> {
  return fetch(`/api/admin/quality/browser-guide?weeks=${weeks}`, {
    cache: "no-store",
  });
}

/** 평가 묶음 하나다. 「지금 돌리기」 가 고를 목록이다. */
export type EvalBundle = {
  id: string;
  title: string;
  questionCount: number;
  timeoutMinutes: number;
};

/**
 * 평가 한 번의 묶음 결과다. 끝나기 전이면 `status` 가 null 이다.
 * `PENDING_COMPARE` 는 규칙 기준을 넘고 사람 비교만 남은 답변 품질 묶음, `EXTERNAL` 은 옛 채점기를 지우기 전에 끝난 줄의 밖에서 채점한 묶음이다.
 */
export type EvalBundleResult = {
  id: string;
  status: "PASSED" | "FAILED" | "PENDING_COMPARE" | "EXTERNAL" | null;
  passed: number;
  ran: number;
  skipped: number;
  errors: number;
  answer: { reasons: string[] } | null;
};

/** 평가 문항 하나의 결과다. 대화와 실행 번호는 실패한 문항과 사람 비교 문항(`keep`)에만 30일 동안 있다. */
export type EvalItem = {
  bundle: string;
  question: string;
  status: "RUNNING" | "PASSED" | "FAILED" | "TIMED_OUT" | "SKIPPED";
  reasonCode: string | null;
  failures: string[];
  elapsedMs: number;
  conversationPublicId: string | null;
  executionIds: number[];
  keep: boolean;
};

/** 평가 한 번이다. 도는 동안 `finishedAt` 과 `elapsedMs` 는 null 이다. `bundles` 는 고른 묶음이고 끝나야 결과가 찬다. */
export type QualityEval = {
  publicId: string;
  trigger: "ADMIN" | "SCHEDULED";
  status: "RUNNING" | "PASSED" | "FAILED";
  tier: string | null;
  startedAt: string;
  finishedAt: string | null;
  elapsedMs: number | null;
  itemCount: number;
  modelCallCount?: number;
  modelCallsComplete?: boolean | null;
  cleaned: boolean;
  bundles: EvalBundleResult[];
  items: EvalItem[];
  environmentError: boolean;
};

export type QualityEvalPage = {
  items: QualityEval[];
  nextCursor: string | null;
};

/** 남겨 둔 평가 대화의 메시지 하나다. */
export type EvalMessage = {
  role: string;
  content: string | null;
  executionId: number | null;
  createdAt: string;
};

/** 평가 문항의 까닭이다. 배포 뒤 확인과 같은 코드는 {@link REASON_LABELS} 를 쓴다. */
export const EVAL_REASON_LABELS: Record<string, string> = {
  TIMED_OUT: "문항 상한 시간을 넘겼어요",
  RULES: "규칙에 미달했어요",
  CARD_FAILED: "승인 카드를 처리하지 못했어요",
  NO_ANSWER: "답이 없었어요",
  NOT_RUN: "평가가 멈춰 돌지 못했어요",
};

export function fetchEvalBundles(): Promise<Response> {
  return fetch("/api/admin/quality/eval-bundles", { cache: "no-store" });
}

export function fetchQualityEvals(cursor?: string): Promise<Response> {
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
  return fetch(`/api/admin/quality/evals${query}`, { cache: "no-store" });
}

/** 평가를 시작한다. `bundles` 가 비면 전체, `tier` 가 null 이면 평가 사용자에게 걸리는 기본 단계다. */
export function startQualityEval(
  bundles: string[],
  tier: string | null,
): Promise<Response> {
  return fetch("/api/admin/quality/evals", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(tier ? { bundles, tier } : { bundles }),
  });
}

/** 평가 전용 사용자의 대화 메시지다. 다른 사용자의 대화면 404 다. */
export function fetchEvalConversation(publicId: string): Promise<Response> {
  return fetch(`/api/admin/quality/conversations/${publicId}/messages`, {
    cache: "no-store",
  });
}

/** 관리자가 고를 시나리오 하나다. `stable` 은 하루 한 번 자동 실행의 대상인가이고, 아니면 관리자가 골라야만 돈다. */
export type ScenarioDefinition = {
  id: string;
  title: string;
  version: number;
  stepCount: number;
  stable: boolean;
};

/** 시나리오 단계 하나의 상태다. `FAILED` 만 제품이 기대와 다르게 동작한 것이고 `ERROR` 와 `INTERRUPTED` 는 아니다. */
export type ScenarioStepStatus =
  | "NOT_RUN"
  | "RUNNING"
  | "PASSED"
  | "FAILED"
  | "TIMED_OUT"
  | "ERROR"
  | "INTERRUPTED";

/** 단계 하나다. `expected` 와 `observed` 는 비교한 값의 짧은 요약이고 질문과 답 본문은 없다. 대화를 지웠으면 `conversationPublicId` 는 null 이다. */
export type ScenarioStep = {
  id: string;
  action: "send" | "press" | "brief" | "task";
  status: ScenarioStepStatus;
  reason: string | null;
  expected: string[];
  observed: string[];
  startedAt: string | null;
  finishedAt: string | null;
  conversationPublicId: string | null;
};

/** 시나리오 실행 한 번이다. `interrupted` 는 재기동이나 실행 마감으로 끊긴 단계가 있다는 뜻이고 제품 실패와 나눠 본다. */
export type ScenarioRun = {
  publicId: string;
  scenarioId: string;
  version: number;
  title: string;
  trigger: "ADMIN" | "SCHEDULED";
  status: "RUNNING" | "PASSED" | "FAILED";
  startedAt: string;
  finishedAt: string | null;
  elapsedMs: number | null;
  modelCallCount?: number;
  modelCallsComplete?: boolean | null;
  interrupted: boolean;
  steps: ScenarioStep[];
};

/** 옛 실행의 추정값은 숨기고 수집한 호출의 범위를 함께 보여 준다. */
export function modelCallLabel(run: QualityEval | ScenarioRun): string {
  if (run.modelCallsComplete == null || run.modelCallCount == null)
    return "모델 호출 집계 전";
  if (run.status === "RUNNING") return "모델 호출 집계 중";
  const count = `모델 호출 ${run.modelCallCount}회`;
  return run.modelCallsComplete ? count : `${count} 확인 · 집계 미완료`;
}

export type ScenarioRunPage = {
  items: ScenarioRun[];
  nextCursor: string | null;
};

export function fetchScenarios(): Promise<Response> {
  return fetch("/api/admin/quality/scenarios", { cache: "no-store" });
}

export function fetchScenarioRuns(cursor?: string): Promise<Response> {
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
  return fetch(`/api/admin/quality/scenario-runs${query}`, {
    cache: "no-store",
  });
}

/** 시나리오 하나를 시작한다. 새로 시작하면 202, 이미 도는 같은 시나리오면 200 과 그 실행이다. */
export function startScenarioRun(scenario: string): Promise<Response> {
  return fetch("/api/admin/quality/scenario-runs", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ scenario }),
  });
}
