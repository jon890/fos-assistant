import type { ActivityOutcome, ActivityUse } from "@/lib/tool-kind";
import type { ActivityItem } from "./activity-state.ts";

export type { ActivityOutcome };

/** 흘러온 항목을 접힌 줄이 잇는 「쓴 것」 으로 바꾼다. 비서 안내는 쓴 것이 아니다. */
export function activityUses(items: ActivityItem[]): ActivityUse[] {
  return items.flatMap((item): ActivityUse[] =>
    item.kind === "tool"
      ? [{ kind: "TOOL", toolName: item.name, connector: item.connector }]
      : item.kind === "subagent"
        ? [{ kind: "SUBAGENT" }]
        : [],
  );
}

/** 흘러온 사건으로 끝난 블록이 어떻게 끝났는지 고른다. 중지가 오류보다 먼저다. 막힌 도구와 실패한 도구는 답을 실패로 만들지 않는다. */
export function activityOutcome(items: ActivityItem[]): ActivityOutcome {
  if (items.some((item) => item.state === "stopped")) return "stopped";
  if (
    items.some(
      (item) => item.state === "unfinished" || item.state === "result-missing",
    )
  )
    return "failed";
  return "done";
}
