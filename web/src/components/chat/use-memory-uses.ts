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

  /** 실행 번호마다 마지막으로 보낸 요청의 차례다. 늦게 온 앞 요청의 응답이 뒤 요청의 결과를 덮지 않게 한다(rule-68) */
  const turnOf = useRef(new Map<number, number>());
  const ask = useCallback((id: string, ids: number[]) => {
    for (const chunk of executionIdChunks(ids)) {
      const sent = new Map(
        chunk.map((executionId) => {
          const turn = (turnOf.current.get(executionId) ?? 0) + 1;
          turnOf.current.set(executionId, turn);
          return [executionId, turn] as const;
        }),
      );
      void readMemoryUses(id, chunk).then((result) => {
        if (latest.current.conversationId !== id) return;
        // 이 요청 뒤에 다시 물은 실행은 뒤 요청의 응답에 맡긴다.
        const current = chunk.filter(
          (executionId) =>
            turnOf.current.get(executionId) === sent.get(executionId),
        );
        if (current.length === 0) return;
        if (!result.ok) {
          // 읽지 못한 실행은 다음에 다시 묻게 물은 목록에서 뺀다.
          if (asked.current.conversationId === id)
            for (const executionId of current)
              asked.current.ids.delete(executionId);
          return;
        }
        const replaced = new Set(current);
        setLoaded((previous) => ({
          conversationId: id,
          uses: [
            ...(previous?.conversationId === id
              ? previous.uses.filter((use) => !replaced.has(use.executionId))
              : []),
            ...result.data.filter((use) => replaced.has(use.executionId)),
          ],
        }));
      });
    }
  }, []);

  // 끝부분의 답이나 보내는 중인지가 바뀌면 이미 물은 끝부분 답만 다시 묻는다. 새로 받은 답은 아래 effect 가 묻는다.
  // 아래 effect 보다 먼저 돌아야 처음 받은 답을 두 번 묻지 않는다.
  const tailKey = `${refreshKey}|${tailExecutionIds.join(",")}`;
  useEffect(() => {
    if (
      conversationId === null ||
      asked.current.conversationId !== conversationId
    )
      return;
    const again = tailExecutionIds.filter((id) => asked.current.ids.has(id));
    if (again.length > 0) ask(conversationId, again);
  }, [tailKey]);

  const allKey = executionIds.join(",");
  useEffect(() => {
    if (conversationId === null) return;
    if (asked.current.conversationId !== conversationId)
      asked.current = { conversationId, ids: new Set() };
    const fresh = executionIds.filter((id) => !asked.current.ids.has(id));
    for (const id of fresh) asked.current.ids.add(id);
    if (fresh.length > 0) ask(conversationId, fresh);
  }, [conversationId, allKey]);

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
