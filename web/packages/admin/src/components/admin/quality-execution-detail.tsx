"use client";

import Link from "next/link";
import { ArrowLeft } from "lucide-react";
import { ExecutionDetail } from "@fos/shared/components/execution/execution-detail.tsx";
import { ExecutionResponseTime } from "./execution-response-time.tsx";
import {
  fetchQualityExecutionResponseTime,
  fetchQualityExecutionTree,
} from "../../lib/quality-api.ts";

/** 실행을 연 탭마다 돌아갈 곳과, 트리의 다른 실행을 여는 주소다. */
const ORIGINS = {
  runs: {
    back: "/admin/quality/runs",
    label: "실행 기록",
    executions: "/admin/quality/executions",
  },
  "deploy-checks": {
    back: "/admin/quality/deploy-checks",
    label: "배포 뒤 확인",
    executions: "/admin/quality/deploy-checks/executions",
  },
} as const;

/** 평가 전용 사용자의 실행 하나다. 뒤로 가기는 실행을 연 탭으로 간다. */
export function QualityExecutionDetail({
  executionId,
  origin,
}: {
  executionId: number;
  origin: keyof typeof ORIGINS;
}) {
  const { back, label, executions } = ORIGINS[origin];
  return (
    <div className="mx-auto w-full max-w-5xl">
      {/* 실행 상세가 제목을 그리므로 공통 틀의 뒤로 가기 줄만 같은 모양으로 둔다. */}
      <Link
        href={back}
        data-slot="page-back"
        className="touch-area mb-1 inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground"
      >
        <ArrowLeft aria-hidden="true" className="size-4 shrink-0" />
        {label}
      </Link>
      <ExecutionDetail
        executionId={executionId}
        fetchTree={fetchQualityExecutionTree}
        notFoundHref={back}
        nodeHref={(id) => `${executions}/${id}`}
        summaryExtra={
          <ExecutionResponseTime
            executionId={executionId}
            fetchResponseTime={fetchQualityExecutionResponseTime}
          />
        }
      />
    </div>
  );
}
