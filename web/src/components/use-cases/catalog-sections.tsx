"use client";

import { useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import {
  SECTION_FIRST,
  resumeDescription,
  type ResumeCard,
  type SuggestionCard,
} from "@/lib/task-catalog";
import type { DetailTarget } from "./use-case-detail";
import { ResumeIcon, SuggestionIcon } from "./use-case-look";

const CARD_BUTTON =
  "flex h-full w-full items-center gap-3 rounded-md border border-border p-3 text-left hover:bg-accent";

function CardText({
  title,
  description,
}: {
  title: string;
  description: string;
}) {
  return (
    <span className="block min-w-0 flex-1">
      <span className="block font-medium break-words">{title}</span>
      {description ? (
        <span className="mt-1 block text-sm break-words text-muted-foreground">
          {description}
        </span>
      ) : null}
    </span>
  );
}

/** 비서의 제안 카드 하나다. 「전체」 의 절과 범주 칩으로 고른 목록 맨 위가 함께 쓴다 */
export function SuggestionItem({
  card,
  onOpen,
}: {
  card: SuggestionCard;
  onOpen(target: DetailTarget): void;
}) {
  return (
    <li data-testid="task-suggestion">
      <button
        type="button"
        aria-haspopup="dialog"
        onClick={() => onOpen({ kind: "suggestion", card })}
        className={CARD_BUTTON}
      >
        <SuggestionIcon category={card.category} />
        <CardText title={card.title} description={card.description} />
      </button>
    </li>
  );
}

function ResumeItem({
  card,
  now,
  onOpen,
}: {
  card: ResumeCard;
  now: number;
  onOpen(target: DetailTarget): void;
}) {
  return (
    <li data-testid="task-resume">
      <button
        type="button"
        aria-haspopup="dialog"
        onClick={() => onOpen({ kind: "resume", card })}
        className={CARD_BUTTON}
      >
        <ResumeIcon />
        <CardText
          title={card.title}
          description={resumeDescription(card, now)}
        />
      </button>
    </li>
  );
}

/** 절 하나다. 처음 3장을 보이고 나머지는 「더 보기」 로 편다(스펙 REQ6, DECISION9) */
function Section<T>({
  id,
  label,
  items,
  render,
}: {
  id: string;
  label: string;
  items: readonly T[];
  render(item: T): ReactNode;
}) {
  const [open, setOpen] = useState(false);
  const shown = open ? items : items.slice(0, SECTION_FIRST);
  const rest = items.length - shown.length;
  return (
    <section aria-labelledby={id} data-testid={id}>
      <h2 id={id} className="mb-2 text-sm font-medium text-muted-foreground">
        {label}
      </h2>
      <ul className="grid gap-2 sm:grid-cols-2">{shown.map(render)}</ul>
      {rest > 0 ? (
        <Button
          type="button"
          variant="ghost"
          className="mt-1 min-h-11 w-full sm:w-auto"
          onClick={() => setOpen(true)}
        >
          더 보기 {rest}
        </Button>
      ) : null}
    </section>
  );
}

/**
 * 「전체」 에서 템플릿 위에 놓는 두 절이다(task-catalog spec REQ6, DECISION7). 맨 위가 「이어서 하기」, 그 아래가 「비서의 제안」 이다.
 * 카드가 없는 절은 머리도 그리지 않는다. 제안을 고르는 중이면 그 절 자리에 한 줄을 보인다(스펙 DECISION28).
 */
export function CatalogSections({
  resume,
  suggestions,
  preparing,
  onOpen,
}: {
  resume: readonly ResumeCard[];
  suggestions: readonly SuggestionCard[];
  preparing: boolean;
  onOpen(target: DetailTarget): void;
}) {
  // 설명의 「오늘」, 「어제」 는 탭을 그린 때를 기준으로 한다.
  const [now] = useState(() => Date.now());
  return (
    <>
      {resume.length > 0 ? (
        <Section
          id="task-catalog-resume"
          label="이어서 하기"
          items={resume}
          render={(card) => (
            <ResumeItem key={card.id} card={card} now={now} onOpen={onOpen} />
          )}
        />
      ) : null}
      {suggestions.length > 0 ? (
        <Section
          id="task-catalog-suggestions"
          label="비서의 제안"
          items={suggestions}
          render={(card) => (
            <SuggestionItem key={card.id} card={card} onOpen={onOpen} />
          )}
        />
      ) : preparing ? (
        <p
          role="status"
          data-testid="task-suggestions-preparing"
          className="text-sm text-muted-foreground"
        >
          비서가 제안을 고르는 중이에요
        </p>
      ) : null}
    </>
  );
}

/**
 * 숨긴 직후 화면 아래 「숨겼어요」 와 「되돌리기」 다(task-catalog spec REQ14, DECISION15). 목록 스크롤 칸 아래에 붙어 탭 바를 덮지 않는다.
 * 몇 초 뒤 사라지면 되돌릴 수 없다.
 */
export function HiddenNotice({
  shown,
  onUndo,
}: {
  shown: boolean;
  onUndo(): void;
}) {
  return (
    <div
      role="status"
      className="pointer-events-none sticky bottom-3 z-10 mt-4 flex justify-center empty:hidden"
    >
      {shown ? (
        <div
          data-testid="task-catalog-hidden"
          className="pointer-events-auto flex max-w-full items-center gap-3 rounded-full border border-border bg-card py-1 pr-1 pl-4 text-sm shadow-md"
        >
          <span>숨겼어요</span>
          <Button
            type="button"
            variant="ghost"
            className="min-h-11 shrink-0"
            onClick={onUndo}
          >
            되돌리기
          </Button>
        </div>
      ) : null}
    </div>
  );
}

/** 범주 칩으로 고른 그 범주의 제안 카드다. 절 머리 없이 템플릿 위에 놓는다(task-catalog spec REQ12) */
export function PickedSuggestions({
  cards,
  onOpen,
}: {
  cards: readonly SuggestionCard[];
  onOpen(target: DetailTarget): void;
}) {
  if (cards.length === 0) return null;
  return (
    <ul aria-label="비서의 제안" className="grid gap-2 sm:grid-cols-2">
      {cards.map((card) => (
        <SuggestionItem key={card.id} card={card} onOpen={onOpen} />
      ))}
    </ul>
  );
}
