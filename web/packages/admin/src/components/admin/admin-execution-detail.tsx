"use client";

import { ExecutionDetail } from "@fos/shared/components/execution/execution-detail.tsx";
import { ExecutionResponseTime } from "./execution-response-time.tsx";
import {
  fetchAdminExecutionResponseTime,
  fetchOwnExecutionTree,
} from "../../lib/execution-api.ts";

/** 관리자 사용량에서 여는 자기 실행의 상세다. 요약 아래에 준비 시간과 모델 왕복을 덧붙인다. */
export function AdminExecutionDetail({ executionId }: { executionId: number }) {
  return (
    <ExecutionDetail
      executionId={executionId}
      fetchTree={fetchOwnExecutionTree}
      summaryExtra={
        <ExecutionResponseTime
          executionId={executionId}
          fetchResponseTime={fetchAdminExecutionResponseTime}
        />
      }
    />
  );
}
