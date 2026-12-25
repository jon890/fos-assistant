"use client";

import { useId, useState } from "react";
import { Check, ChevronDown } from "lucide-react";
import { cn } from "cn";
import { orderedOptions, type Ask, type AskQuestion } from "@/lib/ask";
import { QuestionNote } from "./ask-card-parts";

/**
 * 답한 선택 카드다. 질문 이름과 고른 답 한 줄로 줄이고, 누르면 원래 질문과 선택지를 펼친다. 비서의 선택 카드와 맡은 에이전트의 질문 카드가
 * 함께 쓴다(docs/features/agent/delegated-ask/design.md 의 「화면」).
 *
 * <p>펼친 선택지는 지난 기록이라 단추나 입력이 아닌 글 목록으로 그린다. 고른 것만 체크로 구분한다.
 */
export function AnsweredAsk({
  ask,
  answered,
}: {
  ask: Ask;
  /** 질문마다 고른 답이다. 서버가 답을 읽지 못했으면 null 이다 */
  answered: string[][] | null;
}) {
  const [open, setOpen] = useState(false);
  const detailId = useId();
  return (
    <>
      <button
        type="button"
        data-testid="ask-answered"
        aria-expanded={open}
        aria-controls={open ? detailId : undefined}
        onClick={() => setOpen((value) => !value)}
        className="flex min-h-11 w-full min-w-0 items-center gap-2 rounded-lg px-3 text-left text-sm outline-none hover:bg-accent focus-visible:ring-3 focus-visible:ring-ring/50"
      >
        <span
          data-testid="ask-answered-name"
          className="max-w-2/5 truncate text-muted-foreground"
        >
          {ask.questions
            .map((question) => question.header ?? question.text)
            .join(", ")}
        </span>
        <AnsweredText answered={answered} />
        <ChevronDown
          aria-hidden
          className={cn(
            "ml-auto size-4 shrink-0 text-muted-foreground transition-transform",
            open && "rotate-180",
          )}
        />
      </button>
      {open ? (
        <div
          id={detailId}
          data-testid="ask-answered-detail"
          className="flex flex-col gap-4 px-3 pt-1 pb-3"
        >
          {ask.questions.map((question, index) => (
            <PastQuestion
              key={index}
              question={question}
              answers={answered?.[index] ?? []}
            />
          ))}
        </div>
      ) : null}
    </>
  );
}

/** 「선택했어요」와 고른 답이다. 넘치는 답은 말줄임한다 */
export function AnsweredText({ answered }: { answered: string[][] | null }) {
  return (
    <span className="flex min-w-0 items-center gap-1.5">
      <Check aria-hidden className="size-4 shrink-0 text-success" />
      <span className="shrink-0 font-medium">선택했어요</span>
      {answered ? (
        <span className="min-w-0 truncate text-muted-foreground">
          {answered.map((answer) => answer.join(", ")).join(" / ")}
        </span>
      ) : null}
    </span>
  );
}

/** 이미 답한 질문 하나다. 누를 것이 없는 글이다 */
function PastQuestion({
  question,
  answers,
}: {
  question: AskQuestion;
  answers: string[];
}) {
  const options = orderedOptions(question);
  const typed = answers.filter(
    (answer) => !options.some((option) => option.label === answer),
  );
  return (
    <div className="flex min-w-0 flex-col gap-1 text-sm">
      <QuestionNote kind="why" text={question.why} />
      <p className="font-medium break-words whitespace-pre-line">
        {question.text}
      </p>
      <ul className="flex flex-col gap-1">
        {options.map((option) => (
          <PastOption
            key={option.label}
            chosen={answers.includes(option.label)}
            label={
              option.emoji ? `${option.emoji} ${option.label}` : option.label
            }
            description={option.description}
          />
        ))}
        {typed.map((answer) => (
          <PastOption
            key={`typed-${answer}`}
            chosen
            label={answer}
            description={options.length > 0 ? "직접 입력" : null}
          />
        ))}
      </ul>
      <QuestionNote kind="reason" text={question.reason} />
    </div>
  );
}

function PastOption({
  chosen,
  label,
  description,
}: {
  chosen: boolean;
  label: string;
  description: string | null | undefined;
}) {
  return (
    <li
      data-testid="ask-past-option"
      data-chosen={chosen}
      className="flex min-w-0 items-start gap-2"
    >
      <span className="mt-0.5 size-4 shrink-0">
        {chosen ? (
          <Check
            role="img"
            aria-label="고른 답"
            className="size-4 text-success"
          />
        ) : null}
      </span>
      <span className="min-w-0 break-words">
        <span className={chosen ? "font-medium" : "text-muted-foreground"}>
          {label}
        </span>
        {description ? (
          <span className="block text-xs whitespace-pre-line text-muted-foreground">
            {description}
          </span>
        ) : null}
      </span>
    </li>
  );
}
