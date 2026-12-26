"use client";

import { ExecutionDetail } from "@fos/shared/components/execution/execution-detail.tsx";
import { ExecutionResponseTime } from "./execution-response-time.tsx";
import {
  fetchQualityExecutionResponseTime,
  fetchQualityExecutionTree,
} from "../../lib/quality-api.ts";

/** 트리의 다른 실행을 같은 관리자 상세로 연다. */
function qualityExecutionHref(executionId: number): string {
  return `/admin/quality/executions/${executionId}`;
}

export function QualityExecutionDetail({
  executionId,
}: {
  executionId: number;
}) {
  return (
    <ExecutionDetail
      executionId={executionId}
      fetchTree={fetchQualityExecutionTree}
      notFoundHref="/admin/quality/runs"
      nodeHref={qualityExecutionHref}
      summaryExtra={
        <ExecutionResponseTime
          executionId={executionId}
          fetchResponseTime={fetchQualityExecutionResponseTime}
        />
      }
    />
  );
}
