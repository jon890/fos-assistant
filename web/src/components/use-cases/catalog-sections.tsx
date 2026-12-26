"use client";

import { useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { SECTION_FIRST, type SuggestionCard } from "@/lib/task-catalog";
import type { DetailTarget } from "./use-case-detail";
import { SuggestionIcon } from "./use-case-look";
import { useVisibleSuggestions } from "./use-shown-suggestions";

/** 비서의 제안 카드 하나다 */
function SuggestionItem({
  card,
  onOpen,
}: {
  card: SuggestionCard;
  onOpen(target: DetailTarget): void;
}) {
  return (
    <li data-testid="task-suggestion" data-suggestion-id={card.id}>
      <button
        type="button"
        aria-haspopup="dialog"
        onClick={() => onOpen({ kind: "suggestion", card })}
        className="flex h-full w-full items-center gap-3 rounded-md border border-border p-3 text-left hover:bg-accent"
      >
        <SuggestionIcon category={card.category} />
        <span className="block min-w-0 flex-1">
          <span className="block font-medium break-words">{card.title}</span>
          {card.description ? (
            <span className="mt-1 block text-sm break-words text-muted-foreground">
              {card.description}
            </span>
          ) : null}
        </span>
      </button>
    </li>
  );
}

/**
 * 「추천」 탭 위 묶음 「비서의 제안」 이다(task-catalog spec REQ30, REQ31, DECISION58). 「전체」 에서는 처음 3장을 보이고 나머지는 「더 보기」
 * 로 편다. 범주 칩을 골랐으면(`all`) 그 범주의 제안을 모두 보인다. 카드가 없으면 머리도 그리지 않고, 제안을 고르는 중이면 그 자리에 한 줄을
 * 보인다(스펙 DECISION28). 실제로 보인 카드의 번호를 `onShown` 에 넘긴다. 「더 보기」 뒤의 카드는 편 다음에 넘긴다.
 */
export function SuggestionSection({
  cards,
  all,
  preparing,
  onOpen,
  onShown,
}: {
  cards: readonly SuggestionCard[];
  all: boolean;
  preparing: boolean;
  onOpen(target: DetailTarget): void;
  onShown(ids: string[]): void;
}) {
  const [open, setOpen] = useState(false);
  const listRef = useRef<HTMLUListElement>(null);
  const shown = open || all ? cards : cards.slice(0, SECTION_FIRST);
  useVisibleSuggestions(
    listRef,
    shown.map((card) => card.id),
    onShown,
  );
  if (cards.length === 0)
    return preparing ? (
      <p
        role="status"
        data-testid="task-suggestions-preparing"
        className="text-sm text-muted-foreground"
      >
        비서가 제안을 고르는 중이에요
      </p>
    ) : null;
  const rest = cards.length - shown.length;
  return (
    <section
      aria-labelledby="task-catalog-suggestions"
      data-testid="task-catalog-suggestions"
    >
      <h2
        id="task-catalog-suggestions"
        className="mb-2 text-sm font-medium text-muted-foreground"
      >
        비서의 제안
      </h2>
      <ul ref={listRef} className="grid gap-2 sm:grid-cols-2">
        {shown.map((card) => (
          <SuggestionItem key={card.id} card={card} onOpen={onOpen} />
        ))}
      </ul>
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
 * 숨긴 직후 화면 아래 「숨겼어요」 와 「되돌리기」 다(task-catalog spec REQ14, DECISION15). 떠 있는 메뉴 바로 위에 붙어 메뉴를 덮지 않는다.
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
      className="pointer-events-none sticky bottom-[calc(var(--menu-bottom)+0.75rem)] z-10 mt-4 flex justify-center empty:hidden"
    >
      {shown ? (
        <div
          data-testid="task-catalog-hidden"
          className="pointer-events-auto flex max-w-full items-center gap-3 rounded-full border border-border bg-popover py-1 pr-1 pl-4 text-sm shadow-float"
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
