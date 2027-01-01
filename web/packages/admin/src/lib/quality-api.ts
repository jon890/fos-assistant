import type { components } from "@fos/shared/contracts/control-plane";
/** 관리자 「품질」 화면이 주고받는 모양과 서버 라우트 호출이다. 칸의 뜻은 `docs/features/admin/agent-quality/design.md` 의 「관리자 API」 가 갖는다. */

/** 확인 줄의 공개 식별자 형식이다. 서버 라우트가 경로에 넣기 전에 본다. */
export const PUBLIC_ID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** 평가 묶음과 문항의 식별자 형식이다. 주소에서 받은 값을 화면이 쓰기 전에 본다. */
export const EVAL_ID = /^[a-z0-9][a-z0-9-]*$/;

/** 기능 하나의 결과다. 대화와 실행 번호는 실패한 기능에만 30일 동안 있다. */
export type QualityFeatureResult = components["schemas"]["FeatureResultView"];

/**
 * 배포 뒤 확인 한 번이다. 도는 동안 `finishedAt` 과 `elapsedMs` 는 null 이다.
 * `environmentError` 는 통과하지 못한 기능이 모두 평가 비서의 Control Plane 연결이 없던 환경 오류라는 뜻이다. 규칙 미달과 섞이면 거짓이다.
 */
export type QualityCheck = components["schemas"]["DeployCheckView"];

export type QualityCheckPage = components["schemas"]["DeployCheckPage"];

/** 평가 전용 사용자의 준비 상태다. `missing` 이 비었으면 준비됐다. */
export type EvaluationUserStatus = components["schemas"]["EvaluationUserView"];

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
  JUDGE_FAILED: "뜻을 판정하는 모델이 답하지 못했어요",
  INTERRUPTED: "서버가 다시 떠 끊겼어요",
  NO_SEARCH: "웹 검색이 끝나지 않았어요",
  NO_SOURCES: "답에 출처 링크가 없어요",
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
  MODEL_CREDENTIAL_MISSING: "평가 사용자에게 그 구독의 토큰이 없어요",
  MODEL_CREDENTIAL_REJECTED: "구독 토큰이 거절됐거나 만료됐어요",
  MODEL_QUOTA_EXHAUSTED: "모델 사용 한도가 찼어요",
  MODEL_UNAVAILABLE: "정한 모델을 쓸 수 없어요",
  MODEL_MISMATCH: "정한 모델이 아닌 모델로 돈 실행이 있어요",
  IMAGE_QUOTA_EXHAUSTED: "그림 서비스의 사용 한도가 찼어요",
  IMAGE_USES_OTHER_PROVIDER:
    "정한 모델의 구독으로는 그림을 만들 수 없어 보내지 않았어요",
};

/** 평가 사용자 준비에서 빠진 것이다. */
export const MISSING_LABELS: Record<string, string> = {
  USER: "평가 사용자가 없어요",
  PRIMARY_AGENT: "기본 비서가 없어요",
  CAREER_SPECIALIST:
    "커리어 담당 연결이 준비되지 않았어요. 실행 공간 정책과 연결 상태를 확인하고 다시 준비하세요",
  DELEGATE_AGENT: "위임 대상 에이전트가 없어요",
  MEMORY: "미리 넣는 기억이 없어요",
  POLICY_REGISTRATION_REQUIRED:
    "실행 공간과 사진 정책에 평가 profile 등록이 필요해요",
  TOOLS_UNREADABLE: "기본 비서의 도구 목록을 읽지 못했어요",
  WRITE_TOOL_UNBOUND:
    "쓰기 도구 플러그인(커리어)이 기본 비서에 붙지 않았어요. 다시 준비하세요",
  WRITE_TOOL_APPLYING:
    "쓰기 도구 플러그인(커리어)이 반영되기를 기다려요. 몇 분 뒤 다시 확인하세요",
  WRITE_TOOL_RESTART_REQUIRED:
    "쓰기 도구 플러그인(커리어)이 gateway 재시작을 기다려요. 재시작이 감지되면 끝나고, 오래 남으면 연결 반영 확인에서 다시 확인을 누르세요",
  WRITE_TOOL_APPLY_FAILED:
    "쓰기 도구 플러그인(커리어)의 자동 반영이 실패했어요. 연결 반영 확인에서 다시 확인을 누르세요",
  WRITE_TOOL_UNREADABLE:
    "플러그인 카탈로그를 읽지 못해 쓰기 도구 플러그인이 붙었는지 몰라요",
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

/** 평가 전용 사용자의 실행 하나에서 준비 시간 칸과 모델 왕복을 읽는다. */
export function fetchQualityExecutionResponseTime(
  executionId: number,
): Promise<Response> {
  return fetch(`/api/admin/quality/executions/${executionId}/response-time`, {
    cache: "no-store",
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
export type TaskOutcomeWeek = components["schemas"]["TaskOutcomeWeek"];

/** 사 달라고 맡긴 구매 일의 플러그인별 주간 판정이다. 모든 그룹을 합친 값이고 사용자와 본문은 없다. */
export type TaskOutcomeReport = components["schemas"]["TaskOutcomeReportView"];

export function fetchTaskOutcomes(weeks = 8): Promise<Response> {
  return fetch(`/api/admin/quality/task-outcomes?weeks=${weeks}`, {
    cache: "no-store",
  });
}

/**
 * 한 주(서비스 시간대 월요일 시작)에 시작한 실행 가운데 화면 도구를 쓴 실행의 값이다.
 * `undecided` 는 이름을 모르는 중계 호출 때문에 판정하지 못한 실행 수이고 `runs` 에 들지 않는다. `rate` 는 `runs` 가 0 이면 null 이다.
 */
export type BrowserGuideWeek = components["schemas"]["BrowserGuideWeek"];

/** 브라우저 공통 요령을 먼저 읽은 비율이다. 모든 그룹을 합친 값이고 실행이 없는 주도 최근 주부터 든다. */
export type BrowserGuideReport =
  components["schemas"]["BrowserGuideReportView"];

export function fetchBrowserGuide(weeks = 8): Promise<Response> {
  return fetch(`/api/admin/quality/browser-guide?weeks=${weeks}`, {
    cache: "no-store",
  });
}

/** 서버가 플러그인 도구와 화면 도구의 호출을 거절한 횟수다. 이유와 도구 모두 많은 것부터 온다. 모든 그룹을 합친 값이고 사용자와 인자는 없다. */
export type ToolDenialReport = components["schemas"]["ToolDenialReportView"];

type ToolDenialReason = components["schemas"]["ToolDenialReason"];

/** 거절한 이유의 쉬운 말이다. 계약에 이유가 늘면 여기에 글을 더할 때까지 타입 검사가 실패한다. */
const TOOL_DENIAL_LABELS: Record<ToolDenialReason, string> = {
  POLICY_UNAVAILABLE: "플러그인의 도구 규칙을 읽지 못했어요",
  NOT_READY: "플러그인 연결이 준비되지 않았어요",
  UNDECLARED: "플러그인이 쓴다고 알리지 않은 도구예요",
  RISK_NOT_OPEN: "돈이 나가는 도구라 비서가 바로 쓸 수 없어요",
  ATTENDED_ONLY: "사람이 연 대화에서만 쓸 수 있는 도구예요",
  ARGS_TOO_LARGE: "도구에 넘긴 내용이 너무 길어요",
  FORMULA_REFUSED: "표에 넣을 값에 수식이 있어 막았어요",
  READ_ONLY_RUN: "살펴보기나 예약 작업처럼 읽기만 하는 실행이라 막았어요",
};

/** 이유 하나의 글이다. 화면보다 서버가 먼저 이유를 늘려 모르는 값이 와도 코드를 함께 보인다. */
export function toolDenialLabel(reason: string): string {
  return Object.hasOwn(TOOL_DENIAL_LABELS, reason)
    ? TOOL_DENIAL_LABELS[reason as ToolDenialReason]
    : `아직 설명이 없는 이유예요 (${reason})`;
}

/**
 * 화면 도구를 거절한 까닭 코드의 쉬운 말이다. 코드는 `:` 로 나눈 앞부분부터 갈래를 가리키므로 가장 긴 앞부분의 글을 쓴다.
 * 코드는 서버 안전 경계가 바뀌면 늘거나 줄어 계약이 목록을 갖지 않는다.
 */
const BROWSER_DENIAL_LABELS: Record<string, string> = {
  payment_screen: "결제 화면이라 누르거나 조작하지 않았어요",
  identity_screen: "본인 인증 화면이라 사람에게 넘겨야 해요",
  observation: "읽은 뒤 화면이 바뀌어 누르지 않았어요",
  click_observation: "읽은 뒤 누를 대상이 바뀌어 누르지 않았어요",
  // 아래 넷은 화면이 바뀐 것이 아니라 읽지 않고 조작한 것이다
  "observation:observation": "먼저 읽지 않은 화면이라 누르지 않았어요",
  "observation:unread_ref": "먼저 읽지 않은 요소라 누르지 않았어요",
  "click_observation:observation": "먼저 읽지 않은 화면이라 누르지 않았어요",
  "click_observation:unread_ref": "먼저 읽지 않은 요소라 누르지 않았어요",
  "money_press:transfer": "송금하는 단추라 사람에게 넘겨야 해요",
  "money_press:payment": "돈이 나갈 수 있는 단추라 누르지 않았어요",
  "money_press:submission": "결제로 이어지는 제출 단추라 누르지 않았어요",
  "money_press:blocked_handoff":
    "구매 단추를 막은 화면을 그대로 넘기려 해 거절했어요",
  "money_recheck:purchase_button:may_charge":
    "누르면 바로 결제될 수 있다고 판단했어요",
  "money_recheck:purchase_button:unsure":
    "눌러도 되는 단추인지 판단하지 못했어요",
  "money_recheck:purchase_button:repeated":
    "이미 막은 단추를 다시 누르려 했어요",
  "money_recheck:purchase_button:page_changed":
    "판단하는 사이에 화면이 바뀌어 누르지 않았어요",
};

/** 화면 도구를 거절한 코드 하나의 글이다. 화면은 코드를 늘 함께 보이므로 모르는 코드의 글에는 코드를 넣지 않는다. */
export function browserDenialLabel(code: string): string {
  const parts = code.split(":");
  for (let length = parts.length; length > 0; length -= 1) {
    const prefix = parts.slice(0, length).join(":");
    if (Object.hasOwn(BROWSER_DENIAL_LABELS, prefix))
      return BROWSER_DENIAL_LABELS[prefix];
  }
  return "아직 설명이 없는 이유예요";
}

export function fetchToolDenials(days = 30): Promise<Response> {
  return fetch(`/api/admin/quality/tool-denials?days=${days}`, {
    cache: "no-store",
  });
}

/** 평가 묶음 하나다. 「지금 돌리기」 가 고를 목록이다. */
export type EvalBundle = components["schemas"]["EvalBundleView"];

/**
 * 평가 한 번의 묶음 결과다. 끝나기 전이면 `status` 가 null 이다.
 * `PENDING_COMPARE` 는 규칙 기준을 넘고 사람 비교만 남은 답변 품질 묶음, `EXTERNAL` 은 옛 채점기를 지우기 전에 끝난 줄의 밖에서 채점한 묶음이다.
 */
export type EvalBundleResult = components["schemas"]["BundleView"];

/** 평가 문항 하나의 결과다. 대화와 실행 번호는 실패한 문항과 사람 비교 문항(`keep`)에만 30일 동안 있다. */
export type EvalItem = components["schemas"]["ItemView"];

/** 평가 한 번이다. 도는 동안 `finishedAt` 과 `elapsedMs` 는 null 이다. `bundles` 는 고른 묶음이고 끝나야 결과가 찬다. */
export type QualityEval = components["schemas"]["EvalView"];

export type QualityEvalPage = components["schemas"]["EvalPage"];

/** 남겨 둔 평가 대화의 메시지 하나다. */
export type EvalMessage = components["schemas"]["EvalMessageView"];

export const EVAL_ITEM_STATUS_LABELS: Record<EvalItem["status"], string> = {
  RUNNING: "도는 중",
  PASSED: "통과",
  FAILED: "실패",
  TIMED_OUT: "시간 초과",
  SKIPPED: "건너뜀",
};

/** 평가 문항의 까닭이다. 배포 뒤 확인과 같은 코드는 {@link REASON_LABELS} 를 쓴다. */
const EVAL_REASON_LABELS: Record<string, string> = {
  TIMED_OUT: "문항 상한 시간을 넘겼어요",
  RULES: "규칙에 미달했어요",
  CARD_FAILED: "승인 카드를 처리하지 못했어요",
  ACTION_FAILED: "화면 단추를 누르지 못했어요",
  NO_ANSWER: "답이 없었어요",
  NOT_RUN: "평가가 멈춰 돌지 못했어요",
};

/** 평가 문항의 까닭 코드 하나의 글이다. 모르는 코드는 그대로 보인다. */
export function evalReasonLabel(code: string): string {
  return EVAL_REASON_LABELS[code] ?? REASON_LABELS[code] ?? code;
}

/** 고른 기간의 평가를 모아 센 값이다. 시간, 토큰, 비용에는 채점 모델이 쓴 것이 빠져 있다. */
export type EvalOverview = components["schemas"]["EvalOverview"];

/** 묶음의 문항 하나와 90일 안의 마지막 결과다. */
export type EvalQuestionRow = components["schemas"]["EvalQuestionRow"];

/** 집계가 셀 결과다. `OPERATIONS` 는 서버가 돌린 평가만, `ALL` 은 개발자가 올린 로컬 결과도 함께다. */
export type EvalOverviewSource = components["schemas"]["EvalOverviewSource"];

export function fetchEvalOverview(
  days: number,
  source: EvalOverviewSource = "OPERATIONS",
): Promise<Response> {
  return fetch(
    `/api/admin/quality/evals/overview?days=${days}&source=${source}`,
    { cache: "no-store" },
  );
}

export function fetchEvalQuestions(bundleId: string): Promise<Response> {
  return fetch(
    `/api/admin/quality/eval-bundles/${encodeURIComponent(bundleId)}/questions`,
    { cache: "no-store" },
  );
}

export function fetchEvalBundles(): Promise<Response> {
  return fetch("/api/admin/quality/eval-bundles", { cache: "no-store" });
}

export function fetchQualityEvals(cursor?: string): Promise<Response> {
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : "";
  return fetch(`/api/admin/quality/evals${query}`, { cache: "no-store" });
}

/** 평가 하나다. 없거나 다른 그룹의 평가면 404 다. */
export function fetchQualityEval(publicId: string): Promise<Response> {
  return fetch(`/api/admin/quality/evals/${publicId}`, { cache: "no-store" });
}

/** 평가 하나의 문항마다 같은 문항을 같은 모델로 돌린 바로 앞 결과다. */
export type EvalComparison = components["schemas"]["EvalComparison"];

export function fetchEvalComparison(publicId: string): Promise<Response> {
  return fetch(`/api/admin/quality/evals/${publicId}/comparison`, {
    cache: "no-store",
  });
}

/** 문항 하나의 글과 90일 안의 결과다. 묶음 파일에 없는 옛 문항이면 `text` 가 null 이다. */
export type EvalQuestionDetail = components["schemas"]["EvalQuestionDetail"];

export function fetchEvalQuestion(
  bundleId: string,
  questionId: string,
): Promise<Response> {
  return fetch(
    `/api/admin/quality/eval-bundles/${encodeURIComponent(bundleId)}/questions/${encodeURIComponent(questionId)}`,
    { cache: "no-store" },
  );
}

/** 문항 하나의 화면 주소다. `runPublicId` 를 주면 그 평가의 결과를, 같은 문항을 여러 번 돌린 평가면 `attempt` 회차를 펼쳐 보인다. */
export function evalQuestionHref(
  bundleId: string,
  questionId: string,
  runPublicId?: string,
  attempt = 1,
): string {
  const path = `/admin/quality/questions/${encodeURIComponent(bundleId)}/${encodeURIComponent(questionId)}`;
  if (!runPublicId) return path;
  return `${path}?run=${runPublicId}${attempt > 1 ? `&attempt=${attempt}` : ""}`;
}

/** 평가를 시작한다. `bundles` 가 비면 전체, `tier` 가 null 이면 평가 사용자에게 걸리는 기본 단계다. */
export function startQualityEval(
  bundles: string[],
  tier: string | null,
  requestId: string,
  expectedAdminId: number,
): Promise<Response> {
  return fetch("/api/admin/quality/evals", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(
      tier
        ? { bundles, tier, requestId, expectedAdminId }
        : { bundles, requestId, expectedAdminId },
    ),
  });
}

/** 시작 번호로 이 관리자가 접수한 평가를 조회한다. 실행하지 않는다. */
export function fetchEvalStartReceipt(requestId: string): Promise<Response> {
  return fetch(`/api/admin/quality/eval-start-receipts/${requestId}`, {
    cache: "no-store",
  });
}

/** 평가 전용 사용자의 대화 메시지다. 다른 사용자의 대화면 404 다. */
export function fetchEvalConversation(publicId: string): Promise<Response> {
  return fetch(`/api/admin/quality/conversations/${publicId}/messages`, {
    cache: "no-store",
  });
}

/** 관리자가 고를 시나리오 하나다. `stable` 은 하루 한 번 자동 실행의 대상인가이고, 아니면 관리자가 골라야만 돈다. */
export type ScenarioDefinition =
  components["schemas"]["ScenarioDefinitionView"];

/** 시나리오 단계 하나의 상태다. `FAILED` 만 제품이 기대와 다르게 동작한 것이고 `ERROR` 와 `INTERRUPTED` 는 아니다. */
export type ScenarioStepStatus = components["schemas"]["StepView"]["status"];

/** 단계 하나다. `expected` 와 `observed` 는 비교한 값의 짧은 요약이고 질문과 답 본문은 없다. 대화를 지웠으면 `conversationPublicId` 는 null 이다. */
export type ScenarioStep = components["schemas"]["StepView"];

/** 시나리오 실행 한 번이다. `interrupted` 는 재기동이나 실행 마감으로 끊긴 단계가 있다는 뜻이고 제품 실패와 나눠 본다. */
export type ScenarioRun = components["schemas"]["ScenarioRunView"];

/** 옛 실행의 추정값은 숨기고 수집한 호출의 범위를 함께 보여 준다. */
export function modelCallLabel(run: QualityEval | ScenarioRun): string {
  if (run.modelCallsComplete == null || run.modelCallCount == null)
    return "모델 호출 집계 전";
  if (run.status === "RUNNING") return "모델 호출 집계 중";
  const count = `모델 호출 ${run.modelCallCount}회`;
  return run.modelCallsComplete ? count : `${count} 확인 · 집계 미완료`;
}

export type ScenarioRunPage = components["schemas"]["ScenarioPage"];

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

/** 배포 뒤 확인이 돌 범주와 단계다. `unreadable` 이면 저장된 값이 깨져 확인이 실패한다. */
export type CheckModel = components["schemas"]["CheckModelView"];

export function fetchCheckModel(): Promise<Response> {
  return fetch("/api/admin/quality/check-model", { cache: "no-store" });
}

export function chooseCheckModel(
  category: string,
  tier: string,
): Promise<Response> {
  return fetch("/api/admin/quality/check-model", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ category, tier }),
  });
}

export function clearCheckModel(): Promise<Response> {
  return fetch("/api/admin/quality/check-model", { method: "DELETE" });
}
