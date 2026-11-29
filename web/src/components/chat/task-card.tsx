"use client";

import { MessageCircle } from "lucide-react";
import { useState, type ReactNode } from "react";
import { AgentBadge } from "@/components/agent/agent-badge";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import { labelIdentity } from "@/lib/delegation";
import type { Handoff, HandoffAction } from "@/lib/handoff";
import {
  taskProgressLine,
  taskStateText,
  type TaskCard,
  type TaskCardState,
} from "@/lib/task-card";
import { HandoffCard } from "./handoff-list";
import { TaskCardMenu, type TaskStopOutcome } from "./task-card-menu";
import { touchTarget } from "./touch-target";

/** 카드 안의 넘기기와 승인, 단추가 부르는 일이다. 대화 안과 옆 패널이 같은 값을 쓴다. */
export type TaskCardActions = {
  handoffsOf: (card: TaskCard) => Handoff[];
  onOpenHandoff: (handoff: Handoff) => void;
  onDoneHandoff: (handoff: Handoff, action: HandoffAction) => void;
  /** 「결과 보기」 다. 결과 답 자리로 간다 */
  onResult: (card: TaskCard) => void;
  /** 「다시 맡기기」 다. 원래 요청을 입력창에 채운다 */
  onRetry: (card: TaskCard) => void;
  /** 「⋯」 의 「진행 내역 보기」 다. 그 일의 작업 과정 패널을 연다 */
  onHistory: (card: TaskCard) => void;
  /** 「⋯」 의 「그만두기」 를 확인 창에서 고른 뒤 부른다 */
  onStop: (card: TaskCard) => Promise<TaskStopOutcome>;
};

/**
 * 맡긴 일 카드 하나다. 그 일을 맡긴 답 아래에 한 자리로 있고 상태만 바뀐다(spec REQ5). 끝난 카드와 실패, 그만둔 카드는 한 줄로 접는다.
 *
 * <p>확인 필요면 넘기기 카드와 승인 카드를 이 안에 그린다. 옆 패널(`inPanel`)에서는 승인 카드를 대화 안 카드에만 그리므로 한 줄 안내와
 * 「이 카드로 가기」 만 둔다. 같은 승인 카드가 두 자리에서 따로 보내지 않게 하려는 것이다.
 *
 * <p>진행 중이거나 확인 필요인 카드는 머리 아래에 한 줄을 둔다. 맡은 에이전트의 마지막 중간 안내면 「비서 안내」 라벨을 붙이고, 없으면 마지막
 * 도구의 정해 둔 문구다(spec REQ8, DECISION4). 이 줄이 바뀌어도 대화에는 새 줄이 생기지 않는다.
 */
export function TaskCardView({
  card,
  actions,
  renderApproval,
  inPanel = false,
  onGoTo,
}: {
  card: TaskCard;
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
  inPanel?: boolean;
  onGoTo?: () => void;
}) {
  const agent = labelIdentity(card.agent);
  // 그만두기 답의 한 줄이다. 그 답 뒤 카드가 그 상태인 동안만 보인다. 누른 쪽 카드에만 보인다.
  const [notice, setNotice] = useState<{
    text: string;
    state: TaskCardState;
  } | null>(null);
  const folded =
    card.state === "SUCCEEDED" ||
    card.state === "FAILED" ||
    card.state === "STOPPED";
  const handoffs =
    card.state === "NEEDS_ACTION" ? actions.handoffsOf(card) : [];
  const line = folded
    ? null
    : taskProgressLine(card.progress, card.state === "RUNNING");
  return (
    <section
      aria-label={`${agent.name}에게 맡긴 일`}
      data-testid="task-card"
      data-task-id={card.taskId}
      data-state={card.state}
      data-in-panel={inPanel ? "true" : undefined}
      className={cn(
        "rounded-lg border border-border text-sm",
        folded ? "px-3 py-2" : "bg-card p-3",
        inPanel ? null : "mt-2",
      )}
    >
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <AgentBadge agent={agent} size="sm" />
        <span className="min-w-0 truncate text-muted-foreground">
          {agent.name}에게 맡긴 일
        </span>
        <span aria-hidden="true" className="text-muted-foreground">
          ·
        </span>
        <span data-testid="task-card-state" className="shrink-0 font-medium">
          {taskStateText(card.state)}
        </span>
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
        {card.state === "FAILED" ? (
          <Button
            type="button"
            variant="link"
            size="xs"
            className={touchTarget}
            onClick={() => actions.onRetry(card)}
          >
            다시 맡기기
          </Button>
        ) : null}
        <div className="ml-auto flex items-center">
          {onGoTo ? (
            <Button
              type="button"
              variant="link"
              size="xs"
              className={touchTarget}
              onClick={onGoTo}
            >
              이 카드로 가기
            </Button>
          ) : null}
          <TaskCardMenu
            card={card}
            onHistory={actions.onHistory}
            onStop={actions.onStop}
            onNotice={setNotice}
          />
        </div>
      </div>
      {notice && notice.state === card.state ? (
        <p
          role="status"
          data-testid="task-card-notice"
          className="mt-1 text-muted-foreground"
        >
          {notice.text}
        </p>
      ) : null}
      {line ? (
        <p
          data-testid="task-card-progress"
          data-interim={line.interim ? "true" : undefined}
          className="mt-1 flex min-w-0 items-start gap-1.5 text-muted-foreground"
        >
          {line.interim ? (
            <>
              <MessageCircle
                aria-hidden="true"
                className="mt-0.5 size-3.5 shrink-0"
              />
              <span className="shrink-0">비서 안내</span>
            </>
          ) : null}
          <span className="line-clamp-2 min-w-0 break-words text-foreground">
            {line.text}
          </span>
        </p>
      ) : null}
      {handoffs.length > 0 ? (
        <div className="mt-2 flex flex-col gap-2">
          {handoffs.map((handoff) => (
            <HandoffCard
              key={handoff.handoffId}
              handoff={handoff}
              onOpen={() => actions.onOpenHandoff(handoff)}
              onDone={(action) => actions.onDoneHandoff(handoff, action)}
            />
          ))}
        </div>
      ) : null}
      {/* 카드에 딸린 승인 카드는 상태와 상관없이 대화 안 카드에만 그린다. 실행 중이거나 결과를 모르는 승인도 따로 세지 않기 때문이다. */}
      {card.approvalIds.length > 0 && !inPanel && renderApproval ? (
        <div className="mt-2 flex flex-col gap-2">
          {card.approvalIds.map((id) => renderApproval(id))}
        </div>
      ) : null}
      {card.approvalIds.length > 0 &&
      inPanel &&
      card.state === "NEEDS_ACTION" ? (
        <p className="mt-2 text-muted-foreground">승인을 기다려요</p>
      ) : null}
    </section>
  );
}
