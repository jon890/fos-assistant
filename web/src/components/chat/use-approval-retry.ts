"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import {
  approvalArgs,
  readConnectorActions,
  type ConnectorAction,
} from "@/lib/connector-action";
import { acknowledgeConnectorAction } from "@/lib/connector-action-acknowledge";
import { actionDisplayTitle } from "@/lib/connector-action-title";
import { isPublicId } from "@/lib/conversation-id";
import { ATTENTION_CHANGED_EVENT } from "@/lib/follow-up-api";
import { memoryRequest } from "@/lib/memory-api";
import { RETRY_ENTRY_PARAM } from "@/lib/notification";
import {
  findRetryTarget,
  retryText,
  type RetryTarget,
  type WorkTreeView,
} from "@/lib/work-tree";
import { answerOf } from "./task-card-navigation";
import type { MessagePaging } from "./use-message-pages";

/** 다시 시도의 결과다. 실패면 카드가 보일 글이다 */
export type RetryResult =
  | { ok: true; action: ConnectorAction | null }
  | { ok: false; message: string };

export type ApprovalRetry = {
  /** 실행하지 못한 승인 한 줄을 다시 시도한다. 승인 줄을 알면 그 제목과 대상을 글에 쓴다 */
  run: (
    actionId: string,
    action: ConnectorAction | null,
  ) => Promise<RetryResult>;
  /** 그 줄을 지금 다시 시도할 수 있는가. 서버의 `retry` 이고, 작업 트리를 아직 읽지 못했으면 거짓이다 */
  can: (actionId: string) => boolean;
  /** 실행하지 못한 카드가 그려지면 부른다. 그때부터 작업 트리를 읽어 `can` 을 정한다 */
  want: () => void;
  /** 다시 시도로 줄을 닫을 때마다 바뀐다. 승인 목록이 다시 읽어 보드에서 들어와 닫은 카드도 흐름에서 뺀다 */
  version: number;
};

const CANNOT_RETRY =
  "이 승인은 지금 다시 시도할 수 없어요. 닫기를 눌러 주세요.";
const SEND_FAILED =
  "다시 해 달라는 글을 보내지 못했어요. 잠시 뒤 다시 눌러 주세요.";

function readWorkTree() {
  return memoryRequest<WorkTreeView>(
    "/api/work-tree",
    "작업 목록을 읽지 못했어요.",
  );
}

/** 다시 시도 글에 쓸 승인 대상이다. 승인 카드 위쪽에 보이는 첫 인자의 값이고, 없으면 null 이다 */
function targetOf(action: ConnectorAction | null): string | null {
  if (!action) return null;
  return (
    approvalArgs(action.argsJson)?.rows.find((row) => row.core)?.value ?? null
  );
}

/**
 * 실행하지 못한 승인의 「다시 시도」 다(work-tree 설계 「실행하지 못한 승인」 의 「다시 시도」, DECISION16, DECISION18). 대화의 승인 카드와
 * 보드 카드(`?retry=<공개 번호>` 로 기본 대화에 들어온다)가 이 동작 하나를 쓴다.
 *
 * <ol>
 *   <li>작업 트리 응답에서 그 줄이 든 작업과 다시 시도할 수 있는지(`retry`)를 읽는다. 웹에서 규칙을 다시 만들지 않는다
 *   <li>기본 대화에 「다시 해 줘」 사람 글을 보낸다. 그 작업의 대화 자리가 이 대화의 답이면 그 답에 대한 답장이다. 비서가 답을 쓰는 중이면
 *       선택 카드의 답처럼 대기 말풍선이 된다(`answerCard`)
 *   <li>글이 저장되면 그 줄을 확인 API 로 닫는다. 저장이 실패하면 닫지 않아 카드가 남는다
 * </ol>
 *
 * 보드에서 들어온 주소의 `retry` 는 `useRetryEntry` 가 처리한다.
 */
export function useApprovalRetry({
  conversationId,
  refreshKey,
  paging,
  answerCard,
}: {
  conversationId: string | null;
  /** 승인 목록을 다시 읽는 값이다. 바뀌면 다시 시도할 수 있는지도 다시 읽는다 */
  refreshKey: number;
  paging: MessagePaging;
  answerCard: (text: string, replyTo: number | null) => Promise<boolean>;
}): ApprovalRetry {
  const pagingRef = useRef(paging);
  const answerRef = useRef(answerCard);
  useEffect(() => {
    pagingRef.current = paging;
    answerRef.current = answerCard;
  });
  const busy = useRef(false);
  const [wanted, setWanted] = useState(false);
  const [tree, setTree] = useState<WorkTreeView | null>(null);
  const [treeReads, setTreeReads] = useState(0);
  useEffect(() => {
    if (!wanted) return;
    let stale = false;
    void readWorkTree().then((result) => {
      // 읽지 못하면 앞 값을 둔다. 처음부터 못 읽었으면 「다시 시도」 를 숨기고 「닫기」 만 둔다.
      if (!stale && result.ok) setTree(result.data);
    });
    return () => {
      stale = true;
    };
  }, [wanted, refreshKey, treeReads]);
  const want = useCallback(() => setWanted(true), []);
  const can = useCallback(
    (actionId: string) =>
      tree !== null && (findRetryTarget(tree, actionId)?.retry ?? false),
    [tree],
  );

  /** 그 작업의 대화 자리가 이 대화의 답이면 그 답 메시지 번호다. 받지 않은 답이면 주변을 받아 찾는다 */
  const replyOf = useCallback(
    async (target: RetryTarget): Promise<number | null> => {
      const place = target.item.chat;
      if (!place || place.conversationId !== conversationId) return null;
      if (place.executionId === null) return null;
      const loaded = await pagingRef.current.openMessage({
        executionId: place.executionId,
      });
      return (loaded && answerOf(loaded, place.executionId)?.id) ?? null;
    },
    [conversationId],
  );

  const run = useCallback(
    async (
      actionId: string,
      action: ConnectorAction | null,
    ): Promise<RetryResult> => {
      if (busy.current) return { ok: false, message: SEND_FAILED };
      busy.current = true;
      try {
        const tree = await readWorkTree();
        if (!tree.ok) return { ok: false, message: tree.message };
        const target = tree.data ? findRetryTarget(tree.data, actionId) : null;
        if (!target || !target.retry)
          return { ok: false, message: CANNOT_RETRY };
        const text = retryText(target, {
          title: action
            ? actionDisplayTitle(action.title, action.toolName)
            : null,
          target: targetOf(action),
        });
        const sent = await answerRef.current(text, await replyOf(target));
        if (!sent) return { ok: false, message: SEND_FAILED };
        const closed = await acknowledgeConnectorAction(actionId);
        window.dispatchEvent(new Event(ATTENTION_CHANGED_EVENT));
        setTreeReads((count) => count + 1);
        // 글은 이미 보냈다. 닫기가 실패해도 카드는 다음 읽기에서 남고 사람이 「닫기」 로 닫는다.
        return { ok: true, action: closed.ok ? closed.data : null };
      } finally {
        busy.current = false;
      }
    },
    [replyOf],
  );

  return useMemo(
    () => ({ run, can, want, version: treeReads }),
    [run, can, want, treeReads],
  );
}

/**
 * 보드 카드의 「다시 시도」 진입이다(work-tree 설계 「실행하지 못한 승인」). 주소의 `retry` 를 메시지와 카드를 처음 읽은 뒤 한 번 읽고 지운 뒤
 * `useApprovalRetry` 의 같은 동작으로 보낸다. 기본 대화가 아니거나 읽기 전용 대화면 보내지 않는다. 다시 시도할 수 없으면 그 글을 돌려준다.
 */
export function useRetryEntry({
  conversationId,
  room,
  writable,
  ready,
  retry,
}: {
  conversationId: string | null;
  room: boolean;
  writable: boolean;
  /** 메시지와 카드 목록을 처음 읽었다 */
  ready: boolean;
  retry: ApprovalRetry;
}): string | null {
  const [error, setError] = useState<string | null>(null);
  const searchParams = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const run = retry.run;
  const raw = searchParams.get(RETRY_ENTRY_PARAM);
  const entry = raw !== null && isPublicId(raw) ? raw : null;
  const handled = useRef(false);
  useEffect(() => {
    if (raw === null || !ready || handled.current) return;
    handled.current = true;
    const rest = new URLSearchParams(searchParams.toString());
    rest.delete(RETRY_ENTRY_PARAM);
    const query = rest.toString();
    router.replace(query ? `${pathname}?${query}` : pathname);
    if (entry === null || !room || !writable || conversationId === null) return;
    void (async () => {
      // 승인 줄을 이 대화에서 찾으면 그 제목과 대상을 글에 쓴다. 다른 대화의 승인이면 작업 트리의 이름만 쓴다.
      const actions = await readConnectorActions(conversationId);
      const action = actions.ok
        ? (actions.data.find((row) => row.actionId === entry) ?? null)
        : null;
      const result = await run(entry, action);
      if (!result.ok) setError(result.message);
    })();
  }, [
    raw,
    entry,
    ready,
    room,
    writable,
    conversationId,
    run,
    searchParams,
    router,
    pathname,
  ]);
  return error;
}
