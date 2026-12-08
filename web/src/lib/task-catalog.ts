/**
 * 맡길 일 탭의 맞춤 카드다(task-catalog design 「이어서 하기 원본(PR3)」, 「제안의 하루와 상태(PR3)」). 응답을 계약대로 읽고 카드 글과 범주를 정한다.
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 만 쓴다(rule-59).
 */
import {
  ALL_CATEGORIES,
  categoryOfName,
  type CategoryFilter,
} from "./use-cases.ts";
import { serviceLocalDateTime } from "../../packages/shared/src/lib/service-time.ts";

/** 「이어서 하기」 카드다. 글은 사용자 글이나 모델이 쓴 값일 수 있어 화면은 글로만 그린다 */
export type ResumeCard = {
  /** 대표 멈춤 열쇠다. 이어 하기와 숨기기가 보낸다 */
  id: string;
  title: string;
  /** 멈춘 자리다. 모르면 빈 글이다 */
  waitingFor: string;
  stoppedAt: string;
};

/** 「비서의 제안」 카드다. 글은 모델이 쓴 값이라 화면은 글로만 그린다 */
export type SuggestionCard = {
  id: string;
  title: string;
  description: string;
  goal: string;
  steps: string[];
  category: string;
};

export type SuggestionState = "NONE" | "PREPARING" | "READY";

export type Suggestions = { state: SuggestionState; cards: SuggestionCard[] };

/** 절마다 처음 보이는 장 수다(스펙 DECISION9). 나머지는 「더 보기」 로 편다 */
export const SECTION_FIRST = 3;
/** 고르는 중이면 상태만 다시 읽는 간격과 그만 읽는 때다(설계 「제안의 하루와 상태(PR3)」) */
export const SUGGESTION_POLL_MS = 5_000;
export const SUGGESTION_POLL_LIMIT_MS = 5 * 60_000;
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

function safeResumeCard(value: unknown): ResumeCard | null {
  const item = row(value);
  if (item === null) return null;
  const id = text(item.id);
  const title = text(item.title);
  const stoppedAt = text(item.stoppedAt);
  if (id === null || title === null || stoppedAt === null) return null;
  if (Number.isNaN(Date.parse(stoppedAt))) return null;
  return {
    id,
    title,
    waitingFor: text(item.waitingFor)?.trim() ?? "",
    stoppedAt,
  };
}

/** 「이어서 하기」 응답을 읽는다. 모양이 틀린 카드는 버린다 */
export function safeResumeCards(value: unknown): ResumeCard[] {
  return list(row(value)?.cards)
    .map(safeResumeCard)
    .filter((card): card is ResumeCard => card !== null);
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

/**
 * 멈춘 날 말이다. 서비스 시간대 달력으로 오늘, 어제, 그저께, 그 앞은 「12월 2일에」 다. 브리핑 이어 하기의 다시 시키는 글과 같은 규칙이다
 * (`BriefingResume.day`).
 */
export function stopDay(stoppedAt: string, now: number): string {
  // 서비스 시간대의 날짜(YYYY-MM-DD)만 잘라 달력 날짜끼리 비교한다.
  const date = (at: number) => serviceLocalDateTime(new Date(at)).slice(0, 10);
  const day = (at: number) => Date.parse(`${date(at)}T00:00:00Z`);
  const stopped = Date.parse(stoppedAt);
  const days = Math.round((day(now) - day(stopped)) / 86_400_000);
  if (days <= 0) return "오늘";
  if (days === 1) return "어제";
  if (days === 2) return "그저께";
  const [, month, dayOfMonth] = date(stopped).split("-").map(Number);
  return `${month}월 ${dayOfMonth}일에`;
}

function hasFinalConsonant(word: string): boolean {
  const code = word.charCodeAt(word.length - 1) - 0xac00;
  return code >= 0 && code <= 11171 && code % 28 !== 0;
}

/** 「이어서 하기」 카드의 설명이다. 「<멈춘 자리>을 기다리다 <날> 멈췄어요」 이고, 멈춘 자리를 모르면 「<날> 멈췄어요」 다 */
export function resumeDescription(card: ResumeCard, now: number): string {
  const day = stopDay(card.stoppedAt, now);
  const place = card.waitingFor;
  if (place === "") return `${day} 멈췄어요`;
  const particle = hasFinalConsonant(place) ? "을" : "를";
  return `${place}${particle} 기다리다 ${day} 멈췄어요`;
}

/** 범주 칩으로 고른 제안 카드다. 「전체」 면 모두다 */
export function suggestionsIn(
  cards: readonly SuggestionCard[],
  filter: CategoryFilter,
): SuggestionCard[] {
  if (filter === ALL_CATEGORIES) return [...cards];
  return cards.filter((card) => categoryOfName(card.category) === filter);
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
 * 탭의 「이어 하기」 가 살아 있는 카드(`LIVE`)를 받으면 그 결과를 기본 대화에 넘기는 탭 사이 저장소의 이름이다. 대화 화면이 처음 읽기를 마친 뒤
 * 꺼내 지우고 브리핑의 [이어 하기] 와 같은 함수로 그 카드로 간다.
 */
export const CATALOG_RESUME_KEY = "task-catalog-resume";
