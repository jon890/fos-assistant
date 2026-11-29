import type { Dispatch, SetStateAction } from "react";
import { stopTask } from "@/lib/handoff-api";
import {
  taskActive,
  taskStopNotice,
  type TaskCard,
  type TaskStop,
} from "@/lib/task-card";
import type { SidePanelTarget } from "./conversation-session-types";
import type { TaskStopOutcome } from "./task-card-menu";

/** 대화 안의 그 맡긴 일 카드로 간다. 옆 패널과 위쪽 안내가 부른다. */
export function scrollToTask(taskId: number) {
  const element = document.querySelector<HTMLElement>(
    `[data-testid="task-card"][data-task-id="${taskId}"]:not([data-in-panel])`,
  );
  element?.scrollIntoView({ block: "center" });
}

/**
 * 맡긴 일 카드 「⋯」 의 두 행동이다(single-chat-ui spec REQ9, DECISION29). 「진행 내역 보기」 는 그 카드의 기준 실행으로 작업 과정 패널을
 * 열고, 「그만두기」 는 서버에 그만두기를 보내 답을 카드 목록에 반영한 뒤 카드 안에 보일 한 줄과 그 뒤 상태를 돌려준다.
 */
export function taskStopActions({
  conversationId,
  setPanelTarget,
  applyStop,
}: {
  conversationId: string | null;
  setPanelTarget: Dispatch<SetStateAction<SidePanelTarget | null>>;
  applyStop: (taskId: number, stop: TaskStop) => void;
}) {
  return {
    onHistory: (card: TaskCard) =>
      setPanelTarget({
        kind: "activity",
        target: { mode: "saved", executionId: card.taskId },
      }),
    onStop: async (card: TaskCard): Promise<TaskStopOutcome> => {
      if (conversationId === null)
        return { ok: false, message: "대화를 찾지 못했어요." };
      const result = await stopTask(conversationId, card.taskId);
      if (!result.ok) return { ok: false, message: result.message };
      applyStop(card.taskId, result.data);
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
  };
}
