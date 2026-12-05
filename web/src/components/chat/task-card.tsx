"use client";

import { MessageCircle } from "lucide-react";
import { useEffect, useState, type ReactNode } from "react";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import { useLatch } from "@/components/agent/use-latch";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import { labelIdentity } from "@/lib/delegation";
import { taskLook } from "@/lib/jelly-mood";
import type { Handoff, HandoffAction } from "@/lib/handoff";
import {
  taskActive,
  taskCardKey,
  taskCardName,
  taskDelegationIds,
  taskElapsedText,
  taskProgressLine,
  taskStateText,
  type TaskCard,
  type TaskCardState,
} from "@/lib/task-card";
import { useDelegatedTools } from "./delegated-tools-context";
import { DeliveryRetry } from "./delivery-retry";
import { HandoffCard } from "./handoff-list";
import { TaskCardMenu, type TaskStopOutcome } from "./task-card-menu";
import { touchTarget } from "./touch-target";

/** 카드 안의 넘기기와 승인, 단추가 부르는 일이다. 대화 안의 카드가 쓴다. */
export type TaskCardActions = {
  handoffsOf: (card: TaskCard) => Handoff[];
  /** 그 일의 하위 작업이 띄운 로그인과 연결 카드다. 맡긴 답 아래 따로 두지 않고 이 카드 안에 그린다(chat-service-connection spec DECISION100) */
  loginCardsOf?: (card: TaskCard) => ReactNode[];
  onOpenHandoff: (handoff: Handoff) => void;
  onDoneHandoff: (handoff: Handoff, action: HandoffAction) => void;
  /** 그 넘기기 카드 자리에 펼친 원격 화면이다. 펼치지 않았으면 null 이다 */
  handoffScreenFor: (handoff: Handoff) => ReactNode;
  /** 「결과 보기」 다. 결과 답 자리로 간다 */
  onResult: (card: TaskCard) => void;
  /** 「다시 맡기기」 다. 원래 요청을 입력창에 채운다 */
  onRetry: (card: TaskCard) => void;
  /** 「⋯」 의 「진행 내역 보기」 다. 그 일의 작업 과정 패널을 연다 */
  onHistory: (card: TaskCard) => void;
  /** 「⋯」 의 「그만두기」 를 확인 창에서 고른 뒤 부른다 */
  onStop: (card: TaskCard) => Promise<TaskStopOutcome>;
  /** 일 카드의 결과 답이 실패하거나 멈췄을 때 「결과 다시 전달」 이 부른다. 읽기 전용 대화는 주지 않는다 */
  onRetryDelivery?: (deliveryId: number) => void;
  deliveryRetrying?: boolean;
};

/**
 * 맡긴 일 카드 하나다. 그 일을 맡긴 답 아래에 한 자리로 있고 상태만 바뀐다(spec REQ5). 끝난 카드와 실패, 그만둔 카드는 한 줄로 접는다.
 *
 * <p>확인 필요면 넘기기 카드와 승인 카드를 이 안에 그린다. 카드는 대화 흐름에만 그린다(chat-flow-only spec REQ2). 그 답이 화면에 없으면 대화 맨 아래다.
 *
 * <p>진행 중이거나 확인 필요인 카드는 머리 아래에 한 줄을 둔다. 맡은 에이전트의 마지막 중간 안내면 「비서 안내」 라벨을 붙이고, 없으면 마지막
 * 도구의 정해 둔 문구다(spec REQ8, DECISION4). 이 줄이 바뀌어도 대화에는 새 줄이 생기지 않는다.
 */
export function TaskCardView({
  card,
  actions,
  renderApproval,
}: {
  card: TaskCard;
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
}) {
  const agent = labelIdentity(card.agent);
  // 맡은 에이전트 캐릭터의 모습이다. 이 화면에서 진행 중을 본 카드만 끝날 때 한 번 움직인다(agent-avatar 스펙 REQ9, DECISION17).
  const sawActive = useLatch(taskActive(card));
  const tools = useDelegatedTools();
  const running = taskDelegationIds(card).flatMap((id) => tools.get(id) ?? []);
  const look = taskLook({ state: card.state, running, sawActive });
  // 그만두기 답의 한 줄이다. 그 답 뒤 카드가 그 상태인 동안만 보인다. 누른 쪽 카드에만 보인다.
  const [notice, setNotice] = useState<{
    text: string;
    state: TaskCardState;
  } | null>(null);
  const folded =
    card.state === "SUCCEEDED" ||
    card.state === "FAILED" ||
    card.state === "STOPPED";
  // 진행 중이거나 확인 필요인 카드는 「N분째」 를 1분마다 다시 그린다. 서버는 다시 부르지 않는다.
  const active = taskActive(card);
  const now = useMinuteClock(active);
  const elapsed = active ? taskElapsedText(card.startedAt, now) : null;
  const name = taskCardName(card, agent.name);
  const handoffs =
    card.state === "NEEDS_ACTION" ? actions.handoffsOf(card) : [];
  const logins = folded ? [] : (actions.loginCardsOf?.(card) ?? []);
  const line = folded
    ? null
    : taskProgressLine(
        card.progress,
        card.state === "RUNNING",
        card.summarizing,
      );
  return (
    <section
      aria-label={name}
      data-testid="task-card"
      data-task-key={taskCardKey(card)}
      data-state={card.state}
      // 진행 중과 확인 필요인 카드는 위 막대 한 줄과 알림 진입이 찾는 대화 흐름의 카드다.
      data-flow-todo={taskActive(card) ? "true" : undefined}
      className={cn(
        "mt-2 rounded-lg border border-border text-sm",
        folded ? "px-3 py-2" : "bg-card p-3",
      )}
    >
      <div className="flex min-w-0 flex-wrap items-center gap-2">
        <AgentAvatar
          agent={agent}
          mood={look.mood}
          motion={look.motion}
          className="size-6"
          data-testid="task-avatar"
        />
        <span
          data-testid="task-card-name"
          className="min-w-0 truncate text-muted-foreground"
        >
          {name}
        </span>
        <span aria-hidden="true" className="text-muted-foreground">
          ·
        </span>
        <span data-testid="task-card-state" className="shrink-0 font-medium">
          {taskStateText(card.state)}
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
      {/* 일 카드의 결과 답 묶음은 카드만 다시 전달 단추를 갖는다(알림 줄과 결과 답 아래에는 두지 않는다) */}
      {card.resultDelivery ? (
        <DeliveryRetry
          deliveryId={card.resultDelivery.deliveryId}
          status={card.resultDelivery.status}
          onRetry={actions.onRetryDelivery}
          retrying={actions.deliveryRetrying ?? false}
          className="mt-1"
        />
      ) : null}
      {handoffs.length > 0 || logins.length > 0 ? (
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
      {/* 카드에 딸린 승인 카드는 상태와 상관없이 대화 안 카드에만 그린다. 실행 중이거나 결과를 모르는 승인도 따로 세지 않기 때문이다. */}
      {card.approvalIds.length > 0 && renderApproval ? (
        <div className="mt-2 flex flex-col gap-2">
          {card.approvalIds.map((id) => renderApproval(id))}
        </div>
      ) : null}
    </section>
  );
}

/** 켜 있는 동안 1분마다 지금 시각을 새로 읽는다. 카드의 「N분째」 를 다시 그리려는 것이다 */
function useMinuteClock(enabled: boolean): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!enabled) return;
    const timer = window.setInterval(() => setNow(Date.now()), 60_000);
    return () => window.clearInterval(timer);
  }, [enabled]);
  return now;
}
