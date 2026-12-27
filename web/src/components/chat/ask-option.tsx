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

/**
 * 선택지 모양마다 감싸는 줄과 한 칸의 모양이다. 마우스로 누르는 화면에서만 보이는 높이를 줄이고,
 * 누르는 자리는 `touch-area` 가 44px 로 지킨다. 넓힌 자리가 이웃을 덮지 않게 간격을 8px 아래로 줄이지 않는다.
 * 칩의 모서리는 `rounded-full` 이 아니다. 긴 이름이 여러 줄이 되면 반지름이 높이를 따라 커져 글자가 모서리 밖으로 나간다.
 */
export const LAYOUT_CLASSES: Record<
  Exclude<AskLayout, "free">,
  { list: string; option: string }
> = {
  rows: {
    list: "flex flex-col gap-2",
    option:
      "flex items-start gap-3 rounded-md px-3 py-2.5 text-left pointer-fine:py-2",
  },
  chips: {
    list: "flex flex-wrap gap-2",
    option:
      "inline-flex max-w-full items-center gap-1.5 rounded-2xl px-4 py-2 text-left pointer-fine:px-3 pointer-fine:py-1",
  },
};

/**
 * 선택지 한 칸의 모양이다. 고른 칸은 색과 함께 테두리와 체크 표시로도 구분한다(스펙 REQ3).
 * 흐린 칸은 답한 사이트 변경 카드의 고르지 않은 칸이다. 비활성 요소라 대비 기준에서 빠진다(설계 DECISION7).
 */
export function optionClass({
  layout,
  selected,
  dimmed = false,
}: {
  layout: Exclude<AskLayout, "free">;
  selected: boolean;
  dimmed?: boolean;
}) {
  return cn(
    "touch-area relative min-h-11 min-w-0 pointer-fine:min-h-9 cursor-pointer border text-sm outline-none transition-colors duration-fast",
    "focus-visible:ring-3 focus-visible:ring-ring/50 has-[:focus-visible]:ring-3 has-[:focus-visible]:ring-ring/50",
    "disabled:cursor-default has-[:disabled]:cursor-default",
    LAYOUT_CLASSES[layout].option,
    selected
      ? "border-primary bg-primary-soft text-primary-soft-foreground"
      : "border-border bg-background text-foreground enabled:hover:bg-accent has-[:enabled]:hover:bg-accent",
    dimmed && "opacity-75",
  );
}

export function OptionFace({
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
        layout === "chips" ? "text-base" : "text-lg",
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
            // 저장 선택지는 저장할 글을 여러 줄로 보인다. 줄을 접거나 자르지 않는다.
            // 고른 선택지는 옅은 주색 바탕이라 보조 글자 대신 foreground-soft 로 쓴다(4.5:1).
            <span
              className={cn(
                "block break-words whitespace-pre-line text-xs",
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
  return (
    <>
      {emoji}
      <span className="min-w-0 break-words font-medium">{option.label}</span>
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

/** 선택지 뒤에 이어 놓는 「직접 입력」 칸이다. 선택지와 같은 모양이고 점선 테두리로만 구분한다. 빠른 답 카드에서는 누르면 입력칸과 보내기 단추가 열린다. */
export function CustomChoice({
  layout,
  quick,
  type,
  name,
  selected,
  onToggle,
}: {
  layout: Exclude<AskLayout, "free">;
  quick: boolean;
  type: "checkbox" | "radio";
  name: string;
  selected: boolean;
  onToggle(): void;
}) {
  const className = cn(
    optionClass({ layout, selected }),
    "items-center border-dashed",
    layout === "rows" && "self-start",
    !selected && "border-input",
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
