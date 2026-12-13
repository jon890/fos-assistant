"use client";

import { useEffect, useState } from "react";
import { serverNow } from "@/lib/server-clock";

/**
 * 선택 카드의 하루 기한이 지났는지다(open-ask-cards 스펙 REQ1). 기한이 없으면 늘 거짓이다.
 *
 * <p>화면을 열어 둔 채 기한이 오면 새로 고치지 않아도 닫히게 남은 시간 뒤에 한 번 다시 잰다. 가려진 창의 타이머는 늦게 돌 수 있어
 * 창이 다시 보일 때도 잰다. 시각은 서버 시각(`serverNow`)이다.
 */
export function useAskExpired(deadline: number | null | undefined): boolean {
  const now = useDeadlineClock(deadline == null ? [] : [deadline]);
  return deadline != null && now >= deadline;
}

/** 여러 카드가 있으면 아직 지나지 않은 첫 기한에만 시각을 다시 잰다. */
export function useDeadlineClock(deadlines: number[]) {
  const [now, setNow] = useState(serverNow);
  const deadline = Math.min(...deadlines.filter((value) => value > now));
  useEffect(() => {
    if (!Number.isFinite(deadline)) return;
    const measure = () => setNow(serverNow());
    const timer = window.setTimeout(
      measure,
      Math.max(0, deadline - serverNow()) + 50,
    );
    document.addEventListener("visibilitychange", measure);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener("visibilitychange", measure);
    };
  }, [deadline]);
  return now;
}
