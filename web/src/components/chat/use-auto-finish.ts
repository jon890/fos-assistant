"use client";

import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  useSyncExternalStore,
} from "react";

/** 마침을 보낸 결과다. 닫지 못했으면 사람에게 보일 까닭이 있다. 까닭을 모르면 빈 글이다. */
export type FinishEnd = { closed: true } | { closed: false; message: string };

/** 끝난 카드에서 보낸 마침이다. `end` 가 null 이면 응답을 기다린다. `by` 는 보낸 카드다 */
type Finish = { by: symbol | null; end: FinishEnd | null };

/**
 * 끝난 카드에서 보낸 마침을 넘기기 번호마다 둔다. 로그인, 간편인증, 연결 카드가 함께 쓴다. 보냈다는 것과 그 결과, 까닭을 이 한 곳에만 둔다. 둘을 나눠 두면
 * 다른 화면에 갔다 왔을 때 한쪽만 남아, 저절로 다시 보내지도 않고 누를 단추도 없는 카드가 된다.
 */
const finishes = new Map<string, Finish>();
const listeners = new Map<string, Set<() => void>>();

function put(id: string, finish: Finish | null) {
  if (finish === null) finishes.delete(id);
  else finishes.set(id, finish);
  listeners.get(id)?.forEach((listener) => listener());
}

/** 끝난 카드에서 이미 마침을 보낸 넘기기인가. */
export function finishSent(id: string): boolean {
  return finishes.has(id);
}

/** 닫혔던 카드를 서버가 다시 열었다고 적는다. */
export function finishReopened(id: string, message: string) {
  put(id, { by: null, end: { closed: false, message } });
}

/**
 * 끝난 카드의 마침을 저절로 한 번 보낸다. 거절되면 사이트를 거듭 열지 않게 저절로 다시 보내지 않고 사람이 누르게 한다. 서버가 끝 아닌 단계를 알리면 앞선
 * 마침은 지난 것이라 지우고, 다음 끝에서 다시 한 번 보낸다.
 *
 * @param step 서버가 알린 상태다. 끝이면 `DONE`, 끝이 아니거나 사람이 정할 것이 남았으면 `OPEN`, 아직 모르면 null 이다
 * @param send 카드를 닫고 그 결과를 돌려준다. 저절로 보낸 마침이면 참을 받는다
 */
export function useAutoFinish(
  handoffId: string,
  step: "DONE" | "OPEN" | null,
  delayMs: number,
  send: (automatic: boolean) => Promise<FinishEnd>,
) {
  const [me] = useState(() => Symbol(handoffId));
  const subscribe = useCallback(
    (listener: () => void) => {
      const set = listeners.get(handoffId) ?? new Set();
      set.add(listener);
      listeners.set(handoffId, set);
      return () => {
        set.delete(listener);
        if (set.size === 0) listeners.delete(handoffId);
      };
    },
    [handoffId],
  );
  const finish = useSyncExternalStore(
    subscribe,
    () => finishes.get(handoffId),
    () => undefined,
  );
  const latest = useRef(send);
  useLayoutEffect(() => {
    latest.current = send;
  });
  const run = useCallback(
    (automatic: boolean) => {
      const mine: Finish = { by: me, end: null };
      put(handoffId, mine);
      void latest.current(automatic).then((end) => {
        // 그사이 서버가 끝 아닌 단계를 알렸거나 카드를 다시 열었으면 이 결과는 지난 것이다
        if (finishes.get(handoffId) === mine) put(handoffId, { by: me, end });
      });
    },
    [handoffId, me],
  );

  useEffect(() => {
    if (step === "OPEN" && finish) put(handoffId, null);
  }, [step, finish, handoffId]);
  useEffect(() => {
    if (step !== "DONE") return;
    // 카드가 사라지면 보내지 않는다. 새로 그려진 카드가 이어서 보낸다
    const timer = window.setTimeout(() => {
      if (!finishes.has(handoffId)) run(true);
    }, delayMs);
    return () => window.clearTimeout(timer);
  }, [step, delayMs, handoffId, run]);

  const end = step === "DONE" ? (finish?.end ?? null) : null;
  return {
    /** 마침을 보냈는데 카드가 아직 열려 있다. 닫혔다는 답을 받은 카드는 접히는 중이고, 그 뒤 새로 그려진 카드는 서버가 연 채로 둔 것이다 */
    left: end !== null && (!end.closed || finish?.by !== me),
    /** 닫지 못한 까닭이다. 모르면 null 이다 */
    reason: end !== null && !end.closed && end.message ? end.message : null,
    /** 사람이 누른 마침이다. 끝난 카드에서 눌렀으면 저절로 한 번 더 보내지 않게 적는다 */
    byHand: () => {
      if (step === "DONE") run(false);
      else void latest.current(false);
    },
    /**
     * 사람이 그만두기를 보냈다. 닫지 못했으면 그 까닭을 앞선 마침의 까닭 대신 보이고, 그만두려던 카드를 저절로 마치지 않는다. 카드의 상태를 읽기 전에도 누를 수 있어 끝났는지
     * 가리지 않고 적는다. 끝나지 않은 단계면 위에서 지운다
     */
    stopping: (sent: Promise<FinishEnd>) => {
      void sent.then((ended) => {
        if (!ended.closed && ended.message)
          put(handoffId, { by: me, end: ended });
      });
    },
  };
}
