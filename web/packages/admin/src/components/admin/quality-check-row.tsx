"use client";

import Link from "next/link";
import { ChevronRight } from "lucide-react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { Button } from "@fos/shared/components/ui/button.tsx";
import { formatElapsed, formatWhen } from "@fos/shared/lib/format.ts";
import { tierModelLine } from "@fos/shared/lib/model-tiers.ts";
import { providerLabel } from "@fos/shared/lib/provider-label.ts";
import {
  FEATURE_LABELS,
  REASON_LABELS,
  type QualityCheck,
  type QualityFeatureResult,
} from "../../lib/quality-api.ts";

const STATUS: Record<
  QualityCheck["status"],
  { label: string; variant: "success" | "destructive" | "info" | "warning" }
> = {
  PASSED: { label: "통과", variant: "success" },
  FAILED: { label: "실패", variant: "destructive" },
  RUNNING: { label: "확인 중", variant: "info" },
};

/** 통과하지 못한 기능이 모두 평가 비서의 Control Plane 연결이 없던 환경 오류인 확인이다. 품질 실패와 다른 색으로 보인다. */
const ENVIRONMENT_ERROR = { label: "환경 오류", variant: "warning" } as const;

/** 규칙 미달과 환경 오류가 섞인 확인이다. 진짜 실패를 가리지 않게 실패 색을 그대로 쓴다. */
const PARTLY_ENVIRONMENT = {
  label: "실패(일부 환경 오류)",
  variant: "destructive",
} as const;

const FEATURE_STATUS: Record<QualityFeatureResult["status"], string> = {
  PASSED: "통과",
  FAILED: "실패",
  TIMED_OUT: "시간 초과",
  SKIPPED: "건너뜀",
};

const FEATURE_TONE: Record<QualityFeatureResult["status"], string> = {
  PASSED: "text-success",
  FAILED: "text-destructive",
  TIMED_OUT: "text-destructive",
  SKIPPED: "text-muted-foreground",
};

// 배포와 관리자 화면의 「확인 시작」 은 같은 경로로 시작하여 PIPELINE 이다. 화면에서 시작 계기를 더 좁혀 추측하지 않는다.
const TRIGGER: Record<QualityCheck["trigger"], string> = {
  PIPELINE: "배포 또는 직접 시작",
  ADMIN: "다시 확인",
};

/** 실제로 돈 모델을 한 줄로 만든다. 모델을 정하지 않은 확인은 비어 있어 null 이다. */
function servedLine(result: QualityFeatureResult): string | null {
  const names = (result.servedModels ?? []).map(
    (served) =>
      tierModelLine(served) ??
      providerLabel(served.provider) ??
      "이름을 알 수 없는 모델",
  );
  return names.length === 0 ? null : [...new Set(names)].join(", ");
}

/** 기능 하나의 결과 줄이다. 실패한 기능은 남겨 둔 평가 대화의 실행 트리로 잇는다. 30일이 지나 비워진 줄은 링크가 없다. */
function FeatureLine({ result }: { result: QualityFeatureResult }) {
  const served = servedLine(result);
  return (
    <li
      data-testid="quality-feature"
      className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1 py-1"
    >
      <span className="min-w-0">
        <span className="font-medium">
          {FEATURE_LABELS[result.feature] ?? result.feature}
        </span>
        <span className={FEATURE_TONE[result.status]}>
          {` · ${FEATURE_STATUS[result.status]}`}
        </span>
        {result.reasonCode ? (
          <span className="block text-muted-foreground">
            {REASON_LABELS[result.reasonCode] ?? result.reasonCode}
          </span>
        ) : null}
        {served ? (
          <span className="block break-all text-muted-foreground">
            {`실제로 돈 모델: ${served}`}
          </span>
        ) : null}
      </span>
      <span className="flex flex-wrap items-baseline gap-2 text-muted-foreground">
        {result.executionIds.map((id) => (
          <Link
            key={id}
            href={`/admin/quality/deploy-checks/executions/${id}`}
            prefetch={false}
            className="underline underline-offset-4"
          >
            {`실행 #${id}`}
          </Link>
        ))}
        <span className="tabular-nums">{formatElapsed(result.elapsedMs)}</span>
      </span>
    </li>
  );
}

/** 확인 한 번의 줄이다. 시각, 계기, 결과, 걸린 시간을 한 줄로 보이고 펼치면 기능별 결과를 보인다. */
export function QualityCheckRow({
  check,
  busy,
  onRetry,
}: {
  check: QualityCheck;
  busy: boolean;
  onRetry(publicId: string): void;
}) {
  const partlyEnvironment = check.results.some(
    (result) => result.reasonCode === "ENVIRONMENT",
  );
  const status =
    check.status !== "FAILED"
      ? STATUS[check.status]
      : check.environmentError
        ? ENVIRONMENT_ERROR
        : partlyEnvironment
          ? PARTLY_ENVIRONMENT
          : STATUS.FAILED;
  return (
    <li
      data-testid="quality-check"
      className="rounded-md border border-border bg-card"
    >
      <details
        className="group"
        open={check.status === "FAILED" ? true : undefined}
      >
        <summary className="flex cursor-pointer list-none flex-wrap items-center gap-x-3 gap-y-1 p-3 text-sm">
          {/* flex 로 바꾸면 기본 펼침 삼각형이 사라져 아이콘으로 열림을 보인다. */}
          <ChevronRight
            aria-hidden="true"
            className="size-4 shrink-0 text-muted-foreground transition-transform group-open:rotate-90"
          />
          <span className="tabular-nums">{formatWhen(check.startedAt)}</span>
          <span className="text-muted-foreground">
            {TRIGGER[check.trigger]}
          </span>
          <Badge variant={status.variant}>{status.label}</Badge>
          <span className="ml-auto tabular-nums text-muted-foreground">
            {check.elapsedMs === null ? "" : formatElapsed(check.elapsedMs)}
          </span>
        </summary>
        <div className="border-t border-border px-3 pb-3 text-sm">
          {check.results.length === 0 ? (
            <p className="py-2 text-muted-foreground">
              아직 끝난 기능이 없어요.
            </p>
          ) : (
            <ul className="divide-y divide-border">
              {check.results.map((result) => (
                <FeatureLine key={result.feature} result={result} />
              ))}
            </ul>
          )}
          {check.status === "RUNNING" ? null : (
            <Button
              size="sm"
              variant="outline"
              className="mt-2"
              disabled={busy}
              onClick={() => onRetry(check.publicId)}
            >
              다시 확인
            </Button>
          )}
        </div>
      </details>
    </li>
  );
}
