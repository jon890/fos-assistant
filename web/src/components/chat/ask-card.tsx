"use client";

import { useId, useState, type ReactNode } from "react";
import { Check } from "lucide-react";
import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  askLayout,
  formatAnswers,
  initialChoices,
  orderedOptions,
  quickAnswer,
  type Ask,
  type AskLayout,
  type AskOption,
  type AskQuestion,
} from "@/lib/ask";

/** 선택지 대신 직접 적는 자리를 가리키는 값이다. 에이전트가 같은 이름의 선택지를 내도 겹치지 않게 글자가 아닌 값을 쓴다 */
const CUSTOM = Symbol("custom");
type Choice = string | typeof CUSTOM;

/**
 * 카드 상태다(warm-companion 설계 "선택 카드(PR2)").
 *
 * - `open`: 마지막 답의 카드이고 답할 수 있다
 * - `answered`: 다음 사용자 글에서 이 카드의 답을 되찾았다
 * - `closed`: 답하지 않은 채 뒤에 다른 비서 답이나 뒤 카드가 왔다
 * - `readonly`: 그 밖(보관함 대화, 보내는 중). 열림 모양에서 누를 수만 없다
 */
export type AskCardState = "open" | "answered" | "closed" | "readonly";

/**
 * 에이전트가 답 끝에 둔 질문을 선택 카드로 그린다.
 *
 * 질문마다 선택지의 모양을 보고 목록 행, 알약 칩, 이모지 타일 가운데 하나로 그린다(`askLayout`).
 * 질문이 하나이고 하나만 고르는 카드는 선택지를 누르면 바로 보낸다(`quickAnswer`).
 * 고른 답은 평범한 사용자 메시지로 보낸다. 실행이 멈춰 기다리지 않으므로, 답하지 않고 다른 글을 보내도 된다.
 */
export function AskCard({
  ask,
  state,
  answered,
  onSubmit,
}: {
  ask: Ask;
  state: AskCardState;
  /** 다음 사용자 글에서 되찾은 질문별 답이다. `answered` 상태에서만 쓴다 */
  answered: string[][] | null;
  onSubmit(text: string): void;
}) {
  const [choices, setChoices] = useState<Choice[][]>(() => initialChoices(ask));
  const [custom, setCustom] = useState<string[]>(() =>
    ask.questions.map(() => ""),
  );
  // 보내는 동안은 돌고 있는 turn 이 있어 `open` 이 아니다. 따로 「보냈다」 상태를 두지 않는다.
  // 두면 전송이 실패해 이 답이 다시 마지막이 되었을 때 카드가 꺼진 채 남는다.
  const enabled = state === "open";
  const quick = quickAnswer(ask);
  const restored = state === "answered" ? answered : null;

  const answers = ask.questions.map((question, index) =>
    answerOf(question, choices[index], custom[index]),
  );
  const complete = answers.every((answer) => answer.length > 0);

  function toggle(index: number, choice: Choice) {
    setChoices((previous) =>
      previous.map((current, at) => {
        if (at !== index) return current;
        if (!ask.questions[index].multiple) return [choice];
        return current.includes(choice)
          ? current.filter((value) => value !== choice)
          : [...current, choice];
      }),
    );
  }

  function pick(label: string) {
    if (!enabled) return;
    // 보내는 동안 누른 선택지가 고른 모양으로 남게 한다.
    setChoices([[label]]);
    onSubmit(formatAnswers(ask, [[label]]));
  }

  function submit() {
    if (!enabled || !complete) return;
    onSubmit(formatAnswers(ask, answers));
  }

  const onlyMultiple = ask.questions.length === 1 && ask.questions[0].multiple;

  return (
    <form
      data-testid="ask-card"
      data-state={state}
      className="my-3 flex flex-col gap-3 rounded-lg border border-border bg-card p-4 shadow-card"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      <div
        className={cn(
          "flex flex-col gap-4",
          state === "closed" && "opacity-50",
        )}
      >
        {ask.questions.map((question, index) => {
          const memory = restored?.[index];
          const typed =
            memory?.find(
              (value) =>
                !question.options.some((option) => option.label === value),
            ) ?? "";
          const memoryChoices: Choice[] =
            memory?.filter((value) =>
              question.options.some((option) => option.label === value),
            ) ?? [];
          if (typed) memoryChoices.push(CUSTOM);
          return (
            <QuestionField
              key={index}
              question={question}
              quick={quick}
              enabled={enabled}
              dimUnchosen={state === "answered"}
              chosen={memory ? memoryChoices : choices[index]}
              customText={memory ? typed : custom[index]}
              onToggle={(choice) => toggle(index, choice)}
              onPick={pick}
              onCustomChange={(text) =>
                setCustom((previous) =>
                  previous.map((value, at) => (at === index ? text : value)),
                )
              }
            />
          );
        })}
        {enabled && !quick ? (
          <div className="flex justify-end">
            <Button
              type="submit"
              className="min-h-11"
              disabled={!complete}
              data-testid="ask-submit"
            >
              {onlyMultiple
                ? `다 골랐어요 (${answers[0].length}개)`
                : "답 보내기"}
            </Button>
          </div>
        ) : null}
      </div>
      {state === "answered" && answered ? (
        <p
          data-testid="ask-answered"
          className="flex min-w-0 items-center gap-1.5 text-sm"
        >
          <Check aria-hidden className="size-4 shrink-0 text-success" />
          <span className="shrink-0 font-medium">답했어요</span>
          <span className="min-w-0 truncate text-muted-foreground">
            {answered.map((answer) => answer.join(", ")).join(" / ")}
          </span>
        </p>
      ) : null}
      {state === "closed" ? (
        <p data-testid="ask-closed" className="text-sm text-muted-foreground">
          새 질문이 와서 지난 카드는 닫혔어요
        </p>
      ) : null}
    </form>
  );
}

/**
 * 빠른 답이 아닌 카드의 radio 와 checkbox 다. 보이지 않게 칸 전체를 덮어, 칸 어디를 눌러도 입력이 그 누름을 받는다.
 * 모양은 감싼 label 이 그린다. 화면 밖으로 감추면(`sr-only`) 누른 자리를 칸 안의 글자가 먼저 받는다.
 */
const COVER_INPUT =
  "absolute inset-0 z-10 m-0 size-full cursor-pointer appearance-none opacity-0 disabled:cursor-default";

/** 선택지 모양마다 감싸는 줄과 한 칸의 모양이다. */
const LAYOUT_CLASSES: Record<
  Exclude<AskLayout, "free">,
  { list: string; option: string }
> = {
  rows: {
    list: "flex flex-col gap-2",
    option: "flex items-start gap-3 rounded-md px-3 py-2.5 text-left",
  },
  chips: {
    list: "flex flex-wrap gap-2",
    option: "inline-flex items-center gap-1.5 rounded-full px-4 py-2",
  },
  tiles: {
    list: "grid grid-cols-2 gap-2",
    option:
      "flex min-h-20 flex-col items-center justify-center gap-1 rounded-lg px-3 py-3 text-center",
  },
};

function QuestionField({
  question,
  quick,
  enabled,
  dimUnchosen,
  chosen,
  customText,
  onToggle,
  onPick,
  onCustomChange,
}: {
  question: AskQuestion;
  quick: boolean;
  enabled: boolean;
  /** 답한 카드다. 고른 것만 강조하고 나머지를 흐린다 */
  dimUnchosen: boolean;
  chosen: Choice[];
  customText: string;
  onToggle(choice: Choice): void;
  onPick(label: string): void;
  onCustomChange(text: string): void;
}) {
  const name = useId();
  const layout = askLayout(question);
  const type = question.multiple ? "checkbox" : "radio";
  const options = orderedOptions(question);
  // 선택지가 없으면 직접 적는 것만 받는다. 있으면 「직접 입력」 을 골랐을 때만 칸을 연다.
  const customOpen = layout === "free" || chosen.includes(CUSTOM);
  const customLabel = `${question.header ?? question.text} 직접 입력`;

  return (
    <fieldset className="flex min-w-0 flex-col gap-2" disabled={!enabled}>
      <legend className="mb-1 text-sm">
        {question.header ? (
          <span className="mr-2 text-xs font-medium text-muted-foreground">
            {question.header}
          </span>
        ) : null}
        <span className="font-medium">{question.text}</span>
        {question.multiple ? (
          <span className="ml-2 text-xs text-muted-foreground">
            여러 개를 고를 수 있어요
          </span>
        ) : null}
      </legend>
      {layout === "free" ? null : (
        <div
          data-testid="ask-options"
          data-layout={layout}
          className={LAYOUT_CLASSES[layout].list}
        >
          {options.map((option, index) => {
            const selected = chosen.includes(option.label);
            const className = optionClass({
              layout,
              selected,
              dimmed: dimUnchosen && !selected,
              wide:
                layout === "tiles" &&
                options.length % 2 === 1 &&
                index === options.length - 1,
            });
            const face = (
              <OptionFace
                option={option}
                layout={layout}
                selected={selected}
                showCheck={selected}
              />
            );
            return quick ? (
              <button
                key={option.label}
                type="button"
                data-testid="ask-option"
                aria-pressed={selected}
                className={className}
                onClick={() => onPick(option.label)}
              >
                {face}
              </button>
            ) : (
              <label
                key={option.label}
                data-testid="ask-option"
                className={className}
              >
                <input
                  type={type}
                  name={name}
                  className={COVER_INPUT}
                  checked={selected}
                  onChange={() => onToggle(option.label)}
                />
                {face}
              </label>
            );
          })}
        </div>
      )}
      {layout === "free" ? null : (
        <CustomChoice
          quick={quick}
          type={type}
          name={name}
          selected={chosen.includes(CUSTOM)}
          dimmed={dimUnchosen && !chosen.includes(CUSTOM)}
          onToggle={() => onToggle(CUSTOM)}
        />
      )}
      {customOpen &&
        (enabled ? (
          <div className="flex gap-2">
            <Input
              aria-label={customLabel}
              data-testid="ask-custom-input"
              className="min-h-11"
              value={customText}
              onChange={(event) => onCustomChange(event.target.value)}
            />
            {quick ? (
              <Button
                type="submit"
                className="min-h-11"
                disabled={customText.trim().length === 0}
                data-testid="ask-custom-submit"
              >
                보내기
              </Button>
            ) : null}
          </div>
        ) : customText ? (
          <p className="break-words rounded-md border border-border bg-background px-3 py-2 text-sm">
            {customText}
          </p>
        ) : null)}
    </fieldset>
  );
}

/**
 * 선택지 한 칸의 모양이다. 고른 칸은 색과 함께 테두리와 체크 표시로도 구분한다(스펙 REQ3).
 * 흐린 칸은 답한 카드의 고르지 않은 칸이다. 비활성 요소라 대비 기준에서 빠진다(설계 DECISION7).
 */
function optionClass({
  layout,
  selected,
  dimmed,
  wide,
}: {
  layout: Exclude<AskLayout, "free">;
  selected: boolean;
  dimmed: boolean;
  wide: boolean;
}) {
  return cn(
    "relative min-h-11 min-w-0 cursor-pointer border text-sm outline-none transition-colors duration-fast",
    "focus-visible:ring-3 focus-visible:ring-ring/50 has-[:focus-visible]:ring-3 has-[:focus-visible]:ring-ring/50",
    "disabled:cursor-default has-[:disabled]:cursor-default",
    LAYOUT_CLASSES[layout].option,
    selected
      ? "border-primary bg-primary-soft text-primary-soft-foreground"
      : "border-border bg-background text-foreground enabled:hover:bg-accent has-[:enabled]:hover:bg-accent",
    dimmed && "opacity-50",
    wide && "col-span-2",
  );
}

function OptionFace({
  option,
  layout,
  selected,
  showCheck,
}: {
  option: AskOption;
  layout: Exclude<AskLayout, "free">;
  selected: boolean;
  showCheck: boolean;
}) {
  const emoji = option.emoji ? (
    <span
      aria-hidden
      className={cn(
        "shrink-0 leading-none",
        layout === "tiles" ? "text-3xl" : "text-lg",
      )}
    >
      {option.emoji}
    </span>
  ) : null;
  const check = showCheck ? (
    <Check
      aria-hidden
      data-testid="ask-option-check"
      className="size-4 shrink-0 text-primary"
    />
  ) : null;
  const recommended = option.recommended ? <RecommendedPill /> : null;

  if (layout === "rows") {
    return (
      <>
        {emoji}
        <span className="min-w-0 flex-1">
          <span className="flex flex-wrap items-center gap-1.5">
            <span className="break-words font-medium">{option.label}</span>
            {recommended}
          </span>
          {option.description ? (
            // 고른 선택지는 옅은 주색 바탕이라 보조 글자 대신 foreground-soft 로 쓴다(4.5:1).
            <span
              className={cn(
                "block break-words text-xs",
                selected ? "text-foreground-soft" : "text-muted-foreground",
              )}
            >
              {option.description}
            </span>
          ) : null}
        </span>
        {check}
      </>
    );
  }
  if (layout === "tiles") {
    return (
      <>
        {emoji}
        <span className="flex flex-wrap items-center justify-center gap-1.5">
          <span className="break-words font-medium">{option.label}</span>
          {check}
        </span>
        {recommended}
      </>
    );
  }
  return (
    <>
      {emoji}
      <span className="break-words font-medium">{option.label}</span>
      {recommended}
      {check}
    </>
  );
}

/** 주색 면을 쓰지 않는 "추천" 알약이다(rule-56). 고른 칸의 옅은 주색 위에서도 보이게 면 바탕과 테두리를 둔다. */
function RecommendedPill() {
  return (
    <span
      data-testid="ask-recommended"
      className="shrink-0 rounded-full border border-input bg-card px-2 py-0.5 text-xs font-semibold text-foreground"
    >
      추천
    </span>
  );
}

/** 「직접 입력」 칸이다. 빠른 답 카드에서는 누르면 입력칸과 보내기 단추가 열린다. */
function CustomChoice({
  quick,
  type,
  name,
  selected,
  dimmed,
  onToggle,
}: {
  quick: boolean;
  type: "checkbox" | "radio";
  name: string;
  selected: boolean;
  dimmed: boolean;
  onToggle(): void;
}) {
  const className = cn(
    "relative flex min-h-11 cursor-pointer items-center gap-2 self-start rounded-md border border-dashed px-3 text-sm outline-none",
    "focus-visible:ring-3 focus-visible:ring-ring/50 has-[:focus-visible]:ring-3 has-[:focus-visible]:ring-ring/50",
    "disabled:cursor-default has-[:disabled]:cursor-default",
    selected
      ? "border-primary bg-primary-soft text-primary-soft-foreground"
      : "border-input text-foreground enabled:hover:bg-accent has-[:enabled]:hover:bg-accent",
    dimmed && "opacity-50",
  );
  const content: ReactNode = (
    <>
      직접 입력
      {selected ? (
        <Check aria-hidden className="size-4 shrink-0 text-primary" />
      ) : null}
    </>
  );
  return quick ? (
    <button
      type="button"
      data-testid="ask-custom-choice"
      aria-pressed={selected}
      className={className}
      onClick={onToggle}
    >
      {content}
    </button>
  ) : (
    <label className={className}>
      <input
        type={type}
        name={name}
        className={COVER_INPUT}
        checked={selected}
        onChange={onToggle}
        data-testid="ask-custom-choice"
      />
      {content}
    </label>
  );
}

function answerOf(
  question: AskQuestion,
  chosen: Choice[],
  customText: string,
): string[] {
  const picked = question.options
    .map((option) => option.label)
    .filter((label) => chosen.includes(label));
  const typed = customText.trim();
  const customWanted = question.options.length === 0 || chosen.includes(CUSTOM);
  // 직접 입력을 골라 놓고 비워 두면 그 질문은 아직 답하지 않은 것이다. 다른 선택지만 보내면 입력하려던 것이 빠진다.
  if (customWanted && typed.length === 0) return [];
  return customWanted ? [...picked, typed] : picked;
}
