"use client";

import { ExecutionDetail } from "@fos/shared/components/execution/execution-detail.tsx";
import { ExecutionResponseTime } from "./execution-response-time.tsx";
import {
  fetchQualityExecutionResponseTime,
  fetchQualityExecutionTree,
} from "../../lib/quality-api.ts";

export function QualityExecutionDetail({
  executionId,
}: {
  executionId: number;
}) {
  return (
    <ExecutionDetail
      executionId={executionId}
      fetchTree={fetchQualityExecutionTree}
      notFoundHref="/admin/quality"
      summaryExtra={
        <ExecutionResponseTime
          executionId={executionId}
          fetchResponseTime={fetchQualityExecutionResponseTime}
        />
      }
    />
  );
}
