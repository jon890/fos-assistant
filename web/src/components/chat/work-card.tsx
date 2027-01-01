"use client";

import { ChevronDown, ListChecks } from "lucide-react";
import { useId, useState, type ReactNode } from "react";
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
import { StateLabel } from "./state-label";
import { TaskCardMenu } from "./task-card-menu";
import { WorkSubtaskRow } from "./work-subtask-row";

/**
 * 큰 작업 카드다. 하위 작업이 둘 이상인 일 하나를 맡긴 답 아래 한 자리에 그리고 상태만 바뀐다(multi-task-card spec REQ2).
 *
 * <p>머리에는 맡은 에이전트 대신 일 이름과 셈이 있고(DECISION53), 그 아래 하위 작업마다 한 줄이다. 진행 중과 확인 필요, 시간 지남
 * 카드는 줄을 늘 보인다. 끝남과 그만둔 카드는 머리 한 줄로 접히고, 실패와 일부 끝남 카드는 펼친 채 끝난다. 끝난 카드는 펼치고 접을 수
 * 있고, 사람이 고른 모양은 그 카드가 다시 돌기 전까지 남는다(spec DECISION62). 카드 머리 그만두기는 지금 카드처럼 「⋯」 메뉴에 있다.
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
  // 시간이 지난 카드는 셈에 들지 않지만 끝나지 않은 일이라 줄을 늘 보인다(multi-task-card design 「플러그인 카드 기다림과 단계 보기」).
  const live = taskStoppable(card);
  // 끝난 카드에서 사람이 고른 펼침이다. 고르지 않았으면 null 이고, 카드가 다시 돌면 지운다. 다시 끝나면 처음 모양부터 시작한다.
  const [chosen, setChosen] = useState<boolean | null>(null);
  if (live && chosen !== null) setChosen(null);
  const rowsShown = live || (chosen ?? !foldsWhenEnded(card));
  const [notice, setNotice] = useState<{
    text: string;
    state: TaskCardState;
  } | null>(null);
  const now = useMinuteClock(card.state === "RUNNING", card.startedAt);
  // 확인 필요인 카드는 지난 시간 대신 상태 글만 보인다(spec DECISION56).
  const elapsed =
    card.state === "RUNNING" ? workElapsedText(card.startedAt, now) : null;
  const name = workCardName(card);
  const rowsId = useId();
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
        "flow-card mt-2 rounded-lg border border-border text-sm",
        // 접히는 높이와 함께 여백도 움직여 카드가 한 번에 줄어든다.
        "transition-[padding] duration-slow ease-out",
        rowsShown ? "bg-card p-3" : "px-3 py-2",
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
      {live ? null : (
        <Button
          type="button"
          variant="link"
          size="xs"
          aria-expanded={rowsShown}
          aria-controls={rowsId}
          // 아래 접히는 묶음이 넓힌 자리 위에 그려지지 않게 한 겹 올린다.
          className="relative z-1 mt-1 px-0"
          onClick={() => setChosen(!rowsShown)}
        >
          <ChevronDown
            aria-hidden="true"
            className={cn(
              "transition-transform",
              rowsShown ? "rotate-180" : "",
            )}
          />
          {rowsShown ? "접기" : "작업 목록 보기"}
        </Button>
      )}
      {/* 높이가 움직이도록 접힌 동안에도 줄을 그려 둔다. 접힌 줄에는 초점과 화면 읽기가 닿지 않고, 승인은 아래 머리 쪽에 그린다 */}
      <div className="collapsible" data-open={rowsShown}>
        {/* 말줄임하는 한 줄이 카드 폭을 밀어내지 않게 칸의 최소 폭을 없앤다 */}
        <div
          id={rowsId}
          aria-hidden={!rowsShown}
          inert={!rowsShown}
          className="min-w-0"
        >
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
                renderApproval={rowsShown ? renderApproval : undefined}
              />
            ))}
          </ul>
        </div>
      </div>
      {/* 줄이 접혀 안 보이는 동안 카드의 승인과, 어느 줄에도 없는 카드의 승인은 머리 아래에 그린다. 카드에 딸린 승인은 대화 안 카드에서만 한 번 보인다 */}
      {loose.length > 0 && renderApproval ? (
        <div className="mt-2 flex flex-col gap-2">
          {loose.map((id) => renderApproval(id))}
        </div>
      ) : null}
    </section>
  );
}

/**
 * 끝난 카드가 처음에 접히는가. 끝남과 그만둔 카드는 접고, 실패와 일부 끝남(반영하지 않은 칸이 남은 끝남) 카드는 까닭과 다음 할 일이 바로
 * 보이게 펼친다(spec DECISION62, DECISION27). 진행 중과 확인 필요, 시간 지남 카드는 이 값과 상관없이 줄을 늘 보인다.
 */
function foldsWhenEnded(card: Pick<TaskCard, "state" | "partial">): boolean {
  return (
    card.state === "STOPPED" || (card.state === "SUCCEEDED" && !card.partial)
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
      <StateLabel
        testId="task-card-state"
        state={card.state}
        partial={card.partial}
        className="shrink-0 font-medium"
      >
        {workStateText(card)}
      </StateLabel>
      <span aria-hidden="true" className="text-muted-foreground">
        ·
      </span>
      <span
        data-testid="work-card-count"
        className="min-w-0 text-muted-foreground"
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
      {(card.state === "SUCCEEDED" || card.state === "FAILED") &&
      (card.resultMessageId !== null || card.resultExecutionId !== null) ? (
        <Button
          type="button"
          variant="link"
          size="xs"
          className="relative z-1"
          onClick={() => actions.onResult(card)}
        >
          결과 보기
        </Button>
      ) : null}
      {/* 아래 접히는 묶음이 메뉴 단추의 넓힌 자리 위에 그려지지 않게 한 겹 올린다. */}
      <div className="relative z-1 ml-auto flex items-center">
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
