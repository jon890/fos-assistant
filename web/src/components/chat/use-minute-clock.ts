import { useEffect, useState } from "react";

/** 켜 있는 동안 1분마다 지금 시각을 새로 읽는다. 카드의 「N분째」 를 다시 그리려는 것이다 */
export function useMinuteClock(enabled: boolean): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!enabled) return;
    const timer = window.setInterval(() => setNow(Date.now()), 60_000);
    return () => window.clearInterval(timer);
  }, [enabled]);
  return now;
}
