"use client";

import {
  useCallback,
  useEffect,
  useEffectEvent,
  useRef,
  useState,
  type Dispatch,
  type SetStateAction,
} from "react";
import { NOTIFICATIONS_CHANGED_EVENT } from "@/components/notification/notifications-provider";
import { isMultiWork } from "@/lib/work-card";
import { readTasks } from "@/lib/handoff-api";
import {
  keepEndedLines,
  taskActive,
  taskCardKey,
  withStopped,
  type DeliveryRef,
  type ElsewhereWaiting,
  type TaskCard,
  type TaskStop,
} from "@/lib/task-card";

type Loaded = {
  conversationId: string;
  cards: TaskCard[];
  elsewhere: ElsewhereWaiting[];
  failedDeliveries: DeliveryRef[];
};

/**
 * 대화의 맡긴 일 카드를 읽는다. 상태 모델은 `docs/features/chat/mobile-default-chat/design.md` 의 「맡긴 일 카드의 상태 모델」 이 갖는다.
 *
 * <p>`refreshKey` 가 바뀌면 다시 읽는다. 승인과 넘기기 사건, 맡긴 줄의 상태, 답이 끝난 것이 올린다. 맡김이 30초를 넘기는 순간에는
 * 사건이 없으므로 응답의 `recheckAt` 에 한 번 더 읽는다. 화면이 앞으로 돌아오면(`visibilitychange`) 다시 읽는다.
 */
export function useConversationTasks(
  conversationId: string | null,
  refreshKey: string,
) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  // 답(실패 포함)을 받은 대화 번호다.
  const [answered, setAnswered] = useState<string | null>(null);
  /** 그만두기가 멈췄다고 답한 카드의 열쇠(`taskCardKey`)다. 서버가 아직 진행 중으로 읽어도 그만둔 카드로 보인다 */
  const [stopped, setStopped] = useState<{
    conversationId: string;
    ids: ReadonlySet<string>;
  } | null>(null);
  const [ticks, setTicks] = useState(0);
  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState !== "visible") return;
      setTicks((count) => count + 1);
    };
    // 다른 대화에 새 승인이나 넘기기가 생기면 그 알림 사건으로 기본 대화의 `elsewhere` 를 다시 읽는다.
    const onNotification = () => setTicks((count) => count + 1);
    document.addEventListener("visibilitychange", onVisible);
    window.addEventListener(NOTIFICATIONS_CHANGED_EVENT, onNotification);
    return () => {
      document.removeEventListener("visibilitychange", onVisible);
      window.removeEventListener(NOTIFICATIONS_CHANGED_EVENT, onNotification);
    };
  }, []);

  const stoppedIds =
    stopped !== null && stopped.conversationId === conversationId
      ? stopped.ids
      : NO_IDS;
  const cards =
    loaded !== null && loaded.conversationId === conversationId
      ? withStopped(loaded.cards, stoppedIds)
      : [];
  // 조회에 실패해도 마지막으로 보인 묶음이 진행 중이면 다음 조회를 예약한다.
  const hasRunningWork = useEffectEvent((received?: TaskCard[]) =>
    (received ?? cards).some(
      (card) =>
        card.state === "RUNNING" &&
        isMultiWork(card) &&
        !stoppedIds.has(taskCardKey(card)),
    ),
  );
  useEffect(() => {
    if (conversationId === null) return;
    let stale = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    void readTasks(conversationId).then((result) => {
      if (stale) return;
      setAnswered(conversationId);
      // 단계가 바뀔 때마다 대화 사건이 오지는 않는다. 응답 뒤에만 예약해 느린 조회가 겹치지 않게 한다.
      const running = hasRunningWork(result.ok ? result.data.cards : undefined);
      const wait = nextReadDelay(
        result.ok ? result.data.recheckAt : null,
        running,
      );
      if (wait !== null) {
        timer = setTimeout(() => {
          if (document.visibilityState === "visible")
            setTicks((count) => count + 1);
        }, wait);
      }
      if (!result.ok) return;
      setLoaded({
        conversationId,
        cards: result.data.cards,
        // 브라우저 테스트의 대역 응답에는 이 칸이 없을 수 있다.
        elsewhere: result.data.elsewhere ?? [],
        failedDeliveries: result.data.failedDeliveries ?? [],
      });
    });
    return () => {
      stale = true;
      if (timer !== undefined) clearTimeout(timer);
    };
  }, [conversationId, refreshKey, ticks]);

  /**
   * 그만두기 답을 화면에 반영한다. 멈췄거나, 이미 끝났다는데 답의 카드가 아직 진행 중이면(다른 창이 멈추는 중) 그만둔 카드로 보인다. 그 밖에는 답의
   * 카드로 바꾼다. 어느 답이든 카드를 다시 읽는다
   */
  const applyStop = useCallback(
    (key: string, stop: TaskStop) => {
      if (conversationId === null) return;
      const asStopped =
        stop.result === "STOPPED" ||
        (stop.result === "ALREADY_ENDED" &&
          stop.card !== null &&
          taskActive(stop.card));
      if (asStopped)
        setStopped((previous) => ({
          conversationId,
          ids: new Set([
            ...(previous?.conversationId === conversationId
              ? previous.ids
              : []),
            key,
          ]),
        }));
      const card = stop.card;
      if (card !== null)
        setLoaded((previous) =>
          previous === null || previous.conversationId !== conversationId
            ? previous
            : {
                ...previous,
                cards: previous.cards.map((row) =>
                  taskCardKey(row) === key ? card : row,
                ),
              },
        );
      setTicks((count) => count + 1);
    },
    [conversationId],
  );
  /** 그 열쇠의 카드를 받은 카드로 바꾸고 다시 읽는다. 큰 작업 카드 줄 그만두기의 답이 쓴다. 카드가 비면 다시 읽기만 한다 */
  const applyCard = useCallback(
    (key: string, card: TaskCard | null) => {
      if (conversationId === null) return;
      if (card !== null)
        setLoaded((previous) =>
          previous === null || previous.conversationId !== conversationId
            ? previous
            : {
                ...previous,
                cards: previous.cards.map((row) =>
                  taskCardKey(row) === key ? keepEndedLines(row, card) : row,
                ),
              },
        );
      setTicks((count) => count + 1);
    },
    [conversationId],
  );
  /** 다시 읽는다. 「다른 대화에서 기다리는 것」 을 처리한 뒤 수와 절을 맞춘다 */
  const reload = useCallback(() => setTicks((count) => count + 1), []);
  const ready = loaded !== null && loaded.conversationId === conversationId;
  return {
    /**
     * 이 대화의 카드 읽기가 한 번이라도 답을 받았는지다(실패 포함). 상품 카드 목록이 줄의 카드를 가르기 전에 기다리고, 읽기가 실패하면 줄 밖에
     * 그린다(purchase-flow design 「PR7 카드 한 장(웹)」)
     */
    answered: answered === conversationId,
    cards,
    elsewhere: ready ? loaded.elsewhere : NO_LINES,
    /** 알림 줄도 결과 답도 없어 대화 끝에 다시 전달 단추를 그릴 묶음이다 */
    failedDeliveries: ready ? loaded.failedDeliveries : NO_DELIVERIES,
    /** 이 대화의 카드와 `elsewhere` 를 한 번이라도 성공해 읽었는지다. 승인 알림 진입이 다른 대화의 승인까지 본 뒤 처리하려고 쓴다 */
    ready,
    reload,
    applyStop,
    applyCard,
  };
}

const WORK_REFRESH_MS = 15_000;

function nextReadDelay(
  recheckAt: string | null,
  running: boolean,
): number | null {
  const at = recheckAt === null ? NaN : Date.parse(recheckAt);
  if (!Number.isFinite(at)) return running ? WORK_REFRESH_MS : null;
  // 서버와 시계가 조금 달라도 카드가 될 시각을 지나서 읽도록 1초를 더한다.
  const wait = Math.max(at - Date.now(), 0) + 1000;
  return running ? Math.min(wait, WORK_REFRESH_MS) : wait;
}

const NO_IDS: ReadonlySet<string> = new Set();
const NO_LINES: ElsewhereWaiting[] = [];
const NO_DELIVERIES: DeliveryRef[] = [];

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
