"use client";

import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
} from "react";
import { readMemoryUses, type MemoryUse } from "@/lib/memory-use-api";
import { executionIdChunks } from "@/lib/message-pages";

type Loaded = { conversationId: string; uses: MemoryUse[] };

/**
 * 받은 답마다 참고한 기억을 읽는다(chat-paging 설계 「기억 사용」).
 *
 * <p>새로 받은 답의 실행 번호만 100개씩 나눠 묻고, 물은 실행 번호의 항목을 응답으로 바꾼다. `refreshKey`(끝부분
 * 답과 `sending`)가 바뀌면 끝부분 답만, `reload` 는 받은 답 모두를 다시 묻는다. 읽지 못해도 대화를 막지 않게 앞의
 * 목록을 둔다. 앞선 대화의 목록을 다른 대화에 돌려주지 않는다. 기억 기록과 한 훅으로 합치지 않는다.
 * 합치면 한쪽을 읽지 못했을 때 다른 쪽 목록까지 함께 사라진다.
 */
export function useMemoryUses(
  conversationId: string | null,
  executionIds: number[],
  tailExecutionIds: number[],
  refreshKey: string,
) {
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const asked = useRef<{ conversationId: string | null; ids: Set<number> }>({
    conversationId: null,
    ids: new Set(),
  });
  const latest = useRef({ executionIds, conversationId });
  useLayoutEffect(() => {
    latest.current = { executionIds, conversationId };
  });

  const ask = useCallback((id: string, ids: number[]) => {
    for (const chunk of executionIdChunks(ids)) {
      void readMemoryUses(id, chunk).then((result) => {
        if (!result.ok || latest.current.conversationId !== id) return;
        const replaced = new Set(chunk);
        setLoaded((previous) => ({
          conversationId: id,
          uses: [
            ...(previous?.conversationId === id
              ? previous.uses.filter((use) => !replaced.has(use.executionId))
              : []),
            ...result.data,
          ],
        }));
      });
    }
  }, []);

  const allKey = executionIds.join(",");
  useEffect(() => {
    if (conversationId === null) return;
    if (asked.current.conversationId !== conversationId)
      asked.current = { conversationId, ids: new Set() };
    const fresh = executionIds.filter((id) => !asked.current.ids.has(id));
    for (const id of fresh) asked.current.ids.add(id);
    if (fresh.length > 0) ask(conversationId, fresh);
  }, [conversationId, allKey]);

  const tailKey = `${refreshKey}|${tailExecutionIds.join(",")}`;
  const firstTail = useRef(true);
  useEffect(() => {
    // 처음에는 위 effect 가 받은 답을 모두 묻는다.
    if (firstTail.current) {
      firstTail.current = false;
      return;
    }
    if (conversationId === null || tailExecutionIds.length === 0) return;
    ask(conversationId, tailExecutionIds);
  }, [tailKey]);

  /** 기억 기록을 되돌리거나 고치거나 받아들인 뒤에 부른다. 받은 답의 서버 목록을 다시 읽기만 한다. */
  const reload = useCallback(() => {
    const { conversationId: id, executionIds: ids } = latest.current;
    if (id !== null && ids.length > 0) ask(id, ids);
  }, [ask]);

  return {
    uses:
      loaded !== null && loaded.conversationId === conversationId
        ? loaded.uses
        : [],
    reload,
  };
}
