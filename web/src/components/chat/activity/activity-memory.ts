import type { MemoryUse } from "@/lib/memory-use-api";
import { bareName } from "../../../../packages/shared/src/lib/tool-label.ts";
import { shownToolName, type ActivityItem } from "./activity-state.ts";

/** 「기억을 떠올렸어요」 줄로 보이는 도구다. 중계 도구로 부른 것도 실제 이름으로 본다. */
export function isMemoryReadItem(item: ActivityItem): boolean {
  return (
    item.kind === "tool" && bareName(shownToolName(item)) === "memory_read"
  );
}

/** 기억 줄마다 붙일 기억이다. 기억 줄을 찾지 못한 기억은 `orphans` 에 남는다. */
export type MemoryLines = {
  byItem: Map<string, MemoryUse[]>;
  orphans: MemoryUse[];
};

/**
 * 답이 읽은 기억을 작업 과정의 「기억을 떠올렸어요」 줄에 붙인다.
 *
 * <p>기억은 Control Plane 이 지금 권한으로 거른 「참고한 기억」 목록에서만 온다. 줄에는 기억 번호가 없으므로 도구 호출 id 로 연결한다.
 * 호출 id 가 있는데 맞는 줄이 없는 기억은 `orphans` 에 둔다. 남의 기억을 읽어 제목이 없는 줄에 엉뚱한 제목이 붙지 않게 하려는 것이다.
 * 호출 id 를 남기기 전에 저장된 옛 기억만 아직 짝이 없는 성공한 기억 줄에 읽은 순서대로 붙인다. 그래도 남으면 마지막 기억 줄에, 기억 줄이
 * 하나도 없으면 `orphans` 에 둔다. 다른 실행에 맡긴 줄은 이 답의 목록에 없는 기억을 읽으므로 붙이지 않는다.
 */
export function memoryLines(
  items: ActivityItem[],
  uses: MemoryUse[],
): MemoryLines {
  const byItem = new Map<string, MemoryUse[]>();
  const lines = items.filter((item) => isMemoryReadItem(item) && !item.parent);
  // 같은 호출 id 가 두 줄 이상이면 어느 줄인지 모른다. 그런 id 로는 붙이지 않는다
  // 중계 줄은 실제 이름을 모르면 기억 줄로 세지 않으므로, 겹침은 이 답의 모든 도구 줄로 센다
  const seen = items
    .filter((item) => item.kind === "tool" && !item.parent)
    .map((item) => item.toolCallId);
  const exact = (line: ActivityItem) =>
    line.toolCallId !== undefined &&
    seen.indexOf(line.toolCallId) === seen.lastIndexOf(line.toolCallId);
  const add = (key: string, use: MemoryUse) =>
    byItem.set(key, [...(byItem.get(key) ?? []), use]);
  const legacy: MemoryUse[] = [];
  const orphans: MemoryUse[] = [];
  for (const use of uses) {
    const calls = use.toolCallIds ?? [];
    const matched = lines.filter(
      (line) => exact(line) && calls.includes(line.toolCallId!),
    );
    // 호출 id 가 있는데 맞는 줄이 없으면 어느 줄인지 모른다. 다른 줄에 붙이지 않고 맨 끝에 모은다
    if (matched.length === 0) (calls.length === 0 ? legacy : orphans).push(use);
    for (const line of matched) add(line.key, use);
  }
  const free = lines.filter(
    (line) => line.state === "done" && !byItem.has(line.key),
  );
  legacy.forEach((use, index) => {
    const line = free[index] ?? lines.at(-1);
    if (line) add(line.key, use);
    else orphans.push(use);
  });
  return { byItem, orphans };
}
