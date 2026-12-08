"use client";

import { ChevronDown, ListChecks } from "lucide-react";
import { useState, type ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import {
  taskActive,
  taskCardKey,
  taskStoppable,
  taskProgressLine,
  type TaskCard,
  type TaskCardState,
} from "@/lib/task-card";
import { workCardName, workCountText, workStateText } from "@/lib/work-card";
import { workElapsedText } from "@/lib/work-report";
import { DeliveryRetry } from "./delivery-retry";
import { useMinuteClock, type TaskCardActions } from "./task-card";
import { WorkConditions } from "./work-conditions";
import { TaskCardMenu } from "./task-card-menu";
import { touchTarget } from "./touch-target";
import { WorkSubtaskRow } from "./work-subtask-row";

/**
 * 큰 작업 카드다. 하위 작업이 둘 이상인 일 하나를 맡긴 답 아래 한 자리에 그리고 상태만 바뀐다(multi-task-card spec REQ2).
 *
 * <p>머리에는 맡은 에이전트 대신 일 이름과 셈이 있고(DECISION53), 그 아래 하위 작업마다 한 줄이다. 진행 중과 확인 필요 카드는 줄을 늘
 * 보이고, 끝난 카드는 한 줄로 접었다가 펼쳐 줄과 끝난 줄의 결과를 본다(DECISION45, DECISION27). 끝남인 카드에 보고가 있는 줄이
 * 있으면 접지 않는다(DECISION46, DECISION53). 카드 머리 그만두기는 지금 카드처럼
 * 「⋯」 메뉴에 있다.
 *
 * <p>위 막대 한 줄과 알림 진입이 지금 카드와 같은 속성(`data-testid="task-card"`, `data-task-key`, `data-flow-todo`)으로 이 카드를 찾는다.
 */
export function WorkCardView({
  card,
  actions,
  renderApproval,
}: {
  card: TaskCard;
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
}) {
  const active = taskActive(card);
  // 끝난 카드를 펼쳤는지다. 진행 중과 확인 필요 카드는 줄을 늘 보인다.
  const [open, setOpen] = useState(false);
  const [notice, setNotice] = useState<{
    text: string;
    state: TaskCardState;
  } | null>(null);
  const now = useMinuteClock(active);
  // 확인 필요인 카드는 지난 시간 대신 상태 글만 보인다(spec DECISION56).
  const elapsed =
    card.state === "RUNNING" ? workElapsedText(card.startedAt, now) : null;
  const name = workCardName(card);
  // 끝남인 카드에 보고가 있는 줄이 있으면 접지 않는다. 그만둔 카드와 보고가 없는 카드는 접는다(spec DECISION45, DECISION46, DECISION53).
  const keepOpen =
    card.state === "SUCCEEDED" &&
    card.subtasks.some((line) => (line.report ?? null) !== null);
  // 시간이 지난 카드는 셈에 들지 않지만 끝나지 않은 일이라 줄을 늘 보인다(multi-task-card design 「플러그인 카드 기다림과 단계 보기」).
  const live = taskStoppable(card);
  const rowsShown = live || keepOpen || open;
  const inRows = new Set(
    rowsShown ? card.subtasks.flatMap((line) => line.approvalIds) : [],
  );
  const loose = card.approvalIds.filter((id) => !inRows.has(id));
  // 하위 작업이 모두 끝나 결과 답을 쓰는 동안의 한 줄이다(spec DECISION19).
  const summary = card.summarizing ? taskProgressLine(null, true, true) : null;
  return (
    <section
      aria-label={name}
      data-testid="task-card"
      data-task-key={taskCardKey(card)}
      data-state={card.state}
      data-work-card="true"
      data-flow-todo={active ? "true" : undefined}
      className={cn(
        "mt-2 rounded-lg border border-border text-sm",
        live || keepOpen ? "bg-card p-3" : "px-3 py-2",
      )}
    >
      <WorkCardHead
        card={card}
        actions={actions}
        name={name}
        elapsed={elapsed}
        onNotice={setNotice}
      />
      {notice && notice.state === card.state ? (
        <p
          role="status"
          data-testid="task-card-notice"
          className="mt-1 text-muted-foreground"
        >
          {notice.text}
        </p>
      ) : null}
      <WorkConditions conditions={card.conditions} />
      {summary ? (
        <p data-testid="task-card-progress" className="mt-1 text-foreground">
          {summary.text}
        </p>
      ) : null}
      {card.resultDelivery ? (
        <DeliveryRetry
          deliveryId={card.resultDelivery.deliveryId}
          status={card.resultDelivery.status}
          onRetry={actions.onRetryDelivery}
          retrying={actions.deliveryRetrying ?? false}
          className="mt-1"
        />
      ) : null}
      {live || keepOpen ? null : (
        <Button
          type="button"
          variant="link"
          size="xs"
          aria-expanded={open}
          className={cn(touchTarget, "mt-1 px-0")}
          onClick={() => setOpen((value) => !value)}
        >
          <ChevronDown
            aria-hidden="true"
            className={cn("transition-transform", open ? "rotate-180" : "")}
          />
          {open ? "접기" : "작업 목록 보기"}
        </Button>
      )}
      {rowsShown ? (
        <ul
          data-testid="work-subtasks"
          className="mt-2 flex flex-col divide-y divide-border border-t border-border"
        >
          {card.subtasks.map((line) => (
            <WorkSubtaskRow
              key={line.subtaskId}
              card={card}
              line={line}
              actions={actions}
              renderApproval={renderApproval}
            />
          ))}
        </ul>
      ) : null}
      {/* 줄이 접혀 안 보이는 동안 카드의 승인과, 어느 줄에도 없는 카드의 승인은 머리 아래에 그린다. 카드에 딸린 승인은 대화 안 카드에서만 한 번 보인다 */}
      {loose.length > 0 && renderApproval ? (
        <div className="mt-2 flex flex-col gap-2">
          {loose.map((id) => renderApproval(id))}
        </div>
      ) : null}
    </section>
  );
}

/** 큰 작업 카드의 머리 한 줄이다. 일 이름, 상태, 머리 셈, 지난 시간, 「결과 보기」, 「⋯」 메뉴다 */
function WorkCardHead({
  card,
  actions,
  name,
  elapsed,
  onNotice,
}: {
  card: TaskCard;
  actions: TaskCardActions;
  name: string;
  elapsed: string | null;
  onNotice: (notice: { text: string; state: TaskCardState } | null) => void;
}) {
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-2">
      <ListChecks
        aria-hidden="true"
        className="size-5 shrink-0 text-muted-foreground"
      />
      <span
        data-testid="task-card-name"
        className="min-w-0 truncate font-medium"
      >
        {name}
      </span>
      <span aria-hidden="true" className="text-muted-foreground">
        ·
      </span>
      <span data-testid="task-card-state" className="shrink-0 font-medium">
        {workStateText(card)}
      </span>
      <span aria-hidden="true" className="text-muted-foreground">
        ·
      </span>
      <span
        data-testid="work-card-count"
        className="shrink-0 text-muted-foreground"
      >
        {workCountText(card)}
      </span>
      {elapsed ? (
        <>
          <span aria-hidden="true" className="text-muted-foreground">
            ·
          </span>
          <span
            data-testid="task-card-elapsed"
            className="shrink-0 text-muted-foreground"
          >
            {elapsed}
          </span>
        </>
      ) : null}
      {card.state === "SUCCEEDED" &&
      (card.resultMessageId !== null || card.resultExecutionId !== null) ? (
        <Button
          type="button"
          variant="link"
          size="xs"
          className={touchTarget}
          onClick={() => actions.onResult(card)}
        >
          결과 보기
        </Button>
      ) : null}
      <div className="ml-auto flex items-center">
        <TaskCardMenu
          card={card}
          onHistory={actions.onHistory}
          onStop={actions.onStop}
          onNotice={onNotice}
        />
      </div>
    </div>
  );
}
