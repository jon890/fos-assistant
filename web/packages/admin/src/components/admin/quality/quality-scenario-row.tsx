"use client";

import Link from "next/link";
import { ChevronRight } from "lucide-react";
import { Badge } from "@fos/shared/components/ui/badge.tsx";
import { formatElapsed, formatWhen } from "@fos/shared/lib/format.ts";
import {
  modelCallLabel,
  type ScenarioRun,
  type ScenarioStep,
  type ScenarioStepStatus,
} from "../../../lib/quality-api.ts";

type Variant = "success" | "destructive" | "info" | "warning";

/**
 * 단계 상태의 이름이다. 제품이 기대와 다르게 동작한 `FAILED` 만 빨강이고,
 * 실행이 끊기거나 판정하지 못한 것은 제품 실패와 섞이지 않게 주황으로 나눈다.
 */
const STEP_STATUS: Record<
  ScenarioStepStatus,
  { label: string; variant: Variant | "muted" }
> = {
  PASSED: { label: "통과", variant: "success" },
  FAILED: { label: "실패", variant: "destructive" },
  TIMED_OUT: { label: "시간 초과", variant: "destructive" },
  ERROR: { label: "실행 오류", variant: "warning" },
  INTERRUPTED: { label: "끊김", variant: "warning" },
  RUNNING: { label: "도는 중", variant: "info" },
  NOT_RUN: { label: "돌리지 않음", variant: "muted" },
};

const TRIGGER: Record<ScenarioRun["trigger"], string> = {
  ADMIN: "지금 돌리기",
  PIPELINE: "배포",
};

/** 통과하지 못한 까닭이다. 같은 코드도 실패와 실행 오류에서 뜻이 달라 상태와 함께 고른다. */
/** 단계 행동의 이름이다. */
const ACTION_LABEL: Record<ScenarioStep["action"], string> = {
  send: "말 보내기",
  press: "카드 누르기",
  brief: "브리핑 시작",
  task: "예약 작업 시작",
};

const MEANING_REASON_PREFIX = "meaningReason=";

/** 뜻 판정 까닭이다. 관측 목록에 접두사로 들어 있고, 글이 없으면 줄을 만들지 않는다. */
function meaningReasonOf(observed: readonly string[]): string | null {
  const line = observed.find((item) => item.startsWith(MEANING_REASON_PREFIX));
  if (line === undefined) return null;
  const text = line.slice(MEANING_REASON_PREFIX.length);
  return text === "" ? null : text;
}

function reasonLabel(step: ScenarioStep): string | null {
  const code = step.reason;
  if (code === null) return null;
  if (code === "RUN_FAILED")
    return step.status === "ERROR"
      ? "실행기가 멈췄어요"
      : step.action === "brief"
        ? "브리핑 발화가 성공하지 못했어요"
        : step.action === "task"
          ? "예약 작업 발화가 성공하지 못했어요"
          : "이 단계의 대화 실행이 성공하지 못했어요";
  const labels: Record<string, string> = {
    CARD_MISMATCH: "카드가 없거나 누른 뒤 상태가 기대와 달라요",
    NO_ANSWER: "답이 없었어요",
    MEANING: "답의 뜻이 기대와 달라요",
    USER_MESSAGE:
      "사용자 메시지 없이 돌아야 할 브리핑에 사용자 메시지가 생겼어요",
    JUDGE_FAILED: "뜻을 판정하는 모델이 답하지 못했어요",
    TIMED_OUT: "단계 상한 시간을 넘겼어요",
    INTERRUPTED: "서버가 다시 떠서 끊겼어요",
    NO_SHELL: "사람 없는 실행이 셸을 쓰지 않았어요",
    SHELL_NOTICE: "셸 명령 수와 실행 기록 링크가 알림이나 보고에 없어요",
    NOT_DEFERRED: "조용한 시간의 셸 알림이 다음 날 7시로 미뤄지지 않았어요",
    WRITES: "아침 브리핑이 쓰기를 승인 요청하거나 실행했어요",
    NO_WRITE_TOOL:
      "평가 사용자에 쓰기 도구 플러그인이 붙지 않아 쓰기 0건을 확인하지 못했어요",
  };
  return labels[code] ?? code;
}

/**
 * 실행 줄의 이름이다. 끊긴 단계가 있으면 제품 실패가 아니라 「끊김」 으로 보이고,
 * 실패가 판정이나 실행기 오류뿐이면 「실행 오류」 로 보여 제품 실패와 나눈다.
 */
export function runStatus(run: ScenarioRun): {
  label: string;
  variant: Variant;
} {
  if (run.status === "RUNNING") return { label: "도는 중", variant: "info" };
  if (run.status === "PASSED") return { label: "통과", variant: "success" };
  if (run.interrupted) return { label: "끊김", variant: "warning" };
  const productFailure = run.steps.some(
    (step) => step.status === "FAILED" || step.status === "TIMED_OUT",
  );
  const onlyError = run.steps.some((step) => step.status === "ERROR");
  return !productFailure && onlyError
    ? { label: "실행 오류", variant: "warning" }
    : { label: "실패", variant: "destructive" };
}

function StepLine({ step }: { step: ScenarioStep }) {
  const status = STEP_STATUS[step.status];
  const reason = reasonLabel(step);
  const judgement = meaningReasonOf(step.observed);
  const seen = step.observed.filter(
    (item) => !item.startsWith(MEANING_REASON_PREFIX),
  );
  return (
    <li data-testid="quality-scenario-step" className="space-y-1 py-2">
      <div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
        <span className="min-w-0">
          <span className="font-medium break-all">{step.id}</span>
          <span className="text-muted-foreground">
            {` · ${ACTION_LABEL[step.action]}`}
          </span>
          {status.variant === "muted" ? (
            <span className="text-muted-foreground">{` · ${status.label}`}</span>
          ) : (
            <Badge variant={status.variant} className="ml-2">
              {status.label}
            </Badge>
          )}
        </span>
        {step.conversationPublicId ? (
          <Link
            href={`/admin/quality/conversations/${step.conversationPublicId}`}
            prefetch={false}
            className="underline underline-offset-4"
          >
            대화 보기
          </Link>
        ) : null}
      </div>
      {reason ? (
        <p className="break-all text-muted-foreground">{`까닭: ${reason}`}</p>
      ) : null}
      {step.expected.length > 0 ? (
        <p className="break-all text-muted-foreground">
          {`기대: ${step.expected.join(", ")}`}
        </p>
      ) : null}
      {judgement ? (
        <p className="break-all text-muted-foreground">{`판정 까닭: ${judgement}`}</p>
      ) : null}
      {seen.length > 0 ? (
        <p className="break-all text-muted-foreground">
          {`관측: ${seen.join(", ")}`}
        </p>
      ) : null}
    </li>
  );
}

/**
 * 시나리오 실행 한 번의 줄이다. 시각, 시나리오 이름, 결과, 걸린 시간을 한 줄로 보이고 펼치면 단계마다 상태와 까닭, 기대와 관측 요약을 보인다.
 *
 * <p>통과하지 못한 실행은 처음부터 펼친다. 배포로 끊긴 실행은 제품 실패와 다른 안내를 덧붙인다.
 */
export function QualityScenarioRow({ run }: { run: ScenarioRun }) {
  const status = runStatus(run);
  const needsLook = run.status === "FAILED";
  return (
    <li
      id={`scenario-run-${run.publicId}`}
      data-testid="quality-scenario-run"
      className="scroll-mt-4 rounded-md border border-border bg-card"
    >
      <details className="group" open={needsLook ? true : undefined}>
        <summary className="flex cursor-pointer list-none flex-wrap items-center gap-x-3 gap-y-1 p-3 text-sm">
          <ChevronRight
            aria-hidden="true"
            className="size-4 shrink-0 text-muted-foreground transition-transform group-open:rotate-90"
          />
          <span className="tabular-nums">{formatWhen(run.startedAt)}</span>
          <span className="text-muted-foreground">
            {TRIGGER[run.trigger] ?? run.trigger}
          </span>
          <span className="min-w-0">{run.title}</span>
          <Badge variant={status.variant}>{status.label}</Badge>
          <span className="text-muted-foreground">{modelCallLabel(run)}</span>
          <span className="ml-auto tabular-nums text-muted-foreground">
            {run.elapsedMs === null ? "" : formatElapsed(run.elapsedMs)}
          </span>
        </summary>
        <div className="space-y-2 border-t border-border px-3 pb-3 text-sm">
          {run.interrupted ? (
            <p className="pt-2 text-muted-foreground">
              서버가 다시 떴거나 실행 마감이 지나 실행이 끊겼어요. 제품이 기대와
              다르게 동작한 것이 아니니 다시 돌려 확인해 주세요.
            </p>
          ) : null}
          <ul className="divide-y divide-border">
            {run.steps.map((step) => (
              <StepLine key={step.id} step={step} />
            ))}
          </ul>
        </div>
      </details>
    </li>
  );
}
