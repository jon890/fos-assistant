import { useEffect, useState } from "react";

/** 켜 있는 동안 1분마다 지금 시각을 새로 읽는다. 카드의 「N분째」 를 다시 그리려는 것이다 */
export function useMinuteClock(enabled: boolean, startedAt?: string): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!enabled) return;
    const start = startedAt ? Date.parse(startedAt) : NaN;
    let timer: number;
    // 카드를 연 시각과 맡긴 시각이 달라도 경과 분이 바뀌는 순간에 다시 그린다.
    const tick = () => {
      window.clearTimeout(timer);
      const current = Date.now();
      setNow(current);
      const offset = Number.isFinite(start)
        ? Math.max(0, current - start) % 60_000
        : 0;
      timer = window.setTimeout(tick, 60_000 - offset);
    };
    tick();
    document.addEventListener("visibilitychange", tick);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", tick);
    };
  }, [enabled, startedAt]);
  return now;
}
