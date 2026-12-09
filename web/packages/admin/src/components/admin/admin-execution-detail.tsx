"use client";

import { ExecutionDetail } from "@fos/shared/components/execution/execution-detail.tsx";
import { ExecutionResponseTime } from "./execution-response-time.tsx";
import {
  fetchAdminExecutionResponseTime,
  fetchOwnExecutionTree,
} from "../../lib/execution-api.ts";

/** 관리자 사용량에서 여는 자기 실행의 상세다. 요약 아래에 준비 시간과 모델 왕복을 덧붙인다. */
/** 트리의 다른 실행을 같은 관리자 상세로 연다. */
function usageExecutionHref(executionId: number): string {
  return `/admin/executions/${executionId}`;
}

export function AdminExecutionDetail({ executionId }: { executionId: number }) {
  return (
    <ExecutionDetail
      executionId={executionId}
      fetchTree={fetchOwnExecutionTree}
      nodeHref={usageExecutionHref}
      summaryExtra={
        <ExecutionResponseTime
          executionId={executionId}
          fetchResponseTime={fetchAdminExecutionResponseTime}
        />
      }
    />
  );
}
