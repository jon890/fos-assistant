/** 관리자 사용량 화면과 작업 과정 패널이 부르는 요청이다. 응답을 읽고 오류를 보이는 일은 화면이 맡는다. */

/** 그 실행에서 시작한 실행 트리를 읽는다. 없는 실행이면 404 를 준다. */
export function fetchExecutionTree(executionId: number): Promise<Response> {
  return fetch(`/api/usage/executions/${executionId}/tree`, {
    cache: "no-store",
  });
}

/** 그 달의 사용량을 고른 묶음별로 합쳐 읽는다. */
export function fetchUsageBreakdown(
  axis: string,
  month: string,
): Promise<Response> {
  return fetch(
    `/api/usage/breakdown?axis=${encodeURIComponent(axis)}&month=${encodeURIComponent(month)}`,
    { cache: "no-store" },
  );
}

/** 응답 시간 묶음을 읽는다. `kind` 와 `before` 를 주면 그 종류의 앞 묶음만 읽는다. */
export function fetchResponseTimes(request: {
  tier: string | null;
  kind?: string;
  before?: number;
}): Promise<Response> {
  const query = new URLSearchParams();
  if (request.tier !== null) query.set("tier", request.tier);
  if (request.kind !== undefined) query.set("kind", request.kind);
  if (request.before !== undefined) query.set("before", String(request.before));
  return fetch(`/api/admin/usage/response-times?${query}`, {
    cache: "no-store",
  });
}

/** 같은 품질 묶음의 평가끼리 응답 시간을 비교하는 줄을 읽는다. */
export function fetchEvalResponseTimes(bundleId: string): Promise<Response> {
  return fetch(
    `/api/admin/quality/eval-bundles/${encodeURIComponent(bundleId)}/response-times`,
    { cache: "no-store" },
  );
}
