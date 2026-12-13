"use client";

import { Fragment, useId, useState } from "react";
import { cn } from "cn";
import { Button } from "@/components/ui/button";
import {
  askLayout,
  initialChoices,
  orderedOptions,
  quickAnswer,
  type Ask,
  type AskQuestion,
} from "@/lib/ask";
import {
  COVER_INPUT,
  CustomChoice,
  LAYOUT_CLASSES,
  OptionFace,
  optionClass,
} from "./ask-option";
import {
  AskCardFooter,
  CustomAnswer,
  QuestionNote,
  REASON_SPAN,
  reasonIndex,
} from "./ask-card-parts";

/** 선택지 대신 직접 적는 자리를 가리키는 값이다. 에이전트가 같은 이름의 선택지를 내도 겹치지 않게 글자가 아닌 값을 쓴다 */
const CUSTOM = Symbol("custom");
type Choice = string | typeof CUSTOM;

/**
 * 카드 상태다(warm-companion 설계 "선택 카드(PR2)").
 *
 * - `open`: 답할 수 있다. 답이 저장된 지 하루가 지나지 않았다(open-ask-cards 설계)
 * - `answered`: 이 카드의 답 꼴인 내 글을 찾았다
 * - `closed`: 답하지 않은 채 하루가 지났다
 * - `readonly`: 답할 수 없는 자리(보관함 대화, 이전 버전, 흐르는 답). 열림 모양에서 누를 수만 없다
 */
export type AskCardState = "open" | "answered" | "closed" | "readonly";

/**
 * 에이전트가 답 끝에 둔 질문을 선택 카드로 그린다.
 *
 * 질문마다 선택지의 모양을 보고 목록 행, 알약 칩, 이모지 타일 가운데 하나로 그린다(`askLayout`).
 * 질문이 하나이고 하나만 고르는 카드는 선택지를 누르면 바로 보낸다(`quickAnswer`).
 * 질문마다 고른 값을 `onSubmit` 으로 낸다. 비서 카드는 그 값을 평범한 사용자 메시지로 보내고, 맡은 에이전트의 질문 카드는 답 API 로
 * 보낸다(`delegated-ask-card.tsx`). 맡은 에이전트의 질문에는 질문 위에 왜 묻는지 한 줄, 선택지 아래에 추천 이유가 있다.
 */
export function AskCard({
  ask,
  askIndex,
  state,
  answered,
  onSubmit,
  closedText = "하루가 지나 닫힌 카드예요",
  sending = false,
  error = null,
  inputMaxLength,
}: {
  ask: Ask;
  /** 답 안의 몇 번째 카드인지다. 인용 상자를 누르면 이 값으로 카드를 찾는다. 패널의 카드는 없다 */
  askIndex?: number;
  state: AskCardState;
  /** 내 글에서 되찾은 질문별 답이다. `answered` 상태에서만 쓴다 */
  answered: string[][] | null;
  /** 질문마다 고른 선택지 이름이나 직접 입력한 글이다 */
  onSubmit(answers: string[][]): void;
  /** 닫힌 카드 아래의 한 줄이다 */
  closedText?: string;
  /** 답을 보내는 중이다. 누를 수 없고 보내기 단추가 보내는 중으로 보인다 */
  sending?: boolean;
  /** 보내지 못한 까닭이다. 카드 아래에 알린다 */
  error?: string | null;
  /** 직접 입력 칸의 글자 상한이다. 답 API 로 보내는 카드가 서버 상한과 맞춘다 */
  inputMaxLength?: number;
}) {
  const [choices, setChoices] = useState<Choice[][]>(() => initialChoices(ask));
  const [custom, setCustom] = useState<string[]>(() =>
    ask.questions.map(() => ""),
  );
  // 보내면 그 글이 답함을 찾을 글이 되어 `answered` 가 된다. 따로 「보냈다」 상태를 두지 않는다.
  // 두면 전송이 실패해 그 글이 치워졌을 때 카드가 꺼진 채 남는다.
  const enabled = state === "open" && !sending;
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
    onSubmit([[label]]);
  }

  function submit() {
    if (!enabled || !complete) return;
    onSubmit(answers);
  }

  const onlyMultiple = ask.questions.length === 1 && ask.questions[0].multiple;

  return (
    <form
      data-testid="ask-card"
      data-state={state}
      // 답을 기다리는 질문 카드는 위 막대 한 줄과 알림 진입이 찾는 대화 흐름의 카드다.
      data-flow-todo={state === "open" ? "true" : undefined}
      data-ask-index={askIndex}
      className="my-3 flex flex-col gap-3 rounded-lg border border-border bg-card p-4 text-card-foreground shadow-card data-[highlight=true]:ring-2 data-[highlight=true]:ring-ring"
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
              // 닫힌 카드는 답하지 않은 카드라, 처음 골라 둔 추천을 고른 것처럼 보이지 않는다.
              chosen={
                memory
                  ? memoryChoices
                  : state === "closed"
                    ? []
                    : choices[index]
              }
              customText={memory ? typed : custom[index]}
              inputMaxLength={inputMaxLength}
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
        {state === "open" && !quick ? (
          <div className="flex justify-end">
            <Button
              type="submit"
              className="min-h-11"
              disabled={!complete}
              loading={sending}
              loadingText="보내는 중"
              data-testid="ask-submit"
            >
              {onlyMultiple
                ? `다 골랐어요 (${answers[0].length}개)`
                : "답 보내기"}
            </Button>
          </div>
        ) : null}
      </div>
      <AskCardFooter
        state={state}
        answered={answered}
        closedText={closedText}
        error={error}
      />
    </form>
  );
}

function QuestionField({
  question,
  quick,
  enabled,
  dimUnchosen,
  chosen,
  customText,
  inputMaxLength,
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
  inputMaxLength?: number;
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
  const whyId = useId();
  const reasonAfter = reasonIndex(question, options, layout);

  return (
    <div className="flex min-w-0 flex-col gap-1">
      <QuestionNote kind="why" id={whyId} text={question.why} />
      <fieldset
        className="flex min-w-0 flex-col gap-2"
        disabled={!enabled}
        aria-describedby={question.why ? whyId : undefined}
      >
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
                  dimmed={dimUnchosen && !selected}
                />
              );
              const note =
                index === reasonAfter ? (
                  <QuestionNote
                    kind="reason"
                    text={question.reason}
                    className={REASON_SPAN[layout]}
                  />
                ) : null;
              const control = quick ? (
                <button
                  type="button"
                  data-testid="ask-option"
                  aria-pressed={selected}
                  className={className}
                  onClick={() => onPick(option.label)}
                >
                  {face}
                </button>
              ) : (
                <label data-testid="ask-option" className={className}>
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
              return (
                <Fragment key={option.label}>
                  {control}
                  {note}
                </Fragment>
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
        {customOpen ? (
          <CustomAnswer
            enabled={enabled}
            quick={quick}
            label={customLabel}
            text={customText}
            maxLength={inputMaxLength}
            onChange={onCustomChange}
          />
        ) : null}
      </fieldset>
    </div>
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
