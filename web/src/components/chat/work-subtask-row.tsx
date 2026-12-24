"use client";

import { ExpiredLogin } from "./expired-login";
import { BrowserWaitRow } from "./browser-wait-row";
import { ChevronRight } from "lucide-react";
import { useRef, useState, type ReactNode } from "react";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import { cn } from "cn";
import { labelIdentity } from "@/lib/delegation";
import { taskLook } from "@/lib/jelly-mood";
import { taskActive, taskStoppable, type TaskCard } from "@/lib/task-card";
import { reportPending, type WorkReport } from "@/lib/work-report";
import {
  subtaskOpen,
  subtaskStateText,
  type SubtaskLine,
  type SubtaskLineState,
} from "@/lib/work-card";
import type { Handoff } from "@/lib/handoff";
import { DelegatedAskCard } from "./delegated-ask-card";
import { HandoffCard } from "./handoff-list";
import type { TaskCardActions } from "./task-card";
import { touchTarget } from "./touch-target";
import { WorkKindIcon, WorkReportSection } from "./work-report-view";
import { handoffRetryProps, LineOffers } from "./work-steps-view";
import { SubtaskStop } from "./work-subtask-stop";
import { RecentSteps } from "./recent-steps";
import { SubtaskResultBody, useSubtaskResult } from "./work-subtask-result";

/**
 * 큰 작업 카드의 하위 작업 줄 하나다(multi-task-card spec 「하위 작업 줄의 상태」 표, REQ2, REQ5, REQ6, REQ7).
 *
 * <p>줄 이름, 맡은 에이전트, 상태 문구를 보인다. 맡은 에이전트의 보고가 있으면 일 종류 아이콘과 결과 한 줄을 더하고, 펼치면 그 줄의 부제,
 * 바뀐 칸, 행동 단추, 작업 과정을 그린다(REQ13, DECISION41). 보고가 없는 끝난 줄은 펼쳐 그 하위 작업의 결과 글을 한 번 읽고, 끝나지 않은 줄은 확인 창을 거쳐 그 줄과 그
 * 뒤에 이어지는 줄만 그만둔다. 확인 필요인 줄은 그 줄의 로그인과 넘기기 카드를, 줄이 보이는 동안은 상태와 상관없이 그 줄의 승인 카드를 안에
 * 그린다.
 */
export function WorkSubtaskRow({
  card,
  line,
  actions,
  renderApproval,
}: {
  card: TaskCard;
  line: SubtaskLine;
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
}) {
  const agent = labelIdentity(line.agent);
  const look = rowLook(line.state);
  const active = taskActive(card);
  const rowRef = useRef<HTMLLIElement>(null);
  // 화면은 라우트가 읽은 값을 그대로 받으므로 칸이 없을 수 있다.
  const report = line.report ?? null;
  // 확인 필요인 줄과, 끝났는데 반영하지 않은 칸과 다음 할 일 단추가 남은 줄은 펼친 채 보인다(REQ13, DECISION53).
  // 시간이 지난 줄도 펼친 채 보여 그 단계의 카드와 그만두기를 보인다(multi-task-card design 「플러그인 카드 기다림과 단계 보기」).
  // 단계 보고인 끝나지 않은 줄도 펼쳐 둔다. 고른 뒤 줄이 진행 중으로 바뀌어도 접히지 않아 단계 안의 카드가 줄 아래로 옮겨지지 않는다(rule-69).
  const defaultOpen =
    report !== null &&
    ((active && line.state === "NEEDS_ACTION") ||
      line.state === "TIMED_OUT" ||
      (report.steps === true && subtaskOpen(line)) ||
      (line.state === "SUCCEEDED" &&
        reportPending(report) &&
        report.nextAction !== null));
  const { expanded, result, toggle } = useSubtaskResult(
    card,
    line,
    actions,
    defaultOpen,
  );
  // 그만두기 답의 한 줄이다. 그 답 뒤 줄이 그 상태인 동안만 보인다.
  const [notice, setNotice] = useState<{
    text: string;
    state: SubtaskLineState;
  } | null>(null);
  const needs = active && line.state === "NEEDS_ACTION";
  const handoffs = needs ? actions.handoffsOf(line.handoffIds) : [];
  const logins = needs ? (actions.loginCardsOf?.(line.handoffIds) ?? []) : [];
  const stoppable =
    taskStoppable(card) &&
    subtaskOpen(line) &&
    actions.onStopSubtask !== undefined;
  // 보고가 있는 줄은 상태와 상관없이 펼쳐 보고를 보고, 보고가 없는 끝난 줄은 펼쳐 결과 글을 읽는다.
  const expandable =
    report !== null ||
    (line.state === "SUCCEEDED" && actions.subtaskResult !== undefined);
  // 끝남인 줄은 결과 한 줄이 상태 문구 자리를 쓰고, 그 밖의 줄은 상태 문구 아래에 결과 한 줄을 둔다.
  const summary = report?.summary ?? null;
  const summaryFirst = line.state === "SUCCEEDED" && summary !== null;
  // 단계 보고를 펼쳤으면 질문, 넘기기, 로그인, 승인 카드를 지금 단계 안에 그리고 고르기 카드는 단계 종류로 놓는다(purchase-flow design 「PR7 카드 한 장(웹)」).
  const stepped = expandable && expanded && report !== null && report.steps;
  const waits = (
    <RowWaits
      card={card}
      line={line}
      stepped={stepped}
      logins={logins}
      handoffs={handoffs}
      actions={actions}
      renderApproval={renderApproval}
    />
  );

  return (
    <li
      ref={rowRef}
      // 그만두기 뒤 단추가 사라지면 포커스를 이 줄로 옮긴다.
      tabIndex={-1}
      data-testid="work-subtask"
      data-subtask-id={line.subtaskId}
      data-state={line.state}
      className="py-2 outline-none"
    >
      <div className="flex min-w-0 items-center gap-2">
        <AgentAvatar
          agent={agent}
          mood={look.mood}
          motion={look.motion}
          className="size-5"
        />
        <RowName
          name={line.name}
          report={report}
          expandable={expandable}
          expanded={expanded}
          onToggle={() => void toggle()}
        />
        <span
          data-testid="work-subtask-agent"
          className="shrink-0 text-xs text-muted-foreground"
        >
          {agent.name}
        </span>
        {stoppable ? (
          <div className="ml-auto flex items-center">
            <SubtaskStop
              card={card}
              line={line}
              actions={actions}
              onNotice={setNotice}
              focusAfter={() => rowRef.current}
            />
          </div>
        ) : null}
      </div>
      {!summaryFirst && <RowState line={line} actions={actions} />}
      <div className="pl-7">
        <RecentSteps card={card} line={line} actions={actions} />
      </div>
      {summary !== null ? (
        <p
          data-testid="work-subtask-summary"
          className="mt-0.5 line-clamp-2 min-w-0 break-words pl-7 text-foreground"
        >
          {summary}
        </p>
      ) : null}
      {notice && notice.state === line.state ? (
        <p
          role="status"
          data-testid="work-subtask-notice"
          className="mt-0.5 pl-7 text-muted-foreground"
        >
          {notice.text}
        </p>
      ) : null}
      {expandable && expanded && report !== null ? (
        <div className="pl-7">
          <WorkReportSection
            card={card}
            line={line}
            report={report}
            lead={null}
            links={
              line.state === "SUCCEEDED" &&
              handoffs.length === 0 &&
              logins.length === 0
            }
            actions={actions}
            stepWaits={stepped ? waits : null}
          />
        </div>
      ) : expandable && expanded && result !== null ? (
        <SubtaskResultBody view={result} />
      ) : null}
      {stepped ? null : waits}
    </li>
  );
}

function RowState({
  line,
  actions,
}: {
  line: SubtaskLine;
  actions: TaskCardActions;
}) {
  return (
    <>
      <p
        data-testid="work-subtask-state"
        className="mt-0.5 line-clamp-2 min-w-0 break-words pl-7 text-muted-foreground"
      >
        {subtaskStateText(line)}
      </p>
      {line.timedOut === "LOGIN" && (
        <p className="mt-1 pl-7 text-muted-foreground">
          <ExpiredLogin
            login={line.expiredLogin}
            onReopen={actions.onReopenLogin}
          />
        </p>
      )}
      <BrowserWaitRow line={line} className="mt-1 pl-7" />
    </>
  );
}

/** 줄 이름이다. 펼칠 수 있는 줄은 단추이고, 보고가 있으면 이름 앞에 일 종류 아이콘을 둔다 */
function RowName({
  name,
  report,
  expandable,
  expanded,
  onToggle,
}: {
  name: string;
  report: WorkReport | null;
  expandable: boolean;
  expanded: boolean;
  onToggle: () => void;
}) {
  return expandable ? (
    <button
      type="button"
      aria-expanded={expanded}
      onClick={onToggle}
      className={cn(
        touchTarget,
        "flex min-w-0 items-center gap-1 rounded-sm text-left focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-none",
      )}
    >
      <ChevronRight
        aria-hidden="true"
        className={cn(
          "size-3.5 shrink-0 transition-transform",
          expanded ? "rotate-90" : "",
        )}
      />
      {report !== null ? (
        <WorkKindIcon kind={report.kind} className="size-4" />
      ) : null}
      <span data-testid="work-subtask-name" className="truncate">
        {name}
      </span>
    </button>
  ) : (
    <span data-testid="work-subtask-name" className="min-w-0 truncate">
      {name}
    </span>
  );
}

/**
 * 줄 안의 사람 손 카드다. 질문, 로그인과 넘기기, 그 줄의 승인 카드, 고르기 카드 순이다. 질문 카드는 보고 아래, 넘기기 앞에 두고 답한 카드와
 * 닫힌 카드도 남긴다(DECISION42). 단계 보기(`stepped`)는 이 묶음을 지금 단계 안에 그리고 고르기 카드는 단계 종류로 따로 놓는다
 */
function RowWaits({
  card,
  line,
  stepped,
  logins,
  handoffs,
  actions,
  renderApproval,
}: {
  card: TaskCard;
  line: SubtaskLine;
  stepped: boolean;
  logins: ReactNode[];
  handoffs: Handoff[];
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
}) {
  const asks = line.asks ?? [];
  return (
    <>
      {asks.length > 0 ? (
        <div className={stepped ? undefined : "pl-7"}>
          {asks.map((ask) => (
            <DelegatedAskCard
              key={ask.askId}
              card={card}
              ask={ask}
              lineAgent={line.agent}
              actions={actions}
            />
          ))}
        </div>
      ) : null}
      {logins.length > 0 || handoffs.length > 0 ? (
        <div className="mt-2 flex flex-col gap-2">
          {logins}
          {handoffs.map((handoff) => (
            <HandoffCard
              key={handoff.handoffId}
              handoff={handoff}
              screen={actions.handoffScreenFor(handoff)}
              onOpen={() => actions.onOpenHandoff(handoff)}
              onDone={(action) => actions.onDoneHandoff(handoff, action)}
              {...handoffRetryProps(handoff, line, actions)}
            />
          ))}
        </div>
      ) : null}
      {line.approvalIds.length > 0 && renderApproval ? (
        <div className="mt-2 flex flex-col gap-2">
          {line.approvalIds.map((id) => renderApproval(id))}
        </div>
      ) : null}
      {stepped ? null : <LineOffers line={line} actions={actions} />}
    </>
  );
}

/** 줄의 맡은 에이전트 캐릭터 모습이다. 도는 줄은 일하는 모습, 사람을 기다리면 기다림, 끝난 줄은 멈춘 표정이다 */
function rowLook(state: SubtaskLineState) {
  switch (state) {
    case "RUNNING":
      return taskLook({ state: "RUNNING", running: [], sawActive: false });
    case "NEEDS_ACTION":
      return taskLook({ state: "NEEDS_ACTION", running: [], sawActive: false });
    case "SUCCEEDED":
      return taskLook({ state: "SUCCEEDED", running: [], sawActive: false });
    case "FAILED":
    case "SKIPPED":
      return taskLook({ state: "FAILED", running: [], sawActive: false });
    default:
      return taskLook({ state: "STOPPED", running: [], sawActive: false });
  }
}
