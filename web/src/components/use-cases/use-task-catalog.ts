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

/**
 * 숨긴 카드 하나와 그 자리, 보낸 숨기기 요청이다. 화면 아래 안내가 「되돌리기」 로 제자리에 돌린다. 서버의 되돌리기는 숨김 기록이 있을 때만
 * 적으므로, 되돌리기 요청은 숨기기 요청이 끝난 뒤에 보낸다
 */
export type Hidden = HideTarget & { index: number; request: Promise<boolean> };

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
  /**
   * 처음 그릴 준비가 됐다. 이어서 하기와 첫 준비 응답이 왔거나 잠시 기다렸다. 템플릿이 먼저 그려지고 절이 늦게 끼어 목록이 밀리지 않게 한다
   * (rule-69). 늦은 응답은 기다리지 않아 템플릿이 막히지 않는다(스펙 REQ17)
   */
  settled: boolean;
};

/** 처음 그릴 때 맞춤 카드 응답을 기다리는 상한이다 */
const SETTLE_LIMIT_MS = 1_500;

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
  const [prepared, setPrepared] = useState(false);
  const [waited, setWaited] = useState(false);

  useEffect(() => {
    const timer = window.setTimeout(() => setWaited(true), SETTLE_LIMIT_MS);
    return () => window.clearTimeout(timer);
  }, []);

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
    void prepareSuggestions().then((first) => {
      setPrepared(true);
      apply(first.state, first.cards);
    });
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

  /** 숨긴 카드를 제자리에 돌린다. 이미 있으면 그대로다 */
  const putBackCard = useCallback((entry: Hidden) => {
    if (entry.kind === "resume")
      setResume((cards) => putBack(cards ?? [], entry.card, entry.index));
    else setSuggestions((cards) => putBack(cards, entry.card, entry.index));
  }, []);

  const hide = useCallback(
    (target: HideTarget) => {
      const id = target.card.id;
      // 목록에서 이미 빠진 카드(풀린 일, 그날 없는 제안)는 숨길 것도 되돌릴 자리도 없다.
      const listed =
        target.kind === "resume"
          ? (latest.current.resume ?? []).some((card) => card.id === id)
          : latest.current.suggestions.some((card) => card.id === id);
      if (!listed) return;
      const request = hideCard(target.kind, id, crypto.randomUUID());
      let entry: Hidden;
      if (target.kind === "resume") {
        const cards = latest.current.resume ?? [];
        const index = cards.findIndex((card) => card.id === id);
        entry = { ...target, index, request };
        setResume(cards.filter((card) => card.id !== id));
      } else {
        const cards = latest.current.suggestions;
        const index = cards.findIndex((card) => card.id === id);
        entry = { ...target, index, request };
        setSuggestions(cards.filter((card) => card.id !== id));
      }
      setHidden(entry);
      window.clearTimeout(undoTimer.current);
      undoTimer.current = window.setTimeout(() => setHidden(null), UNDO_MS);
      // 숨기지 못했으면 카드를 제자리에 돌리고 안내를 지운다. 서버에는 숨김이 없어 다음에 열어도 보인다.
      void request.then((ok) => {
        if (ok) return;
        putBackCard(entry);
        setHidden((current) => (current === entry ? null : current));
      });
    },
    [putBackCard],
  );

  const undo = useCallback(() => {
    const current = latest.current.hidden;
    window.clearTimeout(undoTimer.current);
    setHidden(null);
    if (current === null) return;
    putBackCard(current);
    // 숨김이 적힌 뒤에 되돌린다. 숨기기가 실패했으면 되돌릴 것이 없다.
    void current.request.then(async (ok) => {
      if (!ok || (await restoreCard(current.kind, current.card.id))) return;
      // 되돌리지 못했으면 서버에는 숨김이 남았다. 화면도 숨긴 상태로 맞추고 안내를 다시 띄워 다시 누를 수 있게 한다.
      const id = current.card.id;
      if (current.kind === "resume")
        setResume((cards) => cards?.filter((card) => card.id !== id) ?? cards);
      else setSuggestions((cards) => cards.filter((card) => card.id !== id));
      setHidden(current);
      window.clearTimeout(undoTimer.current);
      undoTimer.current = window.setTimeout(() => setHidden(null), UNDO_MS);
    });
  }, [putBackCard]);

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
    settled: waited || (resume !== null && prepared),
  };
}
