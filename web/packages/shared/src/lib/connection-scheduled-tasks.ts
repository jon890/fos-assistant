import type { components } from "../../build/contracts/control-plane.ts";

/**
 * 플러그인이 선언한 정기 작업의 연결 쪽 상태다(docs/features/proactive/spending-review/design.md 의 「연결이 만든 작업의 수명」).
 * `state` 는 그 사용자의 작업 상태(`ACTIVE`, `PAUSED`, `ARCHIVED`)이거나, 작업 수 상한이라 만들지 못한 `LIMIT_REACHED` 다.
 */
export type ScheduledTaskState = {
  key: string;
  title: string;
  state: components["schemas"]["ScheduledTaskStateView"]["state"];
};

const SCHEDULED_TASK_STATES: readonly ScheduledTaskState["state"][] = [
  "ACTIVE",
  "PAUSED",
  "ARCHIVED",
  "LIMIT_REACHED",
];

/**
 * Control Plane 응답의 정기 작업 칸에서 모양이 맞는 줄만 옮긴다. 칸이 없는 옛 응답과 목록이 아닌 값은 빈 목록이다.
 * 계약 밖 칸은 옮기지 않는다.
 */
export function safeScheduledTasks(value: unknown): ScheduledTaskState[] {
  if (!Array.isArray(value)) return [];
  return value.flatMap((row) => {
    if (typeof row !== "object" || row === null) return [];
    const { key, title, state } = row as Record<string, unknown>;
    if (typeof key !== "string" || typeof title !== "string") return [];
    if (!SCHEDULED_TASK_STATES.includes(state as ScheduledTaskState["state"]))
      return [];
    return [{ key, title, state: state as ScheduledTaskState["state"] }];
  });
}

/** 상한에 막혀 켜지 못한 정기 작업마다 한 줄 안내다. 없으면 빈 목록이다. */
export function scheduledTaskLimitNotices(
  tasks: readonly ScheduledTaskState[] | undefined,
): string[] {
  return (tasks ?? [])
    .filter((task) => task.state === "LIMIT_REACHED")
    .map((task) => `예약 작업이 가득 차 「${task.title}」 을 켜지 못했어요`);
}
