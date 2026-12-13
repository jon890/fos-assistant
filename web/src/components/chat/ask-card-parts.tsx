"use client";

import { Check } from "lucide-react";
import { cn } from "cn";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import type { AskLayout, AskOption, AskQuestion } from "@/lib/ask";
import type { AskCardState } from "./ask-card";

// 선택 카드(ask-card.tsx)가 쓰는 작은 부품이다. 카드 파일이 길이 상한을 넘지 않게 나눴다.

/** 직접 입력 칸이다. 답할 수 없는 카드는 입력한 글만 보인다 */
export function CustomAnswer({
  enabled,
  quick,
  label,
  text,
  maxLength,
  onChange,
}: {
  enabled: boolean;
  quick: boolean;
  label: string;
  text: string;
  maxLength?: number;
  onChange(text: string): void;
}) {
  return enabled ? (
    <div className="flex gap-2">
      <Input
        aria-label={label}
        data-testid="ask-custom-input"
        className="min-h-11"
        maxLength={maxLength}
        value={text}
        onChange={(event) => onChange(event.target.value)}
      />
      {quick ? (
        <Button
          type="submit"
          className="min-h-11"
          disabled={text.trim().length === 0}
          data-testid="ask-custom-submit"
        >
          보내기
        </Button>
      ) : null}
    </div>
  ) : text ? (
    <p className="break-words rounded-md border border-border bg-background px-3 py-2 text-sm">
      {text}
    </p>
  ) : null;
}

/** 카드 아래의 한 줄이다. 답한 카드는 고른 답, 닫힌 카드는 닫힘 문구, 보내지 못했으면 그 까닭이다 */
export function AskCardFooter({
  state,
  answered,
  closedText,
  error,
}: {
  state: AskCardState;
  answered: string[][] | null;
  closedText: string;
  error: string | null;
}) {
  return (
    <>
      {state === "answered" && answered ? (
        <p
          data-testid="ask-answered"
          className="flex min-w-0 items-center gap-1.5 text-sm"
        >
          <Check aria-hidden className="size-4 shrink-0 text-success" />
          <span className="shrink-0 font-medium">선택했어요</span>
          <span className="min-w-0 truncate text-muted-foreground">
            {answered.map((answer) => answer.join(", ")).join(" / ")}
          </span>
        </p>
      ) : null}
      {state === "closed" ? (
        <p data-testid="ask-closed" className="text-sm text-muted-foreground">
          {closedText}
        </p>
      ) : null}
      {error ? (
        <p
          role="alert"
          data-testid="ask-error"
          className="text-sm text-destructive"
        >
          {error}
        </p>
      ) : null}
    </>
  );
}

/**
 * 맡은 에이전트의 질문에만 있는 설명 한 줄이다. 왜 묻는지는 질문 위에, 추천 이유는 선택지 아래에 둔다. 맡은 에이전트가 쓴 글이라
 * 평문으로만 그린다(rule-57). 비서 카드에는 없어 그리지 않는다.
 */
export function QuestionNote({
  kind,
  text,
  id,
  className,
}: {
  kind: "why" | "reason";
  text: string | null | undefined;
  id?: string;
  className?: string;
}) {
  if (!text) return null;
  return kind === "why" ? (
    <p
      id={id}
      data-testid="ask-why"
      className="break-words text-sm text-muted-foreground"
    >
      {text}
    </p>
  ) : (
    <p
      data-testid="ask-reason"
      className={cn("break-words text-xs text-muted-foreground", className)}
    >
      <span className="font-medium text-foreground-soft">추천 이유</span> {text}
    </p>
  );
}

/** 추천 이유가 선택지 줄 안에서 차지하는 폭이다. 칩과 타일 사이에서도 한 줄을 다 쓴다 */
export const REASON_SPAN: Record<Exclude<AskLayout, "free">, string> = {
  rows: "",
  chips: "basis-full",
  tiles: "col-span-2",
};

/**
 * 추천 이유를 둘 자리다. 권장 선택지 바로 아래에 보인다(delegated-ask 스펙 DECISION9). 권장은 앞에 모여 있으므로(`orderedOptions`) 마지막
 * 권장 뒤에 둔다. 두 칸 타일은 그 권장이 놓인 줄이 끝난 뒤에 두어 빈칸을 만들지 않는다. 이유나 권장이 없으면 -1 이다
 */
export function reasonIndex(
  question: AskQuestion,
  options: AskOption[],
  layout: AskLayout,
): number {
  if (!question.reason || layout === "free") return -1;
  const last = options.findLastIndex((option) => option.recommended);
  if (last < 0) return -1;
  return layout === "tiles"
    ? Math.min(options.length - 1, last + ((last + 1) % 2))
    : last;
}
