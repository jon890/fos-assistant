import { Notice } from "@/components/ui/notice";
import {
  scheduledTaskLimitNotices,
  type ScheduledTaskState,
} from "@/lib/connection-scheduled-tasks";

/** 연결 화면에서 작업 수 상한 때문에 켜지 못한 정기 작업을 알린다. 알릴 것이 없으면 아무것도 그리지 않는다. */
export function ScheduledTaskNotice({
  tasks,
}: {
  tasks: readonly ScheduledTaskState[] | undefined;
}) {
  const lines = scheduledTaskLimitNotices(tasks);
  if (lines.length === 0) return null;
  return (
    <Notice variant="warning" role="status" data-testid="scheduled-task-limit">
      {lines.join(" ")}
    </Notice>
  );
}
