import type { Dispatch, SetStateAction } from "react";
import { originalRequest, taskCardKey, type TaskCard } from "@/lib/task-card";
import type { SidePanelTarget } from "./conversation-session-types";
import type { Turn } from "./message-types";
import { scrollToTask } from "./task-stop-actions";
import type { MessagePaging } from "./use-message-pages";

/** 받은 줄 가운데 그 실행 번호의 답이나 그 실행이 남긴 결과 메시지(지켜보기)다. 「대화에서 보기」 진입도 쓴다 */
export function answerOf(turns: Turn[], executionId: number) {
  return turns.find(
    (turn): turn is Turn & { id: number } =>
      turn.role !== "USER" &&
      turn.executionId === executionId &&
      typeof turn.id === "number",
  );
}

/**
 * 맡긴 일 카드에서 대화의 줄로 가는 동작이다. 카드가 달린 답이나 결과가 아직 받지 않은 줄이면 그 주변을 받아 연다
 * (chat-paging 설계 「받지 않은 줄로 이동」). 실행 번호만 알면 `aroundExecution` 으로 연다.
 */
export function taskCardNavigation({
  paging,
  shownAnswers,
  setPanelTarget,
  setDraft,
  hasMessage,
  shownMessage,
}: {
  paging: MessagePaging;
  /** 그 메시지를 이미 받았는가 */
  hasMessage: (messageId: number) => boolean;
  /** 그 메시지가 지금 고른 버전에서 그려지는가 */
  shownMessage: (messageId: number) => boolean;
  /** 카드를 그린 답의 실행 번호다. 그 답이 지금 보이면 버전을 고르지 않고 카드로 간다 */
  shownAnswers: ReadonlySet<number>;
  setPanelTarget: Dispatch<SetStateAction<SidePanelTarget | null>>;
  setDraft: (text: string) => void;
}) {
  return {
    /** 「결과 보기」 다. 결과 메시지 번호나 결과 실행 번호의 답으로 간다. */
    onResult: async (card: TaskCard) => {
      const target =
        card.resultMessageId !== null
          ? { messageId: card.resultMessageId }
          : card.resultExecutionId !== null
            ? { executionId: card.resultExecutionId }
            : null;
      if (target === null) return;
      const loaded = await paging.openMessage(target);
      if (loaded === null) return;
      const id =
        "messageId" in target
          ? target.messageId
          : answerOf(loaded, target.executionId)?.id;
      if (id !== undefined) paging.jumpTo(id);
    },
    /** 「다시 맡기기」 다. 원래 요청을 입력창에 채운다. 그 답을 받지 않았으면 답을 열어 묶음의 질문을 읽는다. */
    onRetry: async (card: TaskCard) => {
      // 맡긴 답이 없는 카드(사람이 `/` 스킬로 맡긴 일)는 그 질문이 원래 요청이다.
      if (card.answerExecutionId === null) {
        const asked =
          card.anchorMessageId === null
            ? null
            : await paging.openMessage({ messageId: card.anchorMessageId });
        const question = asked?.find(
          (turn) => turn.id === card.anchorMessageId,
        );
        if (question) setDraft(question.content);
        return;
      }
      const loaded = await paging.openMessage({
        executionId: card.answerExecutionId,
      });
      const request =
        loaded === null
          ? null
          : originalRequest(loaded, card.answerExecutionId);
      if (request === null) return;
      setDraft(request);
      document
        .querySelector<HTMLElement>('textarea[aria-label="메시지"]')
        ?.focus();
    },
    /**
     * 그 카드로 간다. 사람 차례가 되어 옮긴 카드는 옮긴 자리의 메시지를, 그 밖은 카드가 달린 답이나 `/` 질문을 받지 않았으면 먼저 연다
     * (work-in-view design 의 REQ4). 답이 이전 버전으로 숨었으면 그 답을 연다.
     */
    goTo: async (card: TaskCard) => {
      setPanelTarget(null);
      const near =
        card.movedAfterMessageId ??
        (card.answerExecutionId === null ? card.anchorMessageId : null);
      if (near !== null) {
        // 지금 그린 줄에 있으면 카드가 이미 그려져 있어 바로 간다. 받았지만 다른 버전에 숨었으면 그 버전을 열고,
        // 받지 않았으면 그 주변을 받아 그린 뒤 간다.
        if (
          !shownMessage(near) &&
          (hasMessage(near) ||
            (await paging.openMessage({ messageId: near })) !== null)
        )
          paging.jumpTo(near);
      } else if (
        card.answerExecutionId !== null &&
        !shownAnswers.has(card.answerExecutionId)
      ) {
        const loaded = await paging.openMessage({
          executionId: card.answerExecutionId,
        });
        const answer =
          loaded && answerOf(loaded, card.answerExecutionId as number);
        if (answer) paging.jumpTo(answer.id);
      }
      // 버전을 바꾸거나 답을 받았으면 카드가 그려진 다음 그림에서 찾는다. 버전을 바꾸는 그림이 한 번 더 늦을 수 있어 그려질 때까지 몇 그림 기다린다.
      scrollWhenDrawn(taskCardKey(card));
    },
  };
}

/**
 * 카드가 그려지면 그 카드로 간다. 버전을 바꾸면 메시지로 가는 스크롤(`jumpToMessage`)이 카드를 그린 뒤에 돌아 카드를 다시 밀어낼 수 있어,
 * 간 뒤에도 몇 그림 동안 카드 머리가 화면에 있는지 보고 밀려났으면 다시 간다. 30 그림 안에 그려지지 않으면 그만둔다.
 */
function scrollWhenDrawn(key: string, settle = 10, limit = 30) {
  window.requestAnimationFrame(() => {
    const card = document.querySelector<HTMLElement>(
      `[data-testid="task-card"][data-task-key="${key}"]`,
    );
    if (card === null) {
      if (limit > 0) scrollWhenDrawn(key, settle, limit - 1);
      return;
    }
    const head =
      card.querySelector<HTMLElement>('[data-testid="task-card-name"]') ?? card;
    const box = head.getBoundingClientRect();
    // 대화 목록은 자기 영역 안에서 스크롤해, 창이 아니라 그 영역에 보이는지 본다.
    const area = (
      card.closest('[data-testid="message-scroll"]') ?? document.documentElement
    ).getBoundingClientRect();
    if (box.bottom <= area.top || box.top >= area.bottom) scrollToTask(key);
    if (settle > 0) scrollWhenDrawn(key, settle - 1, limit);
  });
}
