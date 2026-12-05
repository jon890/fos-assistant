"use client";

import { ExecutionDetail } from "@fos/shared/components/execution/execution-detail.tsx";
import { fetchQualityExecutionTree } from "../../lib/quality-api.ts";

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
    />
  );
}
