/** 관리자 사용량 실행 상세가 부르는 요청이다. 응답을 읽고 오류를 보이는 일은 화면이 맡는다. */

/** 관리자 자신의 실행이 속한 실행 트리를 읽는다. 남의 실행이면 404 다. */
export function fetchOwnExecutionTree(executionId: number): Promise<Response> {
  return fetch(`/api/usage/executions/${executionId}/tree`, {
    cache: "no-store",
  });
}

/** 관리자 자신의 실행 하나에서 준비 시간 칸과 모델 왕복을 읽는다. */
export function fetchAdminExecutionResponseTime(
  executionId: number,
): Promise<Response> {
  return fetch(`/api/admin/usage/executions/${executionId}/response-time`, {
    cache: "no-store",
  });
}
