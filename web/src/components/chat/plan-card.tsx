"use client";

import { ListChecks } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import { taskActive, taskCardKey, type TaskCard } from "@/lib/task-card";
import {
  choiceOf,
  currentChoices,
  isChipValue,
  planChoiceList,
  planDeadline,
  planLook,
  planReady,
  PLAN_CHOICE_MAX,
  type PlanLook,
  type PlanChoice,
  type WorkPlan,
  type WorkPlanQuestion,
} from "@/lib/work-plan";
import { serverNow } from "@/lib/server-clock";
import { useAskExpired } from "./use-ask-expired";
import type { TaskStopOutcome } from "./task-card-menu";
import { touchTarget } from "./touch-target";

/**
 * 계획 카드가 놓인 자리다. `open` 이면 단추를 누를 수 있고, `streaming` 이면 그 답이 아직 흐르는 중이라 단추를 막는다. `readonly` 는
 * 답할 수 없는 자리(보관함 대화, 이전 버전)다(plan-preview design 「열린 계획」)
 */
export type PlanPlace = "open" | "streaming" | "readonly";

/** 조건 보내기나 다시 시도의 결과다. 실패면 카드 안에 보일 한 줄이다 */
export type PlanStartOutcome = { ok: true } | { ok: false; message: string };

/** 계획 카드의 단추가 부르는 일이다. 대화 안의 카드가 쓴다 */
export type PlanCardActions = {
  /** 그 계획 카드가 놓인 자리다. 없으면 읽기 전용이다 */
  planPlace?: (card: TaskCard) => PlanPlace;
  /** 조건 보내기나 다시 시도다. 질문 `key` 마다 고른 값을 보낸다 */
  onStartPlan?: (
    card: TaskCard,
    choices: Record<string, string>,
  ) => Promise<PlanStartOutcome>;
  /** 「고칠게요」 다. 입력창을 채우고 그 계획이 붙은 답을 답장 대상으로 정한다. 보낼 때 고르던 조건을 읽는 함수를 함께 넘긴다 */
  onEditPlan?: (card: TaskCard, choices: () => PlanChoice[]) => void;
  onStop?: (card: TaskCard) => Promise<TaskStopOutcome>;
};

/**
 * 맡기기 전 「이렇게 할게요」 계획 카드다(plan-preview spec REQ1 부터 REQ9, REQ14, REQ16). 같은 일 번호라 시작하면 같은 자리에서 큰 작업
 * 카드로 바뀐다(spec DECISION5).
 *
 * <p>조건 질문이 있으면 1번 단계 「조건 정하기」 로 칩과 직접 입력을 보이고, 그 뒤 단계마다 이름과 한 줄 설명이다. 고르던 값은 이 화면에만
 * 둔다(spec REQ15). 계획을 고쳐 같은 `key` 의 질문이 남으면 고르던 값이 그대로 남는다(spec REQ8).
 *
 * <p>위 막대가 세지 않도록 `data-flow-todo` 를 두지 않는다(spec DECISION16).
 */
export function PlanCardView({
  card,
  plan,
  actions,
}: {
  card: TaskCard;
  plan: WorkPlan;
  actions: PlanCardActions;
}) {
  const place = actions.planPlace?.(card) ?? "readonly";
  const readonly = place === "readonly";
  // 화면을 열어 둔 채 기한이 오면 새로 고치지 않아도 접는다. 읽기 전용 자리는 기한을 보지 않는다(spec REQ9, REQ16).
  const expired = useAskExpired(
    readonly || plan.state === "STARTED" ? null : planDeadline(plan),
  );
  const look = planLook(
    plan,
    readonly,
    expired ? Number.POSITIVE_INFINITY : serverNow(),
  );
  const [choices, setChoices] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const inFlight = useRef(false);
  // 「고칠게요」 를 누른 뒤 칩을 바꿔도 보낼 때의 값이 가게 마지막 질문과 값을 둔다.
  const latest = useRef({ questions: plan.questions, choices });
  useEffect(() => {
    latest.current = { questions: plan.questions, choices };
  }, [plan.questions, choices]);
  const name = card.workTitle ?? card.title ?? "이렇게 할게요";
  const open = look === "open";
  const blocked = place === "streaming" || busy;
  const canStop = !readonly && (open || look === "starting") && actions.onStop;
  const canEdit =
    open || look === "starting" || (look === "started" && taskActive(card));
  const ready = planReady(plan.questions, choices);

  async function start() {
    if (inFlight.current || !open || blocked || !ready || !actions.onStartPlan)
      return;
    inFlight.current = true;
    setBusy(true);
    setNotice(null);
    try {
      const outcome = await actions.onStartPlan(
        card,
        currentChoices(plan.questions, choices),
      );
      if (!outcome.ok) setNotice(outcome.message);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  async function stop() {
    if (inFlight.current || !canStop) return;
    inFlight.current = true;
    setBusy(true);
    setNotice(null);
    try {
      const outcome = await canStop(card);
      if (!outcome.ok) setNotice(outcome.message);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  if (look === "folded")
    return (
      <section
        aria-label="이렇게 할게요"
        data-testid="plan-card"
        data-task-key={taskCardKey(card)}
        data-plan-look="folded"
        className="mt-2 rounded-lg border border-border px-3 py-2 text-sm text-muted-foreground"
      >
        시작하지 않았어요
      </section>
    );

  const questionStep =
    plan.questions.length > 0 && (open || look === "starting");
  return (
    <section
      aria-label="이렇게 할게요"
      data-testid="plan-card"
      data-task-key={taskCardKey(card)}
      data-plan-look={look}
      className="mt-2 rounded-lg border border-border bg-card p-3 text-sm"
    >
      <PlanHead state={readonly ? null : look} />
      {name !== "이렇게 할게요" ? (
        <p
          data-testid="plan-card-name"
          className="mt-1 min-w-0 break-words text-muted-foreground"
        >
          {name}
        </p>
      ) : null}
      {plan.known.length > 0 ? (
        <p
          data-testid="plan-card-known"
          className="mt-1 min-w-0 break-words text-muted-foreground"
        >
          조건: {plan.known.join(", ")}
        </p>
      ) : null}
      <PlanSteps
        plan={plan}
        questionStep={questionStep}
        choices={choices}
        disabled={!open || busy}
        onChoose={(key, value) =>
          setChoices((previous) => ({ ...previous, [key]: value }))
        }
      />
      {notice ? (
        <p
          role="status"
          data-testid="plan-card-notice"
          className="mt-1 text-muted-foreground"
        >
          {notice}
        </p>
      ) : null}
      <PlanButtons
        onEdit={
          canEdit && actions.onEditPlan
            ? () =>
                actions.onEditPlan?.(card, () =>
                  planChoiceList(
                    latest.current.questions,
                    latest.current.choices,
                  ),
                )
            : undefined
        }
        onStop={canStop ? stop : undefined}
        onStart={open ? start : undefined}
        blocked={blocked}
        busy={busy}
        ready={ready && Boolean(actions.onStartPlan)}
        startLabel={
          plan.purchaseApprovalRequired
            ? "이대로 시작"
            : questionStep
              ? "조건 보내기"
              : "진행하기"
        }
      />
    </section>
  );
}

function PlanButtons({
  onEdit,
  onStop,
  onStart,
  blocked,
  busy,
  ready,
  startLabel,
}: {
  onEdit?: () => void;
  onStop?: () => Promise<void>;
  onStart?: () => Promise<void>;
  blocked: boolean;
  busy: boolean;
  ready: boolean;
  startLabel: string;
}) {
  if (!onEdit && !onStop && !onStart) return null;
  return (
    <div className="mt-2 flex flex-wrap justify-end gap-2">
      {onEdit ? (
        <Button
          type="button"
          variant="outline"
          size="sm"
          className={touchTarget}
          disabled={blocked}
          onClick={onEdit}
        >
          고칠게요
        </Button>
      ) : null}
      {onStop ? (
        <Button
          type="button"
          variant="outline"
          size="sm"
          className={touchTarget}
          disabled={busy}
          onClick={() => void onStop()}
        >
          그만두기
        </Button>
      ) : null}
      {onStart ? (
        <Button
          type="button"
          size="sm"
          className={touchTarget}
          disabled={blocked || !ready}
          onClick={() => void onStart()}
        >
          {startLabel}
        </Button>
      ) : null}
    </div>
  );
}

/** 카드 머리다. 읽기 전용 자리는 상태 글이 없다 */
function PlanHead({ state }: { state: PlanLook | null }) {
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-2">
      <ListChecks
        aria-hidden="true"
        className="size-4 shrink-0 text-muted-foreground"
      />
      <span data-testid="plan-card-head" className="font-medium">
        이렇게 할게요
      </span>
      {state === null ? null : (
        <>
          <span aria-hidden="true" className="text-muted-foreground">
            ·
          </span>
          <span
            data-testid="plan-card-state"
            className="shrink-0 text-muted-foreground"
          >
            {state === "starting"
              ? "시작 중"
              : state === "started"
                ? "시작했어요"
                : "시작 전"}
          </span>
        </>
      )}
    </div>
  );
}

/** 단계 목록이다. 조건 질문이 있으면 1번 단계 「조건 정하기」 로 칩과 직접 입력을 보인다(spec REQ3, REQ4) */
function PlanSteps({
  plan,
  questionStep,
  choices,
  disabled,
  onChoose,
}: {
  plan: WorkPlan;
  questionStep: boolean;
  choices: Record<string, string>;
  disabled: boolean;
  onChoose: (key: string, value: string) => void;
}) {
  return (
    <ol
      data-testid="plan-steps"
      className="mt-2 flex flex-col divide-y divide-border border-t border-border"
    >
      {questionStep ? (
        <li data-testid="plan-step" className="flex gap-2 py-2">
          <StepNumber value={1} />
          <div className="flex min-w-0 flex-1 flex-col gap-2">
            <span className="font-medium">조건 정하기</span>
            {plan.questions.map((question) => (
              <PlanQuestion
                key={question.key}
                question={question}
                value={choiceOf(choices, question.key)}
                disabled={disabled}
                onChange={(value) => onChoose(question.key, value)}
              />
            ))}
          </div>
        </li>
      ) : null}
      {plan.steps.map((step, index) => (
        <li
          key={step.subtaskId}
          data-testid="plan-step"
          className="flex gap-2 py-2"
        >
          <StepNumber value={index + (questionStep ? 2 : 1)} />
          <div className="flex min-w-0 flex-1 flex-col">
            <span className="min-w-0 break-words font-medium">{step.name}</span>
            {step.summary ? (
              <span className="min-w-0 break-words text-muted-foreground">
                {step.summary}
              </span>
            ) : null}
          </div>
        </li>
      ))}
    </ol>
  );
}

function StepNumber({ value }: { value: number }) {
  return (
    <span
      aria-hidden="true"
      className="flex size-5 shrink-0 items-center justify-center rounded-full bg-muted text-xs text-muted-foreground"
    >
      {value}
    </span>
  );
}

/** 조건 질문 하나다. 칩을 고르거나 직접 입력한다. 고른 뒤에도 바꿀 수 있다(spec REQ6) */
function PlanQuestion({
  question,
  value,
  disabled,
  onChange,
}: {
  question: WorkPlanQuestion;
  value: string | undefined;
  disabled: boolean;
  onChange: (value: string) => void;
}) {
  const typed = isChipValue(question, value) ? "" : (value ?? "");
  return (
    <fieldset
      data-testid="plan-question"
      data-question-key={question.key}
      className="flex min-w-0 flex-col gap-1.5"
    >
      <legend className="mb-1 text-muted-foreground">{question.label}</legend>
      <div className="flex flex-wrap gap-1.5">
        {question.chips.map((chip) => {
          const picked = value === chip;
          return (
            <button
              key={chip}
              type="button"
              data-testid="plan-chip"
              aria-pressed={picked}
              disabled={disabled}
              onClick={() => onChange(chip)}
              className={cn(
                touchTarget,
                "rounded-full border px-3 py-1 text-xs disabled:opacity-50",
                picked
                  ? "border-primary bg-primary text-primary-foreground"
                  : "border-border bg-background hover:bg-muted",
              )}
            >
              {chip}
            </button>
          );
        })}
      </div>
      <input
        type="text"
        data-testid="plan-input"
        aria-label={`${question.label} 직접 입력`}
        placeholder="직접 입력"
        maxLength={PLAN_CHOICE_MAX}
        disabled={disabled}
        value={typed}
        onChange={(event) => onChange(event.target.value)}
        className="h-9 w-full min-w-0 rounded-md border border-input bg-background px-2 text-base md:text-sm"
      />
    </fieldset>
  );
}
