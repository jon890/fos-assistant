"use client";

import type { ReactNode } from "react";
import { Check } from "lucide-react";
import { cn } from "cn";
import type { AskLayout, AskOption } from "@/lib/ask";

/*
 * 선택 카드(`ask-card.tsx`)의 선택지 한 칸과 「직접 입력」 칸의 모양이다. 카드가 상태와 보내기를 갖고, 이 파일은 그리기만 한다.
 */

/**
 * 빠른 답이 아닌 카드의 radio 와 checkbox 다. 보이지 않게 칸 전체를 덮어, 칸 어디를 눌러도 입력이 그 누름을 받는다.
 * 모양은 감싼 label 이 그린다. 화면 밖으로 감추면(`sr-only`) 누른 자리를 칸 안의 글자가 먼저 받는다.
 */
export const COVER_INPUT =
  "absolute inset-0 z-10 m-0 size-full cursor-pointer appearance-none opacity-0 disabled:cursor-default";

/** 선택지 모양마다 감싸는 줄과 한 칸의 모양이다. */
export const LAYOUT_CLASSES: Record<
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

/**
 * 선택지 한 칸의 모양이다. 고른 칸은 색과 함께 테두리와 체크 표시로도 구분한다(스펙 REQ3).
 * 흐린 칸은 답한 카드의 고르지 않은 칸이다. 비활성 요소라 대비 기준에서 빠진다(설계 DECISION7).
 */
export function optionClass({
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
    dimmed && "opacity-75",
    wide && "col-span-2",
  );
}

export function OptionFace({
  option,
  layout,
  selected,
  showCheck,
  dimmed,
}: {
  option: AskOption;
  layout: Exclude<AskLayout, "free">;
  selected: boolean;
  showCheck: boolean;
  dimmed: boolean;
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
                dimmed
                  ? "text-foreground"
                  : selected
                    ? "text-foreground-soft"
                    : "text-muted-foreground",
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
export function CustomChoice({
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
    dimmed && "opacity-75",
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
