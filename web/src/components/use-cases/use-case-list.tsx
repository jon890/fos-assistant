"use client";

import { cn } from "cn";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { describeFailure } from "@/components/error-message";
import { EmptyState } from "@/components/ui/empty-state";
import { PageFrame } from "@/components/ui/page-frame";
import { ListSkeleton, LoadFailure } from "@/components/ui/page-state";
import { connectRequestText } from "@/lib/connection-filter";
import { PAGE_HEADS } from "@/lib/page-head";
import { fetchUseCases } from "@/lib/use-case-api";
import {
  ALL_CATEGORIES,
  USE_CASE_CATEGORIES,
  caseKey,
  inCategory,
  safeUseCases,
  sendInChat,
  shownCategories,
  startText,
  type CategoryFilter,
  type UseCaseCard,
  type UseCases,
} from "@/lib/use-cases";
import { suggestionsIn } from "@/lib/task-catalog";
import {
  CatalogSections,
  HiddenNotice,
  PickedSuggestions,
} from "./catalog-sections";
import { catalogActions } from "./catalog-actions";
import { UseCaseDetail, type DetailTarget } from "./use-case-detail";
import { CardIcon, CategoryIcon } from "./use-case-look";
import { useTaskCatalog } from "./use-task-catalog";

async function readUseCases(): Promise<UseCases | string> {
  try {
    const response = await fetchUseCases();
    if (!response.ok) return await describeFailure(response);
    return safeUseCases(await response.json());
  } catch {
    return "맡길 일을 읽지 못했어요. 잠시 뒤 다시 시도해 주세요.";
  }
}

/** 카드 단추 안이라 글은 `span` 으로 그린다. 아래 묶음의 카드는 플러그인 이름 대신 「<플러그인> 연결 필요」 를 보인다 */
function CardBody({
  card,
  connectable,
}: {
  card: UseCaseCard;
  connectable: boolean;
}) {
  return (
    <span className="block min-w-0 flex-1">
      <span className="block font-medium break-words">{card.title}</span>
      {card.description ? (
        <span className="mt-1 block text-sm text-muted-foreground">
          {card.description}
        </span>
      ) : null}
      {card.connectorTitle ? (
        <span className="mt-1 block text-xs text-muted-foreground">
          {connectable
            ? `${card.connectorTitle} 연결 필요`
            : card.connectorTitle}
        </span>
      ) : null}
    </span>
  );
}

/** 카드 하나다. 누르면 상세 창이 열린다(task-catalog spec DECISION2). 시작과 연결은 상세 창에서 한다 */
function CaseCard({
  card,
  connectable,
  onOpen,
}: {
  card: UseCaseCard;
  connectable: boolean;
  onOpen(target: DetailTarget): void;
}) {
  return (
    <li
      data-testid={connectable ? "use-case-connectable" : "use-case-available"}
    >
      <button
        type="button"
        aria-haspopup="dialog"
        onClick={() => onOpen({ kind: "template", card, connectable })}
        className="flex h-full w-full items-center gap-3 rounded-md border border-border p-3 text-left hover:bg-accent"
      >
        <CardIcon card={card} />
        <CardBody card={card} connectable={connectable} />
      </button>
    </li>
  );
}

function categoryLabel(filter: CategoryFilter): string {
  if (filter === ALL_CATEGORIES) return "전체";
  return (
    USE_CASE_CATEGORIES.find((category) => category.id === filter)?.label ??
    filter
  );
}

/** 맨 위 가로 칩이다. 칸이 모자라면 옆으로 밀어 본다 */
function CategoryChips({
  categories,
  selected,
  onSelect,
}: {
  categories: CategoryFilter[];
  selected: CategoryFilter;
  onSelect(filter: CategoryFilter): void;
}) {
  return (
    <div
      role="group"
      aria-label="범주"
      className="-mx-1 flex gap-2 overflow-x-auto px-1 pb-1"
    >
      {categories.map((filter) => (
        <button
          key={filter}
          type="button"
          aria-pressed={filter === selected}
          data-testid="use-case-category"
          onClick={() => onSelect(filter)}
          className={cn(
            "flex shrink-0 items-center gap-1.5 rounded-full border px-3 py-1.5 text-sm",
            filter === selected
              ? "border-primary bg-primary text-primary-foreground"
              : "border-border bg-card hover:bg-accent",
          )}
        >
          <CategoryIcon filter={filter} />
          {categoryLabel(filter)}
        </button>
      ))}
    </div>
  );
}

function SectionHead({
  id,
  label,
  count,
}: {
  id: string;
  label: string;
  count: number;
}) {
  return (
    <h2
      id={id}
      className="mb-2 flex items-baseline gap-2 text-sm font-medium text-muted-foreground"
    >
      {label}
      <span className="text-xs font-normal">{count}</span>
    </h2>
  );
}

/**
 * 맡길 일 탭이다(single-chat-ui spec REQ5, task-catalog spec REQ1, REQ2, REQ3). 카드를 누르면 상세 창이 열린다. 위 묶음의
 * 「시작하기」 는 목표 글과 번호 단계(`startText`)를 기본 대화에서 보내고, 아래 묶음의 「연결하기」 는 기본 대화에서 「○○ 연결해 줘」 를 보낸다.
 * 글은 주소에 넣지 않고 탭 사이 저장소로 넘긴다(single-chat-ui design DECISION20). 맨 위 범주 칩으로 두 묶음을 함께 거르고 처음은
 * 「전체」 다(single-chat-ui spec DECISION55).
 *
 * <p>「전체」 에서는 칩 위에 맞춤 카드 두 절(「이어서 하기」, 「비서의 제안」)을 둔다. 범주를 고르면 두 절이 없고 그 범주의 제안 카드가 템플릿 위에
 * 온다(task-catalog spec REQ6, REQ12). 맞춤 카드 읽기가 실패해도 템플릿은 그대로 쓴다(스펙 REQ17).
 */
export function UseCaseList() {
  const router = useRouter();
  const [cases, setCases] = useState<UseCases | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [filter, setFilter] = useState<CategoryFilter>(ALL_CATEGORIES);
  // 창이 닫히는 움직임 동안에도 내용을 그리도록 마지막 카드는 닫은 뒤에도 쥔다.
  const [detail, setDetail] = useState<DetailTarget | null>(null);
  const [detailOpen, setDetailOpen] = useState(false);

  function openDetail(target: DetailTarget) {
    setDetail(target);
    setDetailOpen(true);
  }

  const load = useCallback(() => {
    void readUseCases().then((result) => {
      if (typeof result === "string") setError(result);
      else {
        setCases(result);
        setError(null);
      }
    });
  }, []);
  useEffect(load, [load]);

  function start(card: UseCaseCard) {
    sendInChat(startText(card.prompt, card.steps), router.push);
  }

  /** 아래 묶음의 「연결하기」 는 연결 화면이 아니라 대화에서 「○○ 연결해 줘」 로 간다(chat-service-connection spec DECISION16). */
  function connect(card: UseCaseCard) {
    sendInChat(
      connectRequestText(card.connectorTitle ?? card.connectorId ?? card.title),
      router.push,
    );
  }

  const catalog = useTaskCatalog();
  const actions = catalogActions({
    catalog,
    sendInChat: (text) => sendInChat(text, router.push),
    goToChat: () => router.push("/"),
    closeDetail: () => setDetailOpen(false),
  });

  const resumeCards = catalog.resume ?? [];
  const empty =
    cases !== null &&
    cases.available.length === 0 &&
    cases.connectable.length === 0 &&
    resumeCards.length === 0 &&
    catalog.suggestions.length === 0 &&
    catalog.suggestionState !== "PREPARING";
  const categories =
    cases === null
      ? []
      : shownCategories(
          cases,
          catalog.suggestions.map((card) => card.category),
        );
  // 다시 읽은 뒤 고른 범주의 카드가 없어졌으면 「전체」 로 본다.
  const selected =
    filter !== ALL_CATEGORIES && categories.includes(filter)
      ? filter
      : ALL_CATEGORIES;
  const shown = cases === null ? null : inCategory(cases, selected);
  // 범주를 고르면 두 절이 없고 그 범주의 제안 카드가 템플릿 위에 온다(task-catalog spec REQ12, DECISION17).
  const pickedSuggestions =
    selected === ALL_CATEGORIES
      ? []
      : suggestionsIn(catalog.suggestions, selected);

  return (
    <PageFrame {...PAGE_HEADS.useCases}>
      {error ? (
        <LoadFailure
          message={error}
          onRetry={() => {
            setError(null);
            setCases(null);
            load();
          }}
        />
      ) : cases === null || !catalog.settled ? (
        <ListSkeleton />
      ) : empty ? (
        <EmptyState
          title="아직 보여 드릴 맡길 일이 없어요"
          description="대화에서 비서에게 하고 싶은 일을 그대로 말해 보세요."
        />
      ) : (
        <div className="flex flex-col gap-6">
          {selected === ALL_CATEGORIES ? (
            <CatalogSections
              resume={resumeCards}
              suggestions={catalog.suggestions}
              preparing={catalog.suggestionState === "PREPARING"}
              onOpen={openDetail}
            />
          ) : null}
          {categories.length > 1 ? (
            <CategoryChips
              categories={[ALL_CATEGORIES, ...categories]}
              selected={selected}
              onSelect={setFilter}
            />
          ) : null}
          <PickedSuggestions cards={pickedSuggestions} onOpen={openDetail} />
          {shown && shown.available.length > 0 ? (
            <section aria-labelledby="use-cases-available">
              <SectionHead
                id="use-cases-available"
                label="지금 맡길 수 있어요"
                count={shown.available.length}
              />
              <ul className="grid gap-2 sm:grid-cols-2">
                {shown.available.map((card) => (
                  <CaseCard
                    key={caseKey(card)}
                    card={card}
                    connectable={false}
                    onOpen={openDetail}
                  />
                ))}
              </ul>
            </section>
          ) : null}
          {shown && shown.connectable.length > 0 ? (
            <section aria-labelledby="use-cases-connectable">
              <SectionHead
                id="use-cases-connectable"
                label="연결하면 맡길 수 있어요"
                count={shown.connectable.length}
              />
              <ul className="grid gap-2 sm:grid-cols-2">
                {shown.connectable.map((card) => (
                  <CaseCard
                    key={caseKey(card)}
                    card={card}
                    connectable
                    onOpen={openDetail}
                  />
                ))}
              </ul>
            </section>
          ) : null}
        </div>
      )}
      <UseCaseDetail
        target={detail}
        open={detailOpen}
        onOpenChange={setDetailOpen}
        onStart={start}
        onConnect={connect}
        actions={actions}
      />
      <HiddenNotice shown={catalog.hidden !== null} onUndo={catalog.undo} />
    </PageFrame>
  );
}
