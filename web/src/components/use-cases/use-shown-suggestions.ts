"use client";

import { useCallback, useEffect, useRef, type RefObject } from "react";
import { recordShownSuggestions } from "@/lib/task-catalog-api";
import { SEEN_SETTLE_MS } from "@/lib/task-catalog";

/** 카드의 반이 보여야 보인 것으로 센다 */
const VISIBLE_RATIO = 0.5;

/**
 * 화면에 보인 제안의 번호를 서버에 적는다(custom-suggestion design 「본 기록」). 이 화면을 연 동안 카드마다 한 번 보낸다. 적지 못했으면 알리지
 * 않고, 그 카드가 다시 보일 때 다시 보낸다. 같은 날의 중복은 서버가 한 줄로 합친다.
 */
export function useShownReport(): (ids: string[]) => void {
  const reported = useRef(new Set<string>());
  return useCallback((ids: string[]) => {
    const fresh = ids.filter((id) => !reported.current.has(id));
    if (fresh.length === 0) return;
    fresh.forEach((id) => reported.current.add(id));
    void recordShownSuggestions(fresh).then((ok) => {
      if (!ok) fresh.forEach((id) => reported.current.delete(id));
    });
  }, []);
}

/**
 * 목록의 카드(`data-suggestion-id`)가 실제로 보이는 자리에 들어와 잠시 머물면 그때 보이는 번호를 모아 `report` 에 넘긴다. 다른 탭이나 가려진
 * 화면에 있는 동안은 넘기지 않고, 화면이 다시 보이면 이어서 본다.
 */
export function useVisibleSuggestions(
  listRef: RefObject<HTMLElement | null>,
  ids: readonly string[],
  report: (ids: string[]) => void,
): void {
  const shownIds = ids.join(",");
  useEffect(() => {
    const list = listRef.current;
    if (list === null) return;
    const inView = new Set<string>();
    let timer: number | undefined;
    const settle = () => {
      window.clearTimeout(timer);
      timer = window.setTimeout(() => {
        if (document.visibilityState === "visible" && inView.size > 0)
          report([...inView]);
      }, SEEN_SETTLE_MS);
    };
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          const id = (entry.target as HTMLElement).dataset.suggestionId;
          if (id === undefined) continue;
          if (entry.intersectionRatio >= VISIBLE_RATIO) inView.add(id);
          else inView.delete(id);
        }
        settle();
      },
      { threshold: VISIBLE_RATIO },
    );
    list
      .querySelectorAll("[data-suggestion-id]")
      .forEach((item) => observer.observe(item));
    document.addEventListener("visibilitychange", settle);
    return () => {
      window.clearTimeout(timer);
      observer.disconnect();
      document.removeEventListener("visibilitychange", settle);
    };
  }, [listRef, shownIds, report]);
}
