/**
 * 할 일 화면 「추천」 탭의 비서의 제안 카드다(task-catalog design 「제안의 하루와 상태(PR3)」, 「할 일 화면의 두 탭(PR9)」). 응답을 계약대로
 * 읽고 카드 글과 범주를 정한다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 만 쓴다(rule-59).
 */
import {
  ALL_CATEGORIES,
  categoryOfName,
  type CategoryFilter,
} from "./use-cases.ts";

/** 「비서의 제안」 카드다. 글은 모델이 쓴 값이라 화면은 글로만 그린다 */
export type SuggestionCard = {
  id: string;
  title: string;
  description: string;
  /** 근거 사실 한 줄이다. 근거 없이 저장한 옛 제안은 null 이다 */
  evidence: string | null;
  goal: string;
  steps: string[];
  category: string;
};

export type SuggestionState = "NONE" | "PREPARING" | "READY";

export type Suggestions = { state: SuggestionState; cards: SuggestionCard[] };

/** 「전체」 의 제안 묶음이 처음 보이는 장 수다(스펙 DECISION9, DECISION58). 나머지는 「더 보기」 로 편다 */
export const SECTION_FIRST = 3;
/** 고르는 중이면 상태만 다시 읽는 간격과 그만 읽는 때다(설계 「제안의 하루와 상태(PR3)」) */
export const SUGGESTION_POLL_MS = 5_000;
export const SUGGESTION_POLL_LIMIT_MS = 5 * 60_000;
/** 카드가 이만큼 화면에 머물러야 보인 것으로 센다. 지나치며 스친 카드를 세지 않고 함께 보인 카드를 한 번에 보낸다 */
export const SEEN_SETTLE_MS = 300;
/** 숨긴 뒤 「되돌리기」 를 보이는 시간이다(스펙 DECISION15) */
export const UNDO_MS = 6_000;

function text(value: unknown): string | null {
  return typeof value === "string" && value.trim() !== "" ? value : null;
}

function row(value: unknown): Record<string, unknown> | null {
  return value && typeof value === "object" && !Array.isArray(value)
    ? (value as Record<string, unknown>)
    : null;
}

function list(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function safeSuggestion(value: unknown): SuggestionCard | null {
  const item = row(value);
  if (item === null) return null;
  const id = text(item.id);
  const title = text(item.title);
  const goal = text(item.goal);
  if (id === null || title === null || goal === null) return null;
  return {
    id,
    title,
    description: text(item.description) ?? "",
    evidence: text(item.evidence),
    goal,
    steps: list(item.steps)
      .map(text)
      .filter((step): step is string => step !== null)
      .map((step) => step.trim()),
    category: text(item.category) ?? "other",
  };
}

/** 제안 응답을 읽는다. 모르는 상태는 보일 것이 없는 `NONE` 이고, 카드는 `READY` 일 때만 둔다 */
export function safeSuggestions(value: unknown): Suggestions {
  const item = row(value);
  const state = item?.state;
  if (state === "PREPARING") return { state, cards: [] };
  if (state !== "READY") return { state: "NONE", cards: [] };
  const cards = list(item?.cards)
    .map(safeSuggestion)
    .filter((card): card is SuggestionCard => card !== null);
  return cards.length > 0 ? { state, cards } : { state: "NONE", cards: [] };
}

/** 범주 칩으로 고른 제안 카드다. 「전체」 면 모두다 */
export function suggestionsIn(
  cards: readonly SuggestionCard[],
  filter: CategoryFilter,
): SuggestionCard[] {
  if (filter === ALL_CATEGORIES) return [...cards];
  return cards.filter((card) => categoryOfName(card.category) === filter);
}

/** 「이런 건 빼 줘」 가 기본 대화에 보내는 글이다. 무엇을 언제까지 뺄지는 비서가 말뜻으로 정한다(custom-suggestion spec REQ5, REQ6) */
export function excludeText(card: SuggestionCard): string {
  return `「${card.title}」 같은 제안은 빼 줘`;
}

/** 숨긴 카드를 원래 자리에 되돌린다. 이미 있으면 그대로다 */
export function putBack<T extends { id: string }>(
  cards: readonly T[],
  card: T,
  index: number,
): T[] {
  if (cards.some((item) => item.id === card.id)) return [...cards];
  const next = [...cards];
  next.splice(Math.min(Math.max(index, 0), next.length), 0, card);
  return next;
}

/**
 * 대기 카드의 「이어 하기」 가 살아 있는 카드(`LIVE`)를 받으면 그 결과를 기본 대화에 넘기는 탭 사이 저장소의 이름이다. 대화 화면이 처음 읽기를 마친 뒤
 * 꺼내 지우고 브리핑의 [이어 하기] 와 같은 함수로 그 카드로 간다.
 */
export const CATALOG_RESUME_KEY = "task-catalog-resume";
