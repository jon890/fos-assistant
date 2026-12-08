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
import type { ProductOffer } from "@/lib/product-offer";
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
import {
  isMultiWork,
  workStateText,
  type SubtaskLine,
  type SubtaskLineState,
  type SubtaskResult,
} from "@/lib/work-card";
import {
  workElapsedText,
  type SubtaskSteps,
  type WorkReport,
} from "@/lib/work-report";
import { DelegatedAskCard, type AskAnswerOutcome } from "./delegated-ask-card";
import { useDelegatedTools } from "./delegated-tools-context";
import { DeliveryRetry } from "./delivery-retry";
import { HandoffCard } from "./handoff-list";
import { TaskCardMenu, type TaskStopOutcome } from "./task-card-menu";
import { touchTarget } from "./touch-target";
import { WorkCardView } from "./work-card";
import { WorkReportSection } from "./work-report-view";
import { LineOffers } from "./work-steps-view";
import { SubtaskStop } from "./work-subtask-stop";

/** 카드 안의 넘기기와 승인, 단추가 부르는 일이다. 대화 안의 카드가 쓴다. */
export type TaskCardActions = {
  /** 그 번호의 열린 넘기기다. 카드는 카드의 번호, 큰 작업 카드의 줄은 그 줄의 번호로 부른다 */
  handoffsOf: (handoffIds: readonly string[]) => Handoff[];
  /** 그 번호의 넘기기가 띄운 로그인과 연결 카드다. 맡긴 답 아래 따로 두지 않고 카드 안에 그린다(chat-service-connection spec DECISION100) */
  loginCardsOf?: (handoffIds: readonly string[]) => ReactNode[];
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
  /** 큰 작업 카드 줄의 「그만두기」 를 확인 창에서 고른 뒤 부른다. 카드 「⋯」 의 그만두기처럼 읽기 전용 대화에도 준다. 요청자의 일인지는 서버가 본다 */
  onStopSubtask?: (
    card: TaskCard,
    subtaskId: number,
  ) => Promise<SubtaskStopOutcome>;
  /** 큰 작업 카드의 끝난 줄을 펼칠 때 그 줄의 결과 글을 읽는다. 읽지 못하면 null 이다 */
  subtaskResult?: (
    card: TaskCard,
    subtaskId: number,
  ) => Promise<SubtaskResult | null>;
  /** 일 카드 줄의 「작업 과정 보기」 를 처음 펼칠 때 그 줄의 작업 과정을 읽는다. 읽지 못하면 null 이다 */
  subtaskSteps?: (
    card: TaskCard,
    subtaskId: number,
  ) => Promise<SubtaskSteps | null>;
  /** 일 카드 안 질문 카드의 답을 보낸다. 그만두기처럼 이어 쓸 수 없는 대화에도 늘 준다. 없으면 질문 카드는 누를 수 없는 모양이다 */
  onAnswerAsk?: (
    card: TaskCard,
    askId: number,
    answers: string[][],
  ) => Promise<AskAnswerOutcome>;
  /** 일 카드의 결과 답이 실패하거나 멈췄을 때 「결과 다시 전달」 이 부른다. 읽기 전용 대화는 주지 않는다 */
  onRetryDelivery?: (deliveryId: number) => void;
  deliveryRetrying?: boolean;
  /**
   * 하위 작업 줄이 띄운 상품 고르기 카드다(`SubtaskLine.offerIds`). 상품 카드 목록이 갖고, 이 카드는 답 아래가 아니라 줄 안에 그린다
   * (purchase-flow design 「PR7 카드 한 장(웹)」). 아직 읽지 못했으면 null 이다
   */
  offerOf?: (offerId: string) => ProductOffer | null;
  /** 그 번호의 상품 고르기 카드를 그린다 */
  renderOffer?: (offerId: string) => ReactNode;
};

/** 큰 작업 카드 줄 그만두기의 결과다. 성공이면 그 줄 안에 보일 한 줄(없으면 null)과 그 뒤 줄의 상태, 실패면 확인 창에 보일 글이다 */
export type SubtaskStopOutcome =
  | { ok: true; notice: string | null; state: SubtaskLineState }
  | { ok: false; message: string };

type TaskCardProps = {
  card: TaskCard;
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
};

/**
 * 대화의 맡긴 일 카드다. 하위 작업이 둘 이상인 일 카드는 큰 작업 카드(`WorkCardView`)로, 그 밖은 지금 카드 모양으로 그린다
 * (multi-task-card spec DECISION12). 한 부품 안에서 가르면 줄이 늘어 모양이 바뀔 때 hook 순서가 바뀌어 부품을 나눈다.
 */
export function TaskCardView(props: TaskCardProps) {
  return isMultiWork(props.card) ? (
    <WorkCardView {...props} />
  ) : (
    <SingleTaskCardView {...props} />
  );
}

/**
 * 맡긴 일 카드 하나다. 그 일을 맡긴 답 아래에 한 자리로 있고 상태만 바뀐다(spec REQ5). 끝난 카드와 실패, 그만둔 카드는 한 줄로 접는다.
 *
 * <p>확인 필요면 넘기기 카드와 승인 카드를 이 안에 그린다. 카드는 대화 흐름에만 그린다(chat-flow-only spec REQ2). 그 답이 화면에 없으면 대화 맨 아래다.
 *
 * <p>진행 중이거나 확인 필요인 카드는 머리 아래에 한 줄을 둔다. 맡은 에이전트의 마지막 중간 안내면 「비서 안내」 라벨을 붙이고, 없으면 마지막
 * 도구의 정해 둔 문구다(spec REQ8, DECISION4). 이 줄이 바뀌어도 대화에는 새 줄이 생기지 않는다.
 */
function SingleTaskCardView({ card, actions, renderApproval }: TaskCardProps) {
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
  // 하위 작업이 하나인 일 카드의 그 줄과 보고다. 보고가 있으면 결과 보기를 그린다(multi-task-card spec REQ11).
  const work = typeof card.workId === "number";
  const only = work ? (card.subtasks?.[0] ?? null) : null;
  // 화면은 라우트가 읽은 값을 그대로 받으므로 칸이 없을 수 있다(TaskCard 의 delegationIds 와 같다).
  const report = only?.report ?? null;
  // 보고가 있는 끝난 카드는 접지 않는다. 그만둔 카드는 지금처럼 접는다(multi-task-card spec DECISION46).
  const folded =
    (card.state === "SUCCEEDED" ||
      card.state === "FAILED" ||
      card.state === "STOPPED") &&
    (report === null || card.state === "STOPPED");
  // 진행 중이거나 확인 필요인 카드는 「N분째」 를 1분마다 다시 그린다. 서버는 다시 부르지 않는다.
  const active = taskActive(card);
  const now = useMinuteClock(active);
  const elapsed = !active
    ? null
    : !work
      ? taskElapsedText(card.startedAt, now)
      : // 일 카드는 「방금 맡김」 부터 세고, 확인 필요면 지난 시간 대신 상태 글만 보인다(multi-task-card spec DECISION56).
        card.state === "NEEDS_ACTION"
        ? null
        : workElapsedText(card.startedAt, now);
  const name = taskCardName(card, agent.name);
  const handoffs =
    card.state === "NEEDS_ACTION" ? actions.handoffsOf(card.handoffIds) : [];
  const logins = folded ? [] : (actions.loginCardsOf?.(card.handoffIds) ?? []);
  const line = folded
    ? null
    : taskProgressLine(
        card.progress,
        card.state === "RUNNING",
        card.summarizing,
      );
  // 단계 보고면 질문, 로그인, 넘기기, 승인 카드를 지금 단계 안에 그린다. 고르기 카드는 단계 보기가 단계 종류로 놓는다(purchase-flow design 「PR7 카드 한 장(웹)」).
  const stepped = only !== null && report !== null && report.steps && !folded;
  const waits = (
    <CardWaits
      card={card}
      only={only}
      offers={only !== null && !stepped && !folded}
      handoffs={handoffs}
      logins={logins}
      actions={actions}
      renderApproval={renderApproval}
    />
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
          {work ? workStateText(card) : taskStateText(card.state)}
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
      {only !== null && report !== null ? (
        <SingleWorkReport
          card={card}
          line={only}
          report={report}
          folded={folded}
          actions={actions}
          stepWaits={stepped ? waits : null}
          stepStop={
            stepped &&
            only.state === "TIMED_OUT" &&
            actions.onStopSubtask !== undefined ? (
              <SubtaskStop
                card={card}
                line={only}
                actions={actions}
                // 그만두면 카드가 그만둠으로 바뀌어 단계 안의 한 줄을 보일 자리가 없다. 카드 머리의 그만두기와 같은 결과다.
                onNotice={() => undefined}
                focusAfter={() => null}
              />
            ) : null
          }
        />
      ) : null}
      {stepped ? null : waits}
    </section>
  );
}

/**
 * 하위 작업이 하나인 일 카드의 결과 보기다. 그때까지의 보고 아래에 넘기기, 로그인, 승인 카드가 오고(multi-task-card spec DECISION42), 단추는
 * 그 줄과 카드가 끝났을 때만 있다(DECISION54). 그만둔 카드는 접히고, 펼치면 보고 칸이 단추 없이 보인다(DECISION46).
 */
function SingleWorkReport({
  card,
  line,
  report,
  folded,
  actions,
  stepWaits,
  stepStop,
}: {
  card: TaskCard;
  line: SubtaskLine;
  report: WorkReport;
  folded: boolean;
  actions: TaskCardActions;
  stepWaits: ReactNode;
  stepStop: ReactNode;
}) {
  const [open, setOpen] = useState(false);
  return (
    <>
      {folded ? (
        <Button
          type="button"
          variant="link"
          size="xs"
          aria-expanded={open}
          className={cn(touchTarget, "mt-1 px-0")}
          onClick={() => setOpen((value) => !value)}
        >
          {open ? "접기" : "바뀐 내용 보기"}
        </Button>
      ) : null}
      {!folded || open ? (
        <WorkReportSection
          card={card}
          line={line}
          report={report}
          lead={line.name}
          links={line.state === "SUCCEEDED" && card.state === "SUCCEEDED"}
          actions={actions}
          stepWaits={stepWaits}
          stepStop={stepStop}
        />
      ) : null}
    </>
  );
}

/**
 * 하나인 일 카드의 사람 손 카드다. 질문, 로그인과 넘기기, 카드에 딸린 승인, 하위 작업이 띄운 고르기 카드 순이다. 단계 보고면 이 묶음을 지금 단계
 * 안에 그린다
 */
function CardWaits({
  card,
  only,
  offers,
  handoffs,
  logins,
  actions,
  renderApproval,
}: {
  card: TaskCard;
  only: SubtaskLine | null;
  /** 고르기 카드를 이 묶음에 그린다. 단계 보기는 단계 종류로 따로 놓는다 */
  offers: boolean;
  handoffs: Handoff[];
  logins: ReactNode[];
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
}) {
  return (
    <>
      {/* 맡은 에이전트의 질문 카드다. 그때까지의 보고 아래에 둔다(multi-task-card spec DECISION42). 접힌 카드에도 그려 답한 답과 그만둔 질문을 보인다(delegated-ask 스펙 REQ4, REQ6) */}
      {(card.asks ?? []).map((ask) => (
        <DelegatedAskCard
          key={ask.askId}
          card={card}
          ask={ask}
          lineAgent={card.agent}
          actions={actions}
        />
      ))}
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
      {/* 하위 작업이 띄운 고르기 카드다. 단계 보기가 아니면 기다림 카드 자리에 그린다 */}
      {offers && only !== null ? (
        <LineOffers offerIds={only.offerIds} actions={actions} />
      ) : null}
    </>
  );
}

/** 켜 있는 동안 1분마다 지금 시각을 새로 읽는다. 카드의 「N분째」 를 다시 그리려는 것이다 */
export function useMinuteClock(enabled: boolean): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!enabled) return;
    const timer = window.setInterval(() => setNow(Date.now()), 60_000);
    return () => window.clearInterval(timer);
  }, [enabled]);
  return now;
}
