import Link from "next/link";
import { ExecutionEventRow, type MergedEventRow } from "./execution-event-row";
import type { ExecutionEventView, ExecutionTreeNode } from "./execution-tree";
import { ModelCallRow, ModelCallSummary } from "./model-calls";
import {
  agentLabel,
  formatDuration,
  formatDurationFor,
  formatTokens,
} from "../../lib/format.ts";
import { placeCalls } from "../../lib/model-calls.ts";
import { recordedTierLabel } from "../../lib/model-tiers.ts";
import { executionProviderLabel } from "../../lib/provider-label.ts";
import {
  isIntentJudgeNode,
  isUnrecordedAgentlessChild,
} from "../../lib/intent-judgment.ts";

/**
 * 서버가 여덟에서 자르지만(`ExecutionTreeService.MAX_DEPTH`), 화면도 스스로 멈춘다.
 *
 * <p>**서버의 값과 같아야 한다.** 서버가 더 깊이 내려 보내면 화면이 그리지 않는 깊이에
 * `truncated` 가 실려, 위쪽 안내도 아래쪽 줄도 없이 조용히 잘린 트리가 된다.
 * 한쪽을 바꾸면 다른 쪽도 바꾼다.
 */
const MAX_DEPTH = 8;

/**
 * 관리자 실행 상세에서 트리의 다른 실행을 그 실행의 상세로 여는 링크다. 맡긴 실행의 준비 시간과 모델 왕복은 그 실행의 상세에서 본다.
 * 일반 사용자 화면과 작업 과정 패널은 넘기지 않는다.
 *
 * @property current 지금 열린 실행. 이 노드는 링크로 만들지 않는다
 */
export type ExecutionNodeLink = {
  href: (executionId: number) => string;
  current: number;
};

/**
 * `TOOL_STARTED` 를 그 뒤의 `TOOL_COMPLETED` 와 짝지어 한 줄로 만든다.
 *
 * <p>짝이 없으면 그대로 한 줄로 남는다. 도구 이름별로 큐를 둬 겹친 호출도 순서대로 짝짓는다.
 *
 * <p>`SUBAGENT_STARTED` 는 자식 노드 유무와 관계없이 언제나 한 줄로 그린다. 자식 실행이 그 하위
 * 에이전트에서 났는지 짝지을 방법이 없어서다. 자식 실행에는 어느 사건에서 났는지가 적혀 있지 않고,
 * Hermes v0.21.0 은 하위 에이전트 이름조차 보내지 않아 이름으로도 맞출 수 없다. 실제 하위 에이전트가
 * 자식 실행 줄을 남기는 경로가 생기면 이 줄과 한 번 겹쳐 보일 수 있는데, 겹쳐 보이는 쪽이 사건이
 * 통째로 사라지는 쪽보다 낫다. Memory 제안 실행처럼 하위 에이전트가 아닌 자식이 달려도 이 줄이
 * 사라지면 안 되기 때문이다.
 */
export function mergeEvents(
  events: readonly ExecutionEventView[],
): MergedEventRow[] {
  const rows: MergedEventRow[] = [];
  const pendingByTool = new Map<
    string,
    Extract<MergedEventRow, { kind: "tool" }>[]
  >();

  for (const event of events) {
    switch (event.eventType) {
      case "RUN_STARTED":
      case "RUN_COMPLETED":
        break;
      case "RUN_CANCELLED":
        rows.push({ kind: "cancelled", key: event.sequence });
        break;
      case "RUN_FAILED":
        rows.push({ kind: "error", key: event.sequence, detail: event.detail });
        break;
      case "TOOL_STARTED": {
        const row: Extract<MergedEventRow, { kind: "tool" }> = {
          kind: "tool",
          key: event.sequence,
          toolName: event.toolName,
          connector: event.connector ?? null,
          delegatedAgentName: event.delegatedAgentName ?? null,
          durationMs: null,
          detail: event.detail,
          finished: false,
        };
        rows.push(row);
        const name = event.toolName ?? "";
        const queue = pendingByTool.get(name) ?? [];
        queue.push(row);
        pendingByTool.set(name, queue);
        break;
      }
      case "TOOL_COMPLETED": {
        const name = event.toolName ?? "";
        const row = pendingByTool.get(name)?.shift();
        if (row) {
          row.durationMs = event.durationMs;
          row.connector = row.connector ?? event.connector ?? null;
          row.delegatedAgentName =
            row.delegatedAgentName ?? event.delegatedAgentName ?? null;
          row.detail = event.detail || row.detail;
          row.finished = true;
        } else {
          rows.push({
            kind: "tool",
            key: event.sequence,
            toolName: event.toolName,
            connector: event.connector ?? null,
            delegatedAgentName: event.delegatedAgentName ?? null,
            durationMs: event.durationMs,
            detail: event.detail,
            finished: true,
          });
        }
        break;
      }
      case "SUBAGENT_STARTED":
        rows.push({
          kind: "subagent",
          key: event.sequence,
          subagentName: event.subagentName,
          detail: event.detail,
          usageStatus: event.subagentUsageStatus ?? null,
        });
        break;
      case "SUBAGENT_COMPLETED":
        // 시작 사건에서 이미 한 줄로 그렸다.
        break;
      case "PROVIDER_SWITCHED":
        break;
      case "INTENT_JUDGED":
        rows.push({
          kind: "judged",
          key: event.sequence,
          detail: event.detail,
        });
        break;
    }
  }
  return rows;
}

/** 노드 하나다. 자기 자신을 자식으로 다시 그린다. */
export function ExecutionNode({
  node,
  depth,
  isAdmin,
  showRuntime,
  nodeLink,
}: {
  node: ExecutionTreeNode;
  depth: number;
  isAdmin: boolean;
  showRuntime: boolean;
  nodeLink?: ExecutionNodeLink;
}) {
  // 답 중 글 판단 줄은 관리자가 판단이 맞았는지 보는 기록이다(mid-turn-message 스펙 REQ9). 사용자 본인의 실행 상세에는 그리지 않는다.
  const judge = isIntentJudgeNode(node);
  if (!isAdmin && (judge || (depth > 0 && isUnrecordedAgentlessChild(node))))
    return null;
  const stoppedByScreen = depth >= MAX_DEPTH;
  const rows = mergeEvents(node.events);
  // 모델 호출은 관리자 실행 상세에만 그린다. 대화 안 작업 과정은 관리자가 열어도 그리지 않는다.
  const calls = showRuntime ? (node.modelCalls ?? []) : [];
  const startedAt = new Map(
    node.events.map((event) => [event.sequence, event.occurredAt]),
  );
  // 에이전트 코드는 내부 값이라 관리자에게만 이름 대신 쓴다.
  const label = judge
    ? "답 중 글 판단"
    : isAdmin
      ? (node.agentName ?? node.agentCode ?? `실행 #${node.executionId}`)
      : agentLabel(node.agentName);
  const showsTruncated =
    node.truncated || (stoppedByScreen && node.children.length > 0);

  return (
    <li
      className={`min-w-0 ${depth === 0 ? "" : "ml-3"}`}
      data-testid="execution-node"
    >
      <div className="min-w-0 border-l border-border pl-3">
        <p className="truncate text-sm font-medium">
          {nodeLink && node.executionId !== nodeLink.current ? (
            // 트리의 노드 수가 정해져 있지 않아 미리 읽지 않는다(rule-61).
            <Link
              href={nodeLink.href(node.executionId)}
              prefetch={false}
              className="underline-offset-4 hover:underline"
              data-testid="execution-node-link"
            >
              {label}
            </Link>
          ) : (
            label
          )}
        </p>
        {showRuntime ? (
          <>
            <p
              className="truncate text-xs text-muted-foreground"
              data-testid="execution-node-runtime"
            >
              {[executionProviderLabel(node), node.model]
                .filter(Boolean)
                .join(" · ") || "모델 정보 없음"}
              {node.modelTier ? ` · ${tierLabel(node.modelTier)}` : ""}
              {node.reasoningEffort
                ? ` · ${effortLabel(node.reasoningEffort, node.reasoningEffortSource)}`
                : ""}
            </p>
            <p
              className="text-xs text-muted-foreground"
              data-testid="execution-node-tokens"
            >
              입력 {formatTokens(node.inputTokens)} · 출력{" "}
              {formatTokens(node.outputTokens)}
              {node.cachedInputTokens === undefined ||
              node.cachedInputTokens === null
                ? ""
                : ` · 캐시 ${formatTokens(node.cachedInputTokens)}`}
              {node.latencyMs === null
                ? ""
                : ` · ${formatDuration(node.latencyMs)}`}
            </p>
            <ModelCallSummary
              calls={calls}
              missing={node.modelCallsMissing ?? false}
              toolDurations={rows.flatMap((row) =>
                row.kind === "tool" ? [row.durationMs] : [],
              )}
            />
          </>
        ) : (
          <p className="text-xs text-muted-foreground">
            {node.modelTier ? tierLabel(node.modelTier) : "단계 미확인"}
            {node.latencyMs === null
              ? ""
              : ` · ${formatDurationFor(node.latencyMs, false)}`}
          </p>
        )}
        <ul className="min-w-0">
          {placeCalls(rows, calls, (row) => startedAt.get(row.key)).map(
            (item, index) =>
              item.kind === "call" ? (
                <ModelCallRow key={`call-${index}`} call={item.call} />
              ) : (
                <ExecutionEventRow
                  key={item.row.key}
                  row={item.row}
                  isAdmin={isAdmin}
                />
              ),
          )}
          {!stoppedByScreen &&
            node.children.map((child) => (
              <ExecutionNode
                key={child.executionId}
                node={child}
                depth={depth + 1}
                isAdmin={isAdmin}
                showRuntime={showRuntime}
                nodeLink={nodeLink}
              />
            ))}
          {showsTruncated ? (
            <li className="truncate text-xs text-muted-foreground">
              이전 실행은 표시되지 않아요
            </li>
          ) : null}
        </ul>
      </div>
    </li>
  );
}

function tierLabel(tier: NonNullable<ExecutionTreeNode["modelTier"]>): string {
  return recordedTierLabel(tier);
}

function effortLabel(
  effort: string,
  source: ExecutionTreeNode["reasoningEffortSource"],
): string {
  if (source === "PROFILE_DEFAULT") return `기본 강도 ${effort}`;
  if (source === "AGENT_DEFAULT") return `에이전트 기본 강도 ${effort}`;
  if (source === "UNKNOWN") return "강도 미확인";
  return `선택한 강도 ${effort}`;
}
