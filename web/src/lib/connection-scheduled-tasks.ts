/**
 * 플러그인이 선언한 정기 작업의 연결 쪽 상태다(docs/features/proactive/spending-review/design.md 의 「연결이 만든 작업의 수명」).
 * `state` 는 그 사용자의 작업 상태(`ACTIVE`, `PAUSED`, `ARCHIVED`)이거나, 작업 수 상한이라 만들지 못한 `LIMIT_REACHED` 다.
 */
export type ScheduledTaskState = {
  key: string;
  title: string;
  state: string;
};

/** 상한에 막혀 켜지 못한 정기 작업마다 한 줄 안내다. 없으면 빈 목록이다. */
export function scheduledTaskLimitNotices(
  tasks: readonly ScheduledTaskState[] | undefined,
): string[] {
  return (tasks ?? [])
    .filter((task) => task.state === "LIMIT_REACHED")
    .map((task) => `예약 작업이 가득 차 「${task.title}」 을 켜지 못했어요`);
}
