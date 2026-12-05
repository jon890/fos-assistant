import type { ActivityOutcome, ActivityUse } from "@/lib/tool-kind";
import { isReadableDetail } from "../../../../packages/shared/src/lib/tool-label.ts";
import {
  activityLabel,
  type ActivityItem,
  type ActivityState,
} from "./activity-state.ts";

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

/**
 * 도는 작업 과정의 지금 하는 일 문장과 대상이다. 알약과 위 막대 이름 아래 한 줄이 함께 쓴다
 * (docs/features/chat/assistant-presence/spec.md 의 DECISION16). 걸린 시간은 넣지 않는다.
 *
 * <p>도는 항목이나 비서 안내 가운데 마지막 것을 쓰고, 비서 안내면 "비서 안내: " 를 앞에 붙인다. 없으면 "준비하고 있어요" 다.
 * 대상은 사람 말로 쓰인 검색어와 사진 질문만 보인다(ADR-038). 끝난 작업 과정은 고를 항목이 없다.
 */
export function runningLine(state: ActivityState): {
  label: string;
  target: string | null;
} {
  const latest = latestRunning(state);
  const label = latest
    ? `${latest.kind === "interim" ? "비서 안내: " : ""}${activityLabel(latest)}`
    : "준비하고 있어요";
  const target =
    latest?.kind === "tool" && latest.detail && isReadableDetail(latest.name)
      ? latest.detail
      : null;
  return { label, target };
}

/** 도는 작업 과정에서 지금 하는 일로 보일 항목이다. 끝났거나 아직 없으면 null 이다 */
export function latestRunning(state: ActivityState): ActivityItem | null {
  if (state.endedAt !== null) return null;
  return (
    state.items.findLast(
      (item) => item.state === "running" || item.kind === "interim",
    ) ?? null
  );
}
