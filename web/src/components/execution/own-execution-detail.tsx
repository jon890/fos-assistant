"use client";

import { ExecutionDetail } from "@/components/execution/execution-detail";
import { fetchExecutionTree } from "@/lib/usage-api";

export function OwnExecutionDetail({ executionId }: { executionId: number }) {
  return (
    <ExecutionDetail executionId={executionId} fetchTree={fetchExecutionTree} />
  );
}
