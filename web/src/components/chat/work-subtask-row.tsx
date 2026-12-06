"use client";

import { ChevronRight } from "lucide-react";
import { useRef, useState, type ReactNode } from "react";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import { labelIdentity } from "@/lib/delegation";
import { taskLook } from "@/lib/jelly-mood";
import { taskActive, type TaskCard } from "@/lib/task-card";
import { reportPending, type WorkReport } from "@/lib/work-report";
import {
  subtaskOpen,
  subtaskStateText,
  type SubtaskLine,
  type SubtaskLineState,
} from "@/lib/work-card";
import type { Handoff } from "@/lib/handoff";
import { HandoffCard } from "./handoff-list";
import type { TaskCardActions } from "./task-card";
import { touchTarget } from "./touch-target";
import { WorkKindIcon, WorkReportSection } from "./work-report-view";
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
  const defaultOpen =
    report !== null &&
    ((active && line.state === "NEEDS_ACTION") ||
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
    active && subtaskOpen(line.state) && actions.onStopSubtask !== undefined;
  // 보고가 있는 줄은 상태와 상관없이 펼쳐 보고를 보고, 보고가 없는 끝난 줄은 펼쳐 결과 글을 읽는다.
  const expandable =
    report !== null ||
    (line.state === "SUCCEEDED" && actions.subtaskResult !== undefined);
  // 끝남인 줄은 결과 한 줄이 상태 문구 자리를 쓰고, 그 밖의 줄은 상태 문구 아래에 결과 한 줄을 둔다.
  const summary = report?.summary ?? null;
  const summaryFirst = line.state === "SUCCEEDED" && summary !== null;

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
      {summaryFirst ? null : (
        <p
          data-testid="work-subtask-state"
          className="mt-0.5 line-clamp-2 min-w-0 break-words pl-7 text-muted-foreground"
        >
          {subtaskStateText(line)}
        </p>
      )}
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
          />
        </div>
      ) : expandable && expanded && result !== null ? (
        <SubtaskResultBody view={result} />
      ) : null}
      {/* 넘기기, 로그인, 승인 카드는 그때까지의 보고 아래에 둔다(DECISION42). 일 카드 안 질문 카드도 이 자리, 넘기기 앞에 온다 */}
      <RowWaits
        logins={logins}
        handoffs={handoffs}
        approvalIds={line.approvalIds}
        actions={actions}
        renderApproval={renderApproval}
      />
    </li>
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

/** 줄 안의 사람 손 카드다. 로그인과 넘기기, 그 줄의 승인 카드 순이다 */
function RowWaits({
  logins,
  handoffs,
  approvalIds,
  actions,
  renderApproval,
}: {
  logins: ReactNode[];
  handoffs: Handoff[];
  approvalIds: string[];
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
}) {
  return (
    <>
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
            />
          ))}
        </div>
      ) : null}
      {approvalIds.length > 0 && renderApproval ? (
        <div className="mt-2 flex flex-col gap-2">
          {approvalIds.map((id) => renderApproval(id))}
        </div>
      ) : null}
    </>
  );
}

/**
 * 줄의 「그만두기」 단추와 확인 창이다. 확인 창의 「그만두기」 는 답을 받을 때까지 창을 닫지 않고, 실패하면 창에 그 글을 보인다(카드 머리의
 * `TaskCardMenu` 와 같다).
 */
function SubtaskStop({
  card,
  line,
  actions,
  onNotice,
  focusAfter,
}: {
  card: TaskCard;
  line: SubtaskLine;
  actions: TaskCardActions;
  onNotice: (notice: { text: string; state: SubtaskLineState } | null) => void;
  /** 그만둬 이 단추가 사라진 뒤 포커스를 받을 곳이다 */
  focusAfter: () => HTMLElement | null;
}) {
  const [confirming, setConfirming] = useState(false);
  const [stopping, setStopping] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const trigger = useRef<HTMLButtonElement>(null);

  async function confirm() {
    if (!actions.onStopSubtask) return;
    setStopping(true);
    setError(null);
    const outcome = await actions.onStopSubtask(card, line.subtaskId);
    setStopping(false);
    if (!outcome.ok) {
      setError(outcome.message);
      return;
    }
    setConfirming(false);
    onNotice(
      outcome.notice === null
        ? null
        : { text: outcome.notice, state: outcome.state },
    );
  }

  return (
    <>
      <Button
        ref={trigger}
        type="button"
        variant="link"
        size="xs"
        aria-label={`${line.name} 그만두기`}
        className={touchTarget}
        onClick={() => {
          setError(null);
          setConfirming(true);
        }}
      >
        그만두기
      </Button>
      <AlertDialog
        open={confirming}
        onOpenChange={(open) => {
          if (!open && !stopping) setConfirming(false);
        }}
      >
        <AlertDialogContent
          onEscapeKeyDown={(event) => {
            if (stopping) event.preventDefault();
          }}
          onCloseAutoFocus={(event) => {
            event.preventDefault();
            const target = trigger.current?.isConnected
              ? trigger.current
              : focusAfter();
            target?.focus();
          }}
        >
          <AlertDialogTitle>이 작업을 그만둘까요?</AlertDialogTitle>
          <AlertDialogDescription className="text-foreground">
            이 작업 뒤에 이어지는 작업도 함께 그만둬요. 다른 작업은 계속해요.
          </AlertDialogDescription>
          {error ? (
            <p role="alert" className="text-sm text-destructive">
              {error}
            </p>
          ) : null}
          <AlertDialogFooter className="grid grid-cols-2 gap-2">
            <AlertDialogCancel asChild>
              <Button
                variant="outline"
                className="min-h-11"
                disabled={stopping}
              >
                취소
              </Button>
            </AlertDialogCancel>
            <Button
              variant="destructive"
              className="min-h-11"
              loading={stopping}
              loadingText="그만두는 중"
              onClick={() => void confirm()}
            >
              그만두기
            </Button>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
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
