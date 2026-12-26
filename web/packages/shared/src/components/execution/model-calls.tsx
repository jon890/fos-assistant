import {
  formatDuration,
  formatTokens,
  shortSession,
} from "../../lib/format.ts";
import { summarizeCalls, type ModelCallView } from "../../lib/model-calls.ts";

/** 이름을 모르는 하위 에이전트는 session 끝부분으로 구분한다. */
function helperLabel(call: ModelCallView): string {
  return call.subagentName?.trim() || shortSession(call.sessionId);
}

function unknownNote(count: number): string {
  return count === 0 ? "" : ` (모름 ${count}개 제외)`;
}

/** 모델 호출 한 줄이다. 관리자 실행 상세에만 그린다. */
export function ModelCallRow({ call }: { call: ModelCallView }) {
  return (
    <li
      className="text-sm text-muted-foreground"
      data-testid="execution-model-call"
      data-child={call.child}
      title={call.child ? call.sessionId : undefined}
    >
      {call.child ? `도우미 ${helperLabel(call)} · ` : ""}모델 응답 ·{" "}
      {call.durationMs === null ? "모름" : formatDuration(call.durationMs)} ·
      입력 {formatTokens(call.inputTokens)} · 캐시{" "}
      {call.cacheReadTokens === null
        ? "미보고"
        : formatTokens(call.cacheReadTokens)}{" "}
      · 출력 {formatTokens(call.outputTokens)}
    </li>
  );
}

/**
 * 노드 머리의 모델 호출 요약이다. 기록이 없으면 없다는 한 줄만 그린다.
 *
 * @param toolDurations 그 노드의 도구 줄마다 걸린 시간. 모르면 null 이다
 */
export function ModelCallSummary({
  calls,
  missing,
  toolDurations,
}: {
  calls: readonly ModelCallView[];
  missing: boolean;
  toolDurations: readonly (number | null)[];
}) {
  const summary = summarizeCalls(calls, toolDurations);
  return (
    <div className="text-xs text-muted-foreground">
      <p data-testid="execution-node-model-calls">
        {summary.calls === 0
          ? "모델 호출 기록이 없어요"
          : [
              `모델 호출 ${summary.calls}번`,
              `모델 시간 합 ${formatDuration(summary.modelMs)}${unknownNote(summary.modelUnknown)}`,
              `도구 시간 합 ${formatDuration(summary.toolMs)}${unknownNote(summary.toolUnknown)}`,
              ...(summary.slowestMs === null
                ? []
                : [`가장 느린 호출 ${formatDuration(summary.slowestMs)}`]),
            ].join(" · ")}
      </p>
      {missing ? (
        <p data-testid="execution-node-calls-missing">
          빠진 모델 호출 기록이 있어요
        </p>
      ) : null}
    </div>
  );
}
