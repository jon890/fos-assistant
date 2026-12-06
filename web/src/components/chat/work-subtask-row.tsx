"use client";

import { ChevronRight } from "lucide-react";
import { useRef, useState, type ReactNode } from "react";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import { Markdown } from "@/components/chat/markdown";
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
import {
  subtaskOpen,
  subtaskStateText,
  type SubtaskLine,
  type SubtaskLineState,
} from "@/lib/work-card";
import { HandoffCard } from "./handoff-list";
import type { TaskCardActions } from "./task-card";
import { touchTarget } from "./touch-target";

/** 펼친 줄의 결과 글을 읽은 상태다 */
type ResultView =
  | { kind: "loading" }
  | { kind: "read"; text: string | null }
  | { kind: "failed" };

/**
 * 큰 작업 카드의 하위 작업 줄 하나다(multi-task-card spec 「하위 작업 줄의 상태」 표, REQ2, REQ5, REQ6, REQ7).
 *
 * <p>줄 이름, 맡은 에이전트, 상태 문구를 보인다. 끝난 줄은 펼쳐 그 하위 작업의 결과 글을 한 번 읽고, 끝나지 않은 줄은 확인 창을 거쳐 그 줄과 그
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
  const [expanded, setExpanded] = useState(false);
  const [result, setResult] = useState<ResultView | null>(null);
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
  const expandable =
    line.state === "SUCCEEDED" && actions.subtaskResult !== undefined;

  async function toggle() {
    const next = !expanded;
    setExpanded(next);
    // 결과 글은 처음 펼칠 때 한 번 읽는다. 읽지 못했으면 다시 펼칠 때 다시 읽는다.
    if (!next || (result !== null && result.kind !== "failed")) return;
    setResult({ kind: "loading" });
    const read = await actions.subtaskResult?.(card, line.subtaskId);
    setResult(
      read
        ? { kind: "read", text: read.text?.trim() || null }
        : { kind: "failed" },
    );
  }

  return (
    <li
      data-testid="work-subtask"
      data-subtask-id={line.subtaskId}
      data-state={line.state}
      className="py-2"
    >
      <div className="flex min-w-0 items-center gap-2">
        <AgentAvatar
          agent={agent}
          mood={look.mood}
          motion={look.motion}
          className="size-5"
        />
        {expandable ? (
          <button
            type="button"
            aria-expanded={expanded}
            onClick={() => void toggle()}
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
            <span data-testid="work-subtask-name" className="truncate">
              {line.name}
            </span>
          </button>
        ) : (
          <span data-testid="work-subtask-name" className="min-w-0 truncate">
            {line.name}
          </span>
        )}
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
            />
          </div>
        ) : null}
      </div>
      <p
        data-testid="work-subtask-state"
        className="mt-0.5 line-clamp-2 min-w-0 break-words pl-7 text-muted-foreground"
      >
        {subtaskStateText(line)}
      </p>
      {notice && notice.state === line.state ? (
        <p
          role="status"
          data-testid="work-subtask-notice"
          className="mt-0.5 pl-7 text-muted-foreground"
        >
          {notice.text}
        </p>
      ) : null}
      {expandable && expanded && result !== null ? (
        <div data-testid="work-subtask-result" className="mt-1 pl-7">
          {result.kind === "loading" ? (
            <p className="text-muted-foreground">결과를 불러오고 있어요</p>
          ) : result.kind === "failed" ? (
            <p role="alert" className="text-destructive">
              결과를 불러오지 못했어요
            </p>
          ) : result.text === null ? (
            <p className="text-muted-foreground">결과 글이 없어요</p>
          ) : (
            // 맡은 에이전트가 쓴 글이라 신뢰하지 않는 Markdown 으로 그린다(rule-57).
            <Markdown density="compact">{result.text}</Markdown>
          )}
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
            />
          ))}
        </div>
      ) : null}
      {line.approvalIds.length > 0 && renderApproval ? (
        <div className="mt-2 flex flex-col gap-2">
          {line.approvalIds.map((id) => renderApproval(id))}
        </div>
      ) : null}
    </li>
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
}: {
  card: TaskCard;
  line: SubtaskLine;
  actions: TaskCardActions;
  onNotice: (notice: { text: string; state: SubtaskLineState } | null) => void;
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
            trigger.current?.focus();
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
