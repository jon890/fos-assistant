"use client";

import { useEffect, useRef, useState } from "react";
import { describeError } from "@/components/error-message";
import { fetchMessagePage } from "@/lib/chat-api";
import {
  cursorQuery,
  edgeKey,
  mergeRanges,
  mergeTurns,
  pageEdges,
  rangeOf,
  type EdgeCursor,
  type MessagePage,
  type PageCursor,
} from "@/lib/message-pages";
import type { Turn } from "./message-types";
import type { ErrorPayload } from "./conversation-session-types";
import { readPayload } from "./conversation-session-helpers";
import type { ConversationSessionState } from "./use-conversation-session-state";

/** 페이지 요청이 실패했다. `code` 로 「대화를 찾을 수 없어요」 화면을 가른다. */
export class PageError extends Error {
  /**
   * @param status 응답의 HTTP 상태다. 5xx 는 재기동 중처럼 다시 읽으면 될 수 있는 실패다
   */
  constructor(
    readonly code: string | undefined,
    message: string,
    readonly status?: number,
  ) {
    super(message);
  }
}

/** 새 조회(`.../messages/page`)로 한 페이지를 읽는다. 실패하면 `PageError` 를 던진다. */
export async function readMessagePage(
  conversationId: string,
  cursor: PageCursor,
): Promise<MessagePage<Turn>> {
  const response = await fetchMessagePage(conversationId, cursorQuery(cursor));
  if (!response.ok) {
    const payload = await readPayload<ErrorPayload>(response).catch(
      () => ({}) as ErrorPayload,
    );
    throw new PageError(
      payload.code,
      describeError(payload.code, payload.message),
      response.status,
    );
  }
  return readPayload<MessagePage<Turn>>(response);
}

type Context = Pick<
  ConversationSessionState,
  | "setTurns"
  | "turnsRef"
  | "setPages"
  | "tailLow"
  | "setTailStart"
  | "settleHistoryRead"
>;

/**
 * 받은 줄과 받은 범위에 페이지를 함께 합친다. 합친 뒤의 전체 줄을 돌려준다.
 *
 * <p>최근 30개를 읽었으면 떠 있는 오류 글을 지울지도 본다. 상태 갱신은 함수형으로 하고, 돌려주는 줄은 마지막으로 그린 줄에 합친 값이다. 호출자는 끝부분만 본다.
 */
export function applyMessagePage(
  {
    setTurns,
    turnsRef,
    setPages,
    tailLow,
    setTailStart,
    settleHistoryRead,
  }: Context,
  page: MessagePage<Turn>,
  cursor: PageCursor,
): Turn[] {
  const latest = cursor === null;
  if (latest) {
    tailLow.current = rangeOf(page.messages)?.low ?? null;
    setTailStart(tailLow.current);
  }
  const saved = turnsRef.current.flatMap((turn) =>
    typeof turn.id === "number" ? [turn.id] : [],
  );
  const topSavedId = saved.length > 0 ? Math.max(...saved) : null;
  setTurns((previous) => mergeTurns(previous, page, latest));
  setPages((previous) => mergeRanges(previous, page, cursor, topSavedId));
  const merged = mergeTurns(turnsRef.current, page, latest);
  if (latest) settleHistoryRead(merged);
  return merged;
}

export type EdgeStatus = "loading" | "failed";

/** 받지 않은 줄을 여는 대상이다. 맡긴 일 카드처럼 메시지 번호 없이 실행 번호만 아는 자리는 `executionId` 를 쓴다. */
export type OpenTarget = { messageId: number } | { executionId: number };

/**
 * 이동의 끝이다. `moved` 는 그 줄로 갔고, `missing` 은 받지 못했거나 받은 줄에 없고, `stale` 은 그사이 다른 자리를 눌렀거나 대화를 옮겼다.
 */
export type MoveResult = "moved" | "missing" | "stale";

/** 받은 줄 가운데 그 실행 번호의 답이나 그 실행이 남긴 결과 메시지(지켜보기)다. */
function answerOf(turns: Turn[], executionId: number) {
  return turns.find(
    (turn): turn is Turn & { id: number } =>
      turn.role !== "USER" &&
      turn.executionId === executionId &&
      typeof turn.id === "number",
  );
}

function targetId(turns: Turn[], target: OpenTarget): number | undefined {
  if ("executionId" in target) return answerOf(turns, target.executionId)?.id;
  return turns.some((turn) => turn.id === target.messageId)
    ? target.messageId
    : undefined;
}

type PagesContext = Context &
  Pick<
    ConversationSessionState,
    | "pages"
    | "conversationIdRef"
    | "selectionVersion"
    | "setNotFound"
    | "setJumpTarget"
    | "tailStart"
  >;

/**
 * 맨 위와 빈 구간 끝에서 이어 받고, 받지 않은 줄을 주변째 연다(chat-paging 설계 「스크롤」, 「받지 않은 줄로 이동」).
 *
 * <p>끝마다 요청은 하나다. 실패하면 그 끝을 실패로 두고 「다시 시도」 가 같은 커서로 다시 묻는다. 다른 대화로 옮긴
 * 뒤 온 응답은 `selectionVersion` 으로 버린다.
 */
export function useMessagePages(context: PagesContext) {
  const { pages, conversationIdRef, selectionVersion, setNotFound } = context;
  const [edges, setEdges] = useState<Record<string, EdgeStatus>>({});
  const inFlight = useRef(new Set<string>());
  // 몇 번째 이동인지다. 메시지로 가는 길이 여럿이라 한 번호를 함께 쓴다.
  const moves = useRef(0);
  const [openFailed, setOpenFailed] = useState(false);
  const openFailedTimer = useRef<number | undefined>(undefined);
  useEffect(() => () => window.clearTimeout(openFailedTimer.current), []);

  /** 받지 않은 원문을 열지 못했다고 목록 아래에 잠시 알린다(chat-paging 설계 DECISION6). */
  function notifyOpenFailed() {
    setOpenFailed(true);
    window.clearTimeout(openFailedTimer.current);
    openFailedTimer.current = window.setTimeout(
      () => setOpenFailed(false),
      3000,
    );
  }

  const setEdge = (key: string, status: EdgeStatus | null) =>
    setEdges((previous) => {
      const next = { ...previous };
      if (status === null) delete next[key];
      else next[key] = status;
      return next;
    });

  async function loadEdge(cursor: EdgeCursor) {
    const id = conversationIdRef.current;
    const key = edgeKey(cursor);
    if (id === null || inFlight.current.has(key)) return;
    const version = selectionVersion.current;
    inFlight.current.add(key);
    setEdge(key, "loading");
    try {
      const page = await readMessagePage(id, cursor);
      if (selectionVersion.current !== version) return;
      applyMessagePage(context, page, cursor);
      setEdge(key, null);
    } catch (reason) {
      if (selectionVersion.current !== version) return;
      if (
        reason instanceof PageError &&
        reason.code === "CONVERSATION_NOT_FOUND"
      )
        setNotFound(true);
      else setEdge(key, "failed");
    } finally {
      inFlight.current.delete(key);
    }
  }

  /**
   * 그 줄이 받은 줄에 없으면 주변 30개를 받아 합친다. 합친 뒤의 줄을 돌려주고, 받지 못하면 `null` 이다.
   * 그 줄로 옮기려면 `moveTo` 를 쓴다.
   */
  async function openMessage(target: OpenTarget): Promise<Turn[] | null> {
    const turns = context.turnsRef.current;
    if (targetId(turns, target) !== undefined) return turns;
    const id = conversationIdRef.current;
    if (id === null) return null;
    const version = selectionVersion.current;
    try {
      const page = await readMessagePage(
        id,
        "messageId" in target
          ? { around: target.messageId }
          : { aroundExecution: target.executionId },
      );
      if (selectionVersion.current !== version) return null;
      return applyMessagePage(
        context,
        page,
        "messageId" in target
          ? { around: target.messageId }
          : { aroundExecution: target.executionId },
      );
    } catch {
      return null;
    }
  }

  /** 이동을 새로 시작한다. 돌려받은 함수는 그 뒤에 다른 이동이 없고 대화도 그대로인지 본다. */
  function startMove(): () => boolean {
    const turn = ++moves.current;
    const version = selectionVersion.current;
    return () => moves.current === turn && selectionVersion.current === version;
  }

  /**
   * 그 줄을 받아 열고 간다. 답장 상자, 답 안의 대화 링크, 주소 진입, 카드 이동이 모두 이 함수로 가서, 앞 이동의 기록이 늦게 와도 뒤에 누른 자리를
   * 덮지 않는다.
   *
   * @param notify 받지 못했을 때 알리는가. 카드로 이어 가는 이동은 알리지 않는다
   */
  async function moveTo(
    target: OpenTarget,
    { notify = true }: { notify?: boolean } = {},
  ): Promise<MoveResult> {
    const isLatest = startMove();
    const loaded = await openMessage(target);
    if (!isLatest()) return "stale";
    const id = loaded === null ? undefined : targetId(loaded, target);
    if (id === undefined) {
      if (notify) notifyOpenFailed();
      return "missing";
    }
    context.setJumpTarget(id);
    return "moved";
  }

  return {
    pages,
    /** 끝부분의 시작 번호다. 「새 메시지」 단추가 이 번호 이상의 줄만 본다 */
    tailStart: context.tailStart,
    edges: pageEdges(pages),
    edgeStatus: edges,
    loadEdge,
    openMessage,
    openFailed,
    startMove,
    moveTo,
    /** 이동을 마쳐 갈 자리를 비운다 */
    clearJump: () => context.setJumpTarget(null),
  };
}
export type MessagePaging = ReturnType<typeof useMessagePages>;
