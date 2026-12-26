import { describeError } from "../error-message.ts";
import { formatDuration, subagentLabel } from "../../lib/format.ts";
import { intentJudgmentLine } from "../../lib/intent-judgment.ts";
import {
  isReadableDetail,
  toolLabel,
  type ConnectorToolName,
} from "../../lib/tool-label.ts";

/** 여러 사건을 합쳐 그리려고 만든 한 줄이다. */
export type MergedEventRow =
  | {
      kind: "tool";
      key: number;
      toolName: string | null;
      /** 플러그인 도구의 서비스 이름과 도구 제목 */
      connector: ConnectorToolName | null;
      /** `agent_delegate` 의 맡은 에이전트 이름. Control Plane 이 맡긴 실행에서 정한다 */
      delegatedAgentName: string | null;
      durationMs: number | null;
      detail: string | null;
      finished: boolean;
    }
  | {
      kind: "subagent";
      key: number;
      subagentName: string | null;
      detail: string | null;
      usageStatus: "WAITING" | "RECORDED" | "UNCONFIRMED" | null;
    }
  | { kind: "error"; key: number; detail: string | null }
  | { kind: "judged"; key: number; detail: string | null }
  | { kind: "cancelled"; key: number };

/**
 * 실패 줄의 문구다. `detail` 에는 오류 코드가 온다.
 *
 * <p>코드 원문은 관리자에게만 안내 문구 뒤에 붙인다. 그 밖의 사용자에게는 안내 문구만 보이고,
 * 문구가 정해지지 않은 코드는 일반 문구로 바꾼다.
 */
function failureText(detail: string | null, isAdmin: boolean): string {
  if (!detail) return "실행 실패";
  if (!isAdmin)
    return `실행 실패: ${describeError(detail, "실행을 마치지 못했어요.")}`;
  const described = describeError(detail, detail);
  return described === detail
    ? `실행 실패: ${detail}`
    : `실행 실패: ${described} (${detail})`;
}

/** 도구 줄의 걸린 시간이다. 모르는 시간을 0ms 로 보이지 않는다(스펙 run-trace REQ1). */
function finishedText(row: Extract<MergedEventRow, { kind: "tool" }>): string {
  if (!row.finished) return "끝나지 않음";
  return row.durationMs === null ? "모름" : formatDuration(row.durationMs);
}

export function ExecutionEventRow({
  row,
  isAdmin,
}: {
  row: MergedEventRow;
  isAdmin: boolean;
}) {
  if (row.kind === "error") {
    return (
      <li
        className="truncate text-sm text-destructive"
        data-testid="execution-event-row"
      >
        {failureText(row.detail, isAdmin)}
      </li>
    );
  }
  if (row.kind === "judged") {
    return (
      <li
        className="truncate text-sm text-muted-foreground"
        data-testid="execution-event-row"
        data-kind="judged"
      >
        {intentJudgmentLine(row.detail)}
      </li>
    );
  }
  if (row.kind === "cancelled") {
    return (
      <li
        className="truncate text-sm text-muted-foreground"
        data-testid="execution-event-row"
      >
        중지됨
      </li>
    );
  }
  if (row.kind === "subagent") {
    return (
      <li
        className="truncate text-sm text-muted-foreground"
        data-testid="execution-event-row"
      >
        {/* 이름 칸에는 Hermes 의 id 가 올 수 있다. 관리자가 아니면 목표를 먼저 쓰고 목표가 없을 때만 이름을 쓴다. */}
        도우미:{" "}
        {isAdmin
          ? subagentLabel(row.subagentName, row.detail)
          : subagentLabel(
              row.detail?.trim() ? null : row.subagentName,
              row.detail,
            )}
        {isAdmin && row.subagentName?.trim() && row.detail
          ? ` · ${row.detail}`
          : ""}
        {usageStatusLabel(row.usageStatus)
          ? ` · ${usageStatusLabel(row.usageStatus)}`
          : ""}
      </li>
    );
  }
  const readable = isReadableDetail(row.toolName);
  return (
    <li data-testid="execution-event-row" data-tool={row.toolName ?? "도구"}>
      <p className="truncate text-sm text-muted-foreground">
        {toolLabel(row.toolName, false, row.connector, row.delegatedAgentName)}{" "}
        · {finishedText(row)}
        {row.finished && row.detail && readable ? ` · ${row.detail}` : ""}
      </p>
      {isAdmin && row.detail && !readable ? (
        // 명령과 도구 결과의 원본은 JSON 이나 내부 경로다. 관리자에게도 접어 두고 펼칠 때만 보인다.
        // 줄의 `truncate` 가 자르지 않게 줄 아래 따로 둔다.
        <details
          data-testid="activity-raw"
          className="min-w-0 text-xs text-muted-foreground"
        >
          <summary className="touch-area cursor-pointer">원본 보기</summary>
          <pre className="max-h-48 overflow-auto whitespace-pre-wrap break-all rounded-sm bg-muted p-2 font-mono text-xs">
            {`${row.toolName ?? "도구"}\n${row.detail}`}
          </pre>
        </details>
      ) : null}
    </li>
  );
}

/** 사용량 보완은 실행 성공과 별개라 실패 상태와 같은 모양이나 문구를 쓰지 않는다. */
function usageStatusLabel(
  status: Extract<MergedEventRow, { kind: "subagent" }>["usageStatus"],
): string | null {
  if (status === "WAITING") return "수치 확인 중";
  if (status === "UNCONFIRMED") return "사용량 미확인";
  if (status === "RECORDED") return "수치 확인됨";
  return null;
}
