/**
 * 맡긴 일의 작업 과정 줄을 비서가 한 일과 같은 항목으로 바꾼다(docs/features/agent/multi-task-card/spec.md 의 DECISION64).
 * Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
 */
import type { SubtaskStep } from "@/lib/work-report";
import type { ActivityItem } from "./activity-state.ts";

/** 서버가 준 차례대로 끝난 도구 항목을 만든다. 막힘이 실패보다 먼저다. */
export function stepItems(steps: SubtaskStep[]): ActivityItem[] {
  return steps.map((step, index) => ({
    key: `${index}`,
    kind: "tool",
    name: step.toolName,
    connector: step.connector,
    purpose: step.purpose ?? undefined,
    detail: step.detail,
    model: null,
    inputTokens: null,
    outputTokens: null,
    durationMs: step.durationMs,
    state: step.blocked ? "blocked" : step.failed ? "failed" : "done",
    pairKey: null,
  }));
}
