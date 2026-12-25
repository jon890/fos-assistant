"use client";

import type { PlanEdit } from "@/lib/work-plan";
import { useEffect, useRef, useState } from "react";
import {
  cancelPending,
  enqueuePending,
  type PressedText,
  fetchPendingQueue,
  sendPending,
  steerPending,
  type PendingQueue,
  type PendingResult,
} from "@/lib/pending-messages";
import { learn, type QueuedItem } from "./queued-bubbles";

const EMPTY_QUEUE: PendingQueue = { held: false, items: [] };
const NO_ITEMS: QueuedItem[] = [];

export type PendingQueueControl = {
  queue: PendingQueue;
  /** 화면이 아는 대기 글이다. 대화 맨 아래 대기 말풍선으로 그린다. 서버 줄에서 빠져도 행이나 취소로 확인될 때까지 남는다 */
  known: QueuedItem[];
  /** 저장된 대기 줄을 다시 읽는다. 읽지 못하면 보이던 것을 그대로 둔다 */
  reload(): Promise<void>;
  /**
   * `steer` 가 참이면 입력창에 쓴 글이라 서버가 도는 실행에 끼워 넣어 본다.
   * `onAccepted` 는 서버가 받아 방금 더한 글을 대기 말풍선으로 더하는 같은 렌더에서 부른다
   */
  enqueue(
    text: string,
    steer: boolean,
    onAccepted?: () => void,
    replyMessageId?: number | null,
    planEdit?: PlanEdit,
    pressed?: PressedText,
  ): Promise<PendingResult<PendingQueue>>;
  /** 성공하면 취소한 글을 돌려준다. 입력창에 되돌릴 글이다. 화면이 그 줄을 모르면 빈 글이다 */
  cancel(pendingId: number): Promise<PendingResult<string>>;
  release(): Promise<PendingResult<PendingQueue>>;
  /** 「답이 끝나면 할게요」 로 둔 글 하나를 도는 답에 넣는다(mid-turn-message 스펙 DECISION3). 결과는 사건으로 온다 */
  steerNow(pendingId: number): Promise<PendingResult<PendingQueue>>;
  /**
   * 응답 안에 이 대화의 대기 줄을 실어 오는 다른 요청이다. 더하기와 같은 방식으로 그 줄을 반영한다. 아침 브리핑의 [이어 하기] 가 다시 시킨 글이
   * 그렇다(resume-yesterday 설계 「화면(PR2)」). `queueOf` 가 줄을 주지 않으면 대기 줄을 그대로 둔다
   */
  adopt<T>(
    call: () => Promise<PendingResult<T>>,
    queueOf: (data: T) => PendingQueue | undefined,
  ): Promise<PendingResult<T>>;
  /** 화면이 아는 대기 글을 바꾼다. 확인 읽기와 행으로 바뀐 글을 정리할 때 쓴다 */
  updateKnown(change: (items: QueuedItem[]) => QueuedItem[]): void;
};

type Loaded = {
  conversationId: string;
  queue: PendingQueue;
  known: QueuedItem[];
};

/**
 * 한 대화의 대기 줄을 읽고 바꾼다.
 *
 * <p>대기 줄은 화면이 기억하지 않고 저장된 것을 보인다. 대화를 열 때 읽고, 부르는 쪽이 `pending` 사건을 받을 때
 * `reload` 로 다시 읽는다. 더하기와 풀기는 응답이 실어 온 대기 줄로 바꾼다.
 *
 * <p>요청마다 순번을 받고, 가장 늦게 시작한 요청의 결과만 대기 줄에 반영한다. 먼저 나간 읽기가 늦게 도착해 방금 바꾼 줄을
 * 옛 줄로 되돌리지 않게 한다. 대화를 바꾸면 순번이 올라 앞 대화의 응답을 버린다. 실패는 문구로 바꾸지 않고
 * 그대로 돌려준다.
 *
 * <p>대기 말풍선으로 그릴 글(`known`)은 순번과 상관없이 받은 글을 모두 더한다. 저장 응답의 `added` 도 더한다. 응답의 줄은
 * 이미 그 글이 다음 차례로 빠진 뒤일 수 있다(instant-bubble 설계 「대기 말풍선을 지우는 때」).
 */
export function usePendingQueue(
  conversationId: string | null,
): PendingQueueControl {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  /** 마지막으로 시작한 요청의 순번이다 */
  const latestRequest = useRef(0);

  // 다른 대화의 대기 줄이 잠시라도 보이지 않게 읽은 대화와 맞을 때만 돌려준다.
  const current = loaded !== null && loaded.conversationId === conversationId;
  const queue = current ? loaded.queue : EMPTY_QUEUE;
  const known = current ? loaded.known : NO_ITEMS;

  /** 받은 응답을 반영한다. 늦은 응답이면 대기 줄은 두고 받은 글만 더한다 */
  function receive(id: string, data: PendingQueue, latest: boolean) {
    setLoaded((previous) => {
      // 대화를 바꾼 뒤 늦게 온 앞 대화의 응답은 버린다.
      if (!latest && previous?.conversationId !== id) return previous;
      const before =
        previous !== null && previous.conversationId === id
          ? previous
          : { conversationId: id, queue: EMPTY_QUEUE, known: NO_ITEMS };
      return {
        conversationId: id,
        queue: latest ? data : before.queue,
        // 늦게 온 응답의 줄에는 그 사이 취소했거나 행으로 바뀐 글이 남아 있을 수 있어 방금 더한 글만 배운다.
        known: learn(
          before.known,
          latest ? [...data.items, data.added] : [data.added],
        ),
      };
    });
  }

  function updateKnown(change: (items: QueuedItem[]) => QueuedItem[]) {
    if (conversationId === null) return;
    setLoaded((previous) =>
      previous === null || previous.conversationId !== conversationId
        ? previous
        : { ...previous, known: change(previous.known) },
    );
  }

  async function reload(): Promise<void> {
    if (conversationId === null) return;
    const request = ++latestRequest.current;
    const result = await fetchPendingQueue(conversationId);
    if (request !== latestRequest.current || !result.ok) return;
    receive(conversationId, result.data, true);
  }

  /** 응답이 대기 줄을 실어 오는 요청이다. 더하기와 풀기가 같은 방식으로 반영한다. */
  async function replaceWith(
    call: (id: string) => Promise<PendingResult<PendingQueue>>,
    onAccepted?: () => void,
  ): Promise<PendingResult<PendingQueue>> {
    if (conversationId === null) {
      return { ok: false, code: "NETWORK", message: "" };
    }
    const id = conversationId;
    const request = ++latestRequest.current;
    const result = await call(id);
    if (result.ok) {
      receive(id, result.data, request === latestRequest.current);
      onAccepted?.();
    }
    return result;
  }

  /**
   * 시작할 때의 순번을 기억해 두고 순번은 올리지 않는다. 카드로 가기처럼 줄이 오지 않는 결과가 그 사이 나간 대기 줄 읽기의 응답을 버리지 않게 한다.
   * 줄이 왔을 때 그 사이 시작한 요청(읽기, 취소, 대화 바꾸기)이 없으면 그 줄로 바꾸고 앞서 나간 요청의 응답을 버린다.
   * 있으면 그 요청이 반영한 줄을 옛 줄로 덮지 않게 방금 더한 글만 배운다.
   */
  async function adopt<T>(
    call: () => Promise<PendingResult<T>>,
    queueOf: (data: T) => PendingQueue | undefined,
  ): Promise<PendingResult<T>> {
    const id = conversationId;
    const started = latestRequest.current;
    const result = await call();
    const data = result.ok ? queueOf(result.data) : undefined;
    if (id !== null && data) {
      const latest = started === latestRequest.current;
      if (latest) latestRequest.current++;
      receive(id, data, latest);
    }
    return result;
  }

  async function cancel(pendingId: number): Promise<PendingResult<string>> {
    if (conversationId === null) {
      return { ok: false, code: "NETWORK", message: "" };
    }
    const text =
      known.find((item) => item.id === pendingId)?.text ??
      queue.items.find((item) => item.id === pendingId)?.text ??
      "";
    const request = ++latestRequest.current;
    const result = await cancelPending(conversationId, pendingId);
    if (!result.ok) return result;
    setLoaded((previous) =>
      previous === null || previous.conversationId !== conversationId
        ? previous
        : {
            conversationId,
            queue:
              request === latestRequest.current
                ? {
                    held: previous.queue.held,
                    items: previous.queue.items.filter(
                      (item) => item.id !== pendingId,
                    ),
                  }
                : previous.queue,
            // 이 창의 취소가 성공했으니 말풍선을 지운다.
            known: previous.known.filter((item) => item.id !== pendingId),
          },
    );
    return { ok: true, data: text };
  }

  useEffect(() => {
    if (conversationId === null) return;
    const request = ++latestRequest.current;
    const controller = new AbortController();
    void fetchPendingQueue(conversationId, controller.signal).then((result) => {
      if (request !== latestRequest.current || !result.ok) return;
      receive(conversationId, result.data, true);
    });
    return () => {
      // 대화를 바꾸거나 화면이 사라지면 나간 요청의 응답을 모두 버린다.
      latestRequest.current++;
      controller.abort();
    };
  }, [conversationId]);

  return {
    queue,
    known,
    reload,
    enqueue: (text, steer, onAccepted, replyMessageId, planEdit, pressed) =>
      replaceWith(
        (id) =>
          enqueuePending(
            id,
            text,
            steer,
            replyMessageId ?? null,
            planEdit,
            pressed,
          ),
        onAccepted,
      ),
    cancel,
    release: () => replaceWith(sendPending),
    steerNow: (pendingId) => replaceWith((id) => steerPending(id, pendingId)),
    adopt,
    updateKnown,
  };
}
