import type { TaskCard } from "../../src/lib/task-card.ts";

export function taskCardFixture(
  fields: Pick<TaskCard, "answerExecutionId" | "state" | "startedAt"> &
    Partial<TaskCard>,
): TaskCard {
  return {
    taskId: null,
    workId: null,
    anchorMessageId: null,
    summarizing: false,
    resultDelivery: null,
    agent: null,
    handoffIds: [],
    approvalIds: [],
    resultMessageId: null,
    resultExecutionId: null,
    progress: null,
    subtasks: [],
    asks: [],
    title: null,
    delegationIds: typeof fields.taskId === "number" ? [fields.taskId] : [],
    workTitle: null,
    partial: false,
    plan: null,
    conditions: null,
    movedAt: null,
    movedAfterMessageId: null,
    orderExecutionId: null,
    ...fields,
  };
}
