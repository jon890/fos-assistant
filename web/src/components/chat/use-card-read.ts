"use client";

import { useCallback, useEffect, useEffectEvent, useState } from "react";
import { NOTIFICATIONS_CHANGED_EVENT } from "@/components/notification/notifications-provider";
import {
  afterRead,
  awaitRead,
  NO_READS,
  readFor,
  updateRead,
  type CardReads,
  type ReadResult,
} from "@/lib/card-list";
import { ATTENTION_CHANGED_EVENT } from "@/lib/follow-up-api";

/** `refreshKey` 밖에서 목록을 다시 읽게 하는 일이다. 할 일 변경, 알림 변경, 화면이 앞으로 돌아옴이다. */
type RereadOn = "attention" | "notifications" | "visible";

const NONE: readonly RereadOn[] = [];

/**
 * 대화의 카드 목록 하나를 읽는다. 대화 번호가 null 이면 읽지 않는다. 대화나 `refreshKey` 가 바뀔 때, `reload` 를 부를 때, `rereadOn` 의 일이 있을 때
 * 다시 읽고, 그 사이 늦게 온 앞 응답은 버린다. 읽지 못하면 앞 목록을 둔다. 상태의 규칙은 `@/lib/card-list` 가 갖는다.
 */
export function useCardRead<T>({
  conversationId,
  refreshKey,
  read,
  rereadOn = NONE,
  onRead,
  nextReadIn,
}: {
  conversationId: string | null;
  refreshKey: string | number;
  read: (conversationId: string) => Promise<ReadResult<T>>;
  /** 늘 같은 배열을 준다. 부품 밖의 상수로 둔다 */
  rereadOn?: readonly RereadOn[];
  /** 버리지 않은 성공한 읽기마다 부른다 */
  onRead?: (data: T) => void;
  /**
   * 답(실패 포함)을 받은 뒤 다시 읽을 때까지의 시간(ms)이다. null 이면 예약하지 않는다. 응답 뒤에만 예약해 느린 조회가 겹치지 않는다.
   * `received` 는 받은 것(실패면 null), `shown` 은 그 전까지 보이던 것이다
   */
  nextReadIn?: (received: T | null, shown: T | null) => number | null;
}) {
  const [reads, setReads] = useState<CardReads<T>>(NO_READS);
  const [revision, setRevision] = useState(0);
  const reload = useCallback(() => setRevision((count) => count + 1), []);
  const update = useCallback(
    (change: (data: T) => T) =>
      setReads((current) => updateRead(current, conversationId, change)),
    [conversationId],
  );
  const shown = readFor(reads, conversationId);
  const start = useEffectEvent(read);
  const received = useEffectEvent((data: T) => onRead?.(data));
  const delay = useEffectEvent(
    (data: T | null) => nextReadIn?.(data, shown.data) ?? null,
  );

  const enabled = conversationId !== null;
  useEffect(() => {
    if (!enabled) return;
    const onVisible = () => {
      if (document.visibilityState === "visible") reload();
    };
    if (rereadOn.includes("attention"))
      window.addEventListener(ATTENTION_CHANGED_EVENT, reload);
    if (rereadOn.includes("notifications"))
      window.addEventListener(NOTIFICATIONS_CHANGED_EVENT, reload);
    if (rereadOn.includes("visible"))
      document.addEventListener("visibilitychange", onVisible);
    return () => {
      window.removeEventListener(ATTENTION_CHANGED_EVENT, reload);
      window.removeEventListener(NOTIFICATIONS_CHANGED_EVENT, reload);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, [enabled, rereadOn, reload]);

  useEffect(() => {
    if (conversationId === null) return;
    let timer: number | undefined;
    const drop = awaitRead(start(conversationId), (result) => {
      const wait = delay(result.ok ? result.data : null);
      if (wait !== null)
        timer = window.setTimeout(() => {
          if (document.visibilityState === "visible") reload();
        }, wait);
      setReads((current) => afterRead(current, conversationId, result));
      if (result.ok) received(result.data);
    });
    return () => {
      drop();
      window.clearTimeout(timer);
    };
  }, [conversationId, refreshKey, revision, reload]);

  return {
    ...shown,
    /** 다시 읽은 횟수다. 이 목록과 함께 바뀌는 다른 목록의 `refreshKey` 에 쓴다 */
    revision,
    reload,
    /** 이 대화의 읽은 목록을 고친다. 단추의 응답을 다시 읽기 전에 반영한다 */
    update,
  };
}
