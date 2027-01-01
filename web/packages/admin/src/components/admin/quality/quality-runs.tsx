"use client";

import { useCallback, useEffect, useState } from "react";
import { PageFrame } from "@fos/shared/components/ui/page-frame.tsx";
import {
  ListSkeleton,
  LoadFailure,
} from "@fos/shared/components/ui/page-state.tsx";
import { EvaluationUserPanel } from "../evaluation-user-panel.tsx";
import { QualityEvals } from "../quality-evals.tsx";
import { QualityScenarios } from "./quality-scenarios.tsx";
import {
  fetchEvaluationUser,
  type EvaluationUserStatus,
} from "../../../lib/quality-api.ts";
import { readJson } from "../../../lib/read-json.ts";

/**
 * 품질의 「실행 기록」 탭이다. 평가와 시나리오를 시작하고 지난 실행을 본다.
 *
 * <p>평가 사용자가 없으면 기록 대신 준비 칸만 보인다.
 */
export function QualityRuns({ viewerId }: { viewerId: number }) {
  const [evaluation, setEvaluation] = useState<EvaluationUserStatus | null>(
    null,
  );
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    void readJson<EvaluationUserStatus>(fetchEvaluationUser()).then((next) => {
      if (cancelled) return;
      if (next === null) setFailed(true);
      else setEvaluation(next);
    });
    return () => {
      cancelled = true;
    };
  }, [attempt]);

  const reload = useCallback(() => {
    setFailed(false);
    setAttempt((value) => value + 1);
  }, []);

  return (
    <PageFrame
      title="실행 기록"
      description="평가 묶음과 시나리오를 시작하고, 돌린 기록을 최근 순으로 봐요."
    >
      {failed ? (
        <LoadFailure message="불러오지 못했어요" onRetry={reload} />
      ) : evaluation === null ? (
        <ListSkeleton />
      ) : (
        <div className="space-y-6">
          {evaluation.ready ? null : (
            <EvaluationUserPanel
              key={evaluation.missing.join(",")}
              status={evaluation}
              onPrepared={setEvaluation}
            />
          )}
          {evaluation.missing.includes("USER") ? null : (
            <>
              <QualityEvals viewerId={viewerId} />
              <QualityScenarios ready={evaluation.ready} />
            </>
          )}
        </div>
      )}
    </PageFrame>
  );
}
