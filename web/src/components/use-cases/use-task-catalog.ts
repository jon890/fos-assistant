"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import {
  fetchResumeCards,
  fetchSuggestions,
  hideCard,
  prepareSuggestions,
  restoreCard,
} from "@/lib/task-catalog-api";
import {
  SUGGESTION_POLL_LIMIT_MS,
  SUGGESTION_POLL_MS,
  UNDO_MS,
  putBack,
  type ResumeCard,
  type SuggestionCard,
  type SuggestionState,
} from "@/lib/task-catalog";

/** 숨길 카드다 */
export type HideTarget =
  | { kind: "resume"; card: ResumeCard }
  | { kind: "suggestion"; card: SuggestionCard };

/** 숨긴 카드 하나와 그 자리다. 화면 아래 안내가 「되돌리기」 로 제자리에 돌린다 */
export type Hidden = HideTarget & { index: number };

export type TaskCatalog = {
  /** 읽기 전이면 null 이다. 읽지 못했으면 빈 목록이라 절이 없다(스펙 REQ17) */
  resume: ResumeCard[] | null;
  suggestionState: SuggestionState;
  suggestions: SuggestionCard[];
  /** 숨긴 직후 되돌릴 수 있는 카드다. 몇 초 뒤 null 이 된다 */
  hidden: Hidden | null;
  hide(target: HideTarget): void;
  undo(): void;
  /** 시작한 제안을 목록에서 뺀다. 서버도 시작 사건으로 뺀다(스펙 REQ15) */
  drop(id: string): void;
  reloadResume(): void;
};

/**
 * 맡길 일 탭의 맞춤 카드 상태다(task-catalog design 「제안의 하루와 상태(PR3)」, 「숨기기와 시작 기록(PR3)」).
 *
 * <p>「이어서 하기」 는 탭을 열 때 한 번 읽는다. 제안은 준비 요청을 한 번 보내고, `PREPARING` 이면 상태만 5초마다 다시 읽다가 `READY` 나
 * `NONE` 이 오거나 5분이 지나면 멈춘다. 다시 읽기는 실행을 열지 않는다. 숨기기는 카드를 바로 빼고 요청을 보내며, 안내가 떠 있는 동안
 * 「되돌리기」 가 같은 자리에 돌려놓고 되돌리기 요청을 보낸다.
 */
export function useTaskCatalog(): TaskCatalog {
  const [resume, setResume] = useState<ResumeCard[] | null>(null);
  const [suggestionState, setSuggestionState] =
    useState<SuggestionState>("NONE");
  const [suggestions, setSuggestions] = useState<SuggestionCard[]>([]);
  const [hidden, setHidden] = useState<Hidden | null>(null);
  const undoTimer = useRef<number | undefined>(undefined);

  const reloadResume = useCallback(() => {
    void fetchResumeCards().then(setResume);
  }, []);

  useEffect(() => {
    reloadResume();
  }, [reloadResume]);

  useEffect(() => {
    let stopped = false;
    let timer: number | undefined;
    const startedAt = Date.now();
    const apply = (state: SuggestionState, cards: SuggestionCard[]) => {
      if (stopped) return;
      setSuggestionState(state);
      setSuggestions(cards);
      if (state !== "PREPARING") return;
      if (Date.now() - startedAt >= SUGGESTION_POLL_LIMIT_MS) {
        // 5분이 지나도 고르는 중이면 그만 읽고 줄을 지운다. 다시 열면 준비 요청이 다시 본다.
        setSuggestionState("NONE");
        return;
      }
      timer = window.setTimeout(() => {
        void fetchSuggestions().then((next) => apply(next.state, next.cards));
      }, SUGGESTION_POLL_MS);
    };
    void prepareSuggestions().then((first) => apply(first.state, first.cards));
    return () => {
      stopped = true;
      window.clearTimeout(timer);
    };
  }, []);

  useEffect(() => () => window.clearTimeout(undoTimer.current), []);

  // 숨기기와 되돌리기가 지금 목록과 안내를 읽는다. 상태 갱신 함수 안에서 요청을 보내지 않으려는 것이다.
  const latest = useRef({ resume, suggestions, hidden });
  useEffect(() => {
    latest.current = { resume, suggestions, hidden };
  });

  const hide = useCallback((target: HideTarget) => {
    const id = target.card.id;
    let entry: Hidden;
    if (target.kind === "resume") {
      const cards = latest.current.resume ?? [];
      entry = { ...target, index: cards.findIndex((card) => card.id === id) };
      setResume(cards.filter((card) => card.id !== id));
    } else {
      const cards = latest.current.suggestions;
      entry = { ...target, index: cards.findIndex((card) => card.id === id) };
      setSuggestions(cards.filter((card) => card.id !== id));
    }
    void hideCard(target.kind, id, crypto.randomUUID());
    setHidden(entry);
    window.clearTimeout(undoTimer.current);
    undoTimer.current = window.setTimeout(() => setHidden(null), UNDO_MS);
  }, []);

  const undo = useCallback(() => {
    const current = latest.current.hidden;
    window.clearTimeout(undoTimer.current);
    setHidden(null);
    if (current === null) return;
    if (current.kind === "resume")
      setResume((cards) => putBack(cards ?? [], current.card, current.index));
    else setSuggestions((cards) => putBack(cards, current.card, current.index));
    void restoreCard(current.kind, current.card.id);
  }, []);

  const drop = useCallback((id: string) => {
    setSuggestions((cards) => cards.filter((card) => card.id !== id));
  }, []);

  return {
    resume,
    suggestionState,
    suggestions,
    hidden,
    hide,
    undo,
    drop,
    reloadResume,
  };
}
