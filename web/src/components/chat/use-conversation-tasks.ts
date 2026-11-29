"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type Dispatch,
  type SetStateAction,
} from "react";
import { readTasks } from "@/lib/handoff-api";
import type { TaskCard } from "@/lib/task-card";

type Loaded = { conversationId: string; cards: TaskCard[] };

/**
 * 대화의 맡긴 일 카드를 읽는다. 상태 모델은 `docs/features/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 이 갖는다.
 *
 * <p>`refreshKey` 가 바뀌면 다시 읽는다. 승인과 넘기기 사건, 맡긴 줄의 상태, 답이 끝난 것이 올린다. 맡김이 30초를 넘기는 순간에는
 * 사건이 없으므로 응답의 `recheckAt` 에 한 번 더 읽는다. 화면이 앞으로 돌아오면(`visibilitychange`) 다시 읽는다.
 *
 * <p>위쪽 안내(spec REQ7, DECISION22)는 대화를 처음 읽을 때와 앞으로 돌아온 뒤 처음 읽을 때 확인 필요 카드가 있으면 보인다. 그 카드가
 * 없어지거나 안내를 누르면 그 방문 동안 감춘다.
 */
export function useConversationTasks(
  conversationId: string | null,
  refreshKey: string,
) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [ticks, setTicks] = useState(0);
  const [notice, setNotice] = useState<{
    conversationId: string;
    open: boolean;
  } | null>(null);
  /** 다음 읽기가 「다시 연 때」 의 읽기인가. 대화가 바뀌거나 화면이 앞으로 돌아오면 참이다 */
  const reopened = useRef(true);

  useEffect(() => {
    reopened.current = true;
  }, [conversationId]);

  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState !== "visible") return;
      reopened.current = true;
      setTicks((count) => count + 1);
    };
    document.addEventListener("visibilitychange", onVisible);
    return () => document.removeEventListener("visibilitychange", onVisible);
  }, []);

  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    void readTasks(conversationId).then((result) => {
      if (stale || !result.ok) return;
      setLoaded({ conversationId, cards: result.data.cards });
      if (reopened.current) {
        reopened.current = false;
        setNotice({
          conversationId,
          open: result.data.cards.some((card) => card.state === "NEEDS_ACTION"),
        });
      }
      if (result.data.recheckAt !== null) {
        const wait = Date.parse(result.data.recheckAt) - Date.now();
        // 서버와 시계가 조금 달라도 카드가 될 시각을 지나서 읽도록 1초를 더한다.
        timer = setTimeout(
          () => setTicks((count) => count + 1),
          Math.max(wait, 0) + 1000,
        );
      }
    });
    return () => {
      stale = true;
      if (timer !== undefined) clearTimeout(timer);
    };
  }, [conversationId, refreshKey, ticks]);

  const cards =
    loaded !== null && loaded.conversationId === conversationId
      ? loaded.cards
      : [];
  const needing = cards.filter((card) => card.state === "NEEDS_ACTION");
  const noticeOpen =
    notice !== null &&
    notice.conversationId === conversationId &&
    notice.open &&
    needing.length > 0;
  const closeNotice = useCallback(() => {
    if (conversationId !== null) setNotice({ conversationId, open: false });
  }, [conversationId]);
  return {
    cards,
    notice: noticeOpen ? needing.length : 0,
    closeNotice,
    firstNeeding: needing[0] ?? null,
  };
}

/** 맡긴 일 카드를 다시 읽기 전에 사건을 모으는 시간이다 */
const TASK_PULSE_MS = 1000;

/**
 * 맡긴 일 카드의 한 줄이 바뀌었을 수 있다는 알림을 모아 `setTaskPulse` 를 한 번 올리는 함수를 낸다(spec mobile-default-chat REQ8).
 * 맡긴 실행의 도구 사건이 몰려 와도 1초에 한 번만 카드를 다시 읽는다.
 */
export function useTaskPulse(
  setTaskPulse: Dispatch<SetStateAction<number>>,
): () => void {
  const timer = useRef<number | undefined>(undefined);
  useEffect(
    () => () => {
      if (timer.current !== undefined) window.clearTimeout(timer.current);
    },
    [],
  );
  return useCallback(() => {
    if (timer.current !== undefined) return;
    timer.current = window.setTimeout(() => {
      timer.current = undefined;
      setTaskPulse((count) => count + 1);
    }, TASK_PULSE_MS);
  }, [setTaskPulse]);
}
