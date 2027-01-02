import type { Dispatch, SetStateAction } from "react";
import {
  answerDelegatedAsk,
  readSubtaskResult,
  readSubtaskSteps,
  stopSubtask,
  stopTask,
  stopWork,
} from "@/lib/handoff-api";
import {
  taskActive,
  taskCardKey,
  taskStopNotice,
  type TaskCard,
  type TaskStop,
} from "@/lib/task-card";
import type { SidePanelTarget } from "./conversation-session-types";
import type { AskAnswerOutcome } from "./delegated-ask-card";
import type { SubtaskStopOutcome } from "./task-card";
import type { TaskStopOutcome } from "./task-card-menu";

/** 대화 안의 그 카드로 간다. 열쇠는 `taskCardKey` 다. 위 막대 한 줄이 부른다. */
export function scrollToTask(key: string) {
  const element = document.querySelector<HTMLElement>(
    `[data-testid="task-card"][data-task-key="${key}"]`,
  );
  element?.scrollIntoView({ block: "center" });
}

/**
 * 맡긴 일 카드 「⋯」 의 두 행동이다(single-chat-ui spec REQ9, DECISION29). 일 카드의 그만두기는 일 그만두기 경로를 부른다. 「진행 내역 보기」 는 그 카드의 기준 실행으로 작업 과정 패널을
 * 열고, 「그만두기」 는 서버에 그만두기를 보내 답을 카드 목록에 반영한 뒤 카드 안에 보일 한 줄과 그 뒤 상태를 돌려준다.
 */
export function taskStopActions({
  conversationId,
  setPanelTarget,
  applyStop,
  applyCard,
}: {
  conversationId: string | null;
  setPanelTarget: Dispatch<SetStateAction<SidePanelTarget | null>>;
  applyStop: (key: string, stop: TaskStop) => void;
  /** 그 열쇠의 카드를 답의 카드로 바꾼다. 카드가 비면 다시 읽기만 한다 */
  applyCard: (key: string, card: TaskCard | null) => void;
}) {
  return {
    onHistory: (card: TaskCard) => {
      // 일 카드에는 기준 실행이 없어 메뉴에 이 항목이 없다(taskMenu).
      if (card.taskId === null) return;
      setPanelTarget({
        kind: "activity",
        target: { mode: "saved", executionId: card.taskId },
      });
    },
    onStop: async (card: TaskCard): Promise<TaskStopOutcome> => {
      if (conversationId === null)
        return { ok: false, message: "대화를 찾지 못했어요." };
      const result =
        card.taskId !== null
          ? await stopTask(conversationId, card.taskId)
          : await stopWork(conversationId, card.workId as number);
      if (!result.ok) return { ok: false, message: result.message };
      applyStop(taskCardKey(card), result.data);
      const after = result.data.card ?? card;
      const stopped =
        result.data.result === "STOPPED" ||
        (result.data.result === "ALREADY_ENDED" && taskActive(after));
      return {
        ok: true,
        notice: taskStopNotice(result.data.result),
        state: stopped ? "STOPPED" : after.state,
      };
    },
    // 큰 작업 카드 줄 하나와 그 뒤 줄만 그만둔다. 카드는 접지 않고 답의 카드로 바꾼다(multi-task-card spec REQ7).
    onStopSubtask: async (
      card: TaskCard,
      subtaskId: number,
    ): Promise<SubtaskStopOutcome> => {
      if (conversationId === null || card.workId === null)
        return { ok: false, message: "대화를 찾지 못했어요." };
      const result = await stopSubtask(conversationId, card.workId, subtaskId);
      if (!result.ok) return { ok: false, message: result.message };
      applyCard(taskCardKey(card), result.data.card);
      const line = (result.data.card ?? card).subtasks.find(
        (row) => row.subtaskId === subtaskId,
      );
      return {
        ok: true,
        notice: taskStopNotice(result.data.result),
        state:
          result.data.result === "STOPPED"
            ? "STOPPED"
            : (line?.state ?? "STOPPED"),
      };
    },
    // 질문 카드의 답을 보낸다. 대화에 메시지를 남기지 않는다. 성공이든 이미 답했거나 끝난 일이든 카드를 다시 읽어 서버 상태로 맞춘다(delegated-ask design 「답하기」).
    onAnswerAsk: async (
      card: TaskCard,
      askId: number,
      answers: string[][],
      selectedOptionIndexes: number[][],
    ): Promise<AskAnswerOutcome> => {
      if (conversationId === null || card.workId === null)
        return { ok: false, message: "대화를 찾지 못했어요." };
      const result = await answerDelegatedAsk(
        conversationId,
        card.workId,
        askId,
        answers,
        selectedOptionIndexes,
      );
      applyCard(taskCardKey(card), null);
      return result.ok
        ? { ok: true, answers: result.data.answers }
        : { ok: false, message: result.message };
    },
    subtaskResult: async (card: TaskCard, subtaskId: number) => {
      if (conversationId === null || card.workId === null) return null;
      const result = await readSubtaskResult(
        conversationId,
        card.workId,
        subtaskId,
      );
      return result.ok ? result.data : null;
    },
    subtaskSteps: async (card: TaskCard, subtaskId: number, last?: number) => {
      if (conversationId === null || card.workId === null) return null;
      const result = await readSubtaskSteps(
        conversationId,
        card.workId,
        subtaskId,
        last,
      );
      return result.ok ? result.data : null;
    },
  };
}
