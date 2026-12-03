"use client";

import { useEffect, useRef } from "react";
import { fetchPendingQueue } from "@/lib/pending-messages";
import type { MessagePage, PageCursor } from "@/lib/message-pages";
import { readMessagePage } from "./use-message-pages";
import {
  applyConfirm,
  findRowAcrossPages,
  lastSavedId,
  missingFrom,
  rowPendingIds,
} from "./queued-bubbles";
import type { Turn } from "./message-types";
import type { ConversationSessionState } from "./use-conversation-session-state";

/** 확인 읽기의 결과다. `read` 는 행이 있다, `gone` 은 다른 창에서 취소됐다, `queued` 는 아직 대기 줄에 있다, `unknown` 은 읽지 못했다 */
export type ConfirmResult = "read" | "gone" | "queued" | "unknown";

/** 읽지 못한 확인 읽기를 다시 해 보기까지 기다리는 시간(ms)이다 */
const RETRY_MS = 3000;

type Context = Pick<
  ConversationSessionState,
  "pending" | "turns" | "turnsRef" | "setTurns" | "conversationIdRef"
>;

/**
 * 서버 대기 줄에서 빠졌지만 화면의 행에 없는 대기 말풍선을 확인 읽기로 맞춘다(instant-bubble 설계 「확인 읽기」).
 *
 * <p>먼저 대기 줄을 새로 읽어 그 글이 아직 있는지 본다. 늦게 온 응답의 옛 줄 때문에 빠진 것처럼 보였을 수 있다. 줄에서 빠진 글은
 * 행 저장과 같은 트랜잭션에서 빠졌으므로, 그 뒤에 읽은 기록에는 행이 반드시 있다. 행이 없으면 다른 창에서 취소된 것이다.
 *
 * <p>화면의 행 `parts` 에 나타난 글은 대기 말풍선에서 정리한다. 앞쪽 기록으로 옮겨 그 행이 목록에서 빠져도 대기 말풍선이 다시 보이지 않는다.
 */
export function useQueuedConfirm({
  pending,
  turns,
  turnsRef,
  setTurns,
  conversationIdRef,
}: Context) {
  /** 확인 읽기 중인 대기 번호와 그 결과다. 같은 글을 두 번 읽지 않고, 취소가 도는 확인 읽기의 결과를 함께 기다린다 */
  const inFlight = useRef(new Map<number, Promise<ConfirmResult>>());
  /** 읽지 못한 글을 잠시 뒤 다시 읽는 예약이다. 사건이 없어도 다시 읽고, 답이 흐르는 동안 줄이 바뀔 때마다 읽지는 않는다 */
  const retries = useRef(new Map<number, number>());
  /** 화면이 사라졌다. 그 뒤에 끝난 확인 읽기는 결과를 반영하지 않고 다시 읽기도 예약하지 않는다 */
  const disposed = useRef(false);
  useEffect(() => {
    disposed.current = false;
    return () => {
      disposed.current = true;
      retries.current.forEach(clearTimeout);
    };
  }, []);

  function confirm(pendingId: number): Promise<ConfirmResult> {
    // 사건이 먼저 와 그 행이 이미 화면에 있다. `after` 커서는 그 행 뒤부터 읽어 찾지 못한다.
    if (rowPendingIds(turnsRef.current).has(pendingId))
      return Promise.resolve("read");
    const conversationId = conversationIdRef.current;
    if (conversationId === null) return Promise.resolve("unknown");
    const running = inFlight.current.get(pendingId);
    if (running) return running;
    const task = confirmOnce(conversationId, pendingId)
      .catch((): ConfirmResult => "unknown")
      .then((result) => {
        inFlight.current.delete(pendingId);
        // 대화를 옮긴 뒤 돌아도 그 대화에 없는 번호라 아무것도 바꾸지 않는다.
        if (result === "unknown" && !disposed.current) {
          const timer = window.setTimeout(() => {
            retries.current.delete(pendingId);
            void confirm(pendingId);
          }, RETRY_MS);
          retries.current.set(pendingId, timer);
        }
        return result;
      });
    inFlight.current.set(pendingId, task);
    return task;
  }

  async function confirmOnce(
    conversationId: string,
    pendingId: number,
  ): Promise<ConfirmResult> {
    const queue = await fetchPendingQueue(conversationId);
    if (!queue.ok) return "unknown";
    if (queue.data.items.some((item) => item.id === pendingId)) {
      // 늦게 온 옛 줄 때문에 빠진 것처럼 보였다. 줄을 다시 읽어 맞춘다.
      void pending.reload();
      return "queued";
    }
    const fetchPage = async (
      cursor: PageCursor,
    ): Promise<MessagePage<Turn> | null> =>
      readMessagePage(conversationId, cursor).catch(() => null);
    const row = await findRowAcrossPages(
      fetchPage,
      // 다른 확인 읽기가 넣은 행(경계가 있는 행)은 검색 시작점을 앞당기지 않게 뺀다.
      lastSavedId(turnsRef.current.filter((turn) => !turn.parts?.length)),
      pendingId,
    );
    if (
      row === undefined ||
      disposed.current ||
      conversationIdRef.current !== conversationId
    )
      return "unknown";
    if (row === null) {
      pending.updateKnown(
        (items) => applyConfirm([], items, pendingId, null).items,
      );
      return "gone";
    }
    // 저장되지 않은 줄이 없으면 행 하나를 번호 자리에 넣는다. 있으면 줄은 그대로 두고 읽음으로 표시한다.
    setTurns((previous) => applyConfirm(previous, [], pendingId, row).turns);
    pending.updateKnown((items) =>
      items.map((item) =>
        item.id === pendingId ? { ...item, read: true } : item,
      ),
    );
    return "read";
  }

  useEffect(() => {
    const rowIds = rowPendingIds(turns);
    if (pending.known.some((item) => rowIds.has(item.id))) {
      pending.updateKnown((items) =>
        items.filter((item) => !rowIds.has(item.id)),
      );
      return;
    }
    const serverIds = new Set(pending.queue.items.map((item) => item.id));
    for (const id of missingFrom(pending.known, serverIds, rowIds))
      if (!retries.current.has(id)) void confirm(id);
  }, [pending.queue, pending.known, turns]);

  return { confirm };
}
export type QueuedConfirm = ReturnType<typeof useQueuedConfirm>;
