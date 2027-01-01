"use client";

import { WorkConditions } from "./work-conditions";
import { MessageCircle } from "lucide-react";
import { useState, type ReactNode } from "react";
import { AgentAvatar } from "@/components/agent/agent-avatar";
import { useLatch } from "@/components/agent/use-latch";
import { Button } from "@/components/ui/button";
import { cn } from "cn";
import { labelIdentity } from "@/lib/delegation";
import { taskLook } from "@/lib/avatar-look";
import type { Handoff } from "@/lib/handoff";
import {
  taskActive,
  taskCardKey,
  taskCardName,
  taskElapsedText,
  taskProgressLine,
  taskStateText,
  type TaskCard,
  type TaskCardState,
} from "@/lib/task-card";
import { workStateText, type SubtaskLine } from "@/lib/work-card";
import { workElapsedText, type WorkReport } from "@/lib/work-report";
import { DelegatedAskCard } from "./delegated-ask-card";
import { useDelegatedTools } from "./delegated-tools-context";
import { DeliveryRetry } from "./delivery-retry";
import { ExpiredLogin } from "./expired-login";
import { HandoffCard } from "./handoff-list";
import { StateLabel } from "./state-label";
import { TaskCardMenu } from "./task-card-menu";
import type { TaskCardActions, TaskCardProps } from "./task-card";
import { useMinuteClock } from "./use-minute-clock";
import { WorkReportSection } from "./work-report-view";
import { handoffRetryProps, LineOffers } from "./work-steps-view";
import { SubtaskStop } from "./work-subtask-stop";
import { Collapse } from "./collapse";
import { RecentSteps } from "./recent-steps";

/**
 * 맡긴 일 카드 하나다. 그 일을 맡긴 답 아래에 한 자리로 있고 상태만 바뀐다(spec REQ5). 끝난 카드와 실패, 그만둔 카드는 한 줄로 접는다.
 *
 * <p>확인 필요면 넘기기 카드와 승인 카드를 이 안에 그린다. 카드는 대화 흐름에만 그린다(chat-flow-only spec REQ2). 그 답이 화면에 없으면 대화 맨 아래다.
 *
 * <p>진행 중이거나 확인 필요인 카드는 머리 아래에 한 줄을 둔다. 맡은 에이전트의 마지막 중간 안내면 「비서 안내」 라벨을 붙이고, 없으면 마지막
 * 도구의 정해 둔 문구다(spec REQ8, DECISION4). 이 줄이 바뀌어도 대화에는 새 줄이 생기지 않는다.
 */
export function SingleTaskCardView({
  card,
  actions,
  renderApproval,
}: TaskCardProps) {
  const agent = labelIdentity(card.agent);
  // 맡은 에이전트 캐릭터의 모습이다. 이 화면에서 진행 중을 본 카드만 끝날 때 한 번 움직인다(agent-avatar 스펙 REQ9, DECISION17).
  const sawActive = useLatch(taskActive(card));
  const tools = useDelegatedTools();
  const running = card.delegationIds.flatMap((id) => tools.get(id) ?? []);
  const look = taskLook({ state: card.state, running, sawActive });
  // 그만두기 답의 한 줄이다. 그 답 뒤 카드가 그 상태인 동안만 보인다. 누른 쪽 카드에만 보인다.
  const [notice, setNotice] = useState<{
    text: string;
    state: TaskCardState;
  } | null>(null);
  // 하위 작업이 하나인 일 카드의 그 줄과 보고다. 보고가 있으면 결과 보기를 그린다(multi-task-card spec REQ11).
  const work = typeof card.workId === "number";
  const only = work ? (card.subtasks[0] ?? null) : null;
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
        "flow-card mt-2 rounded-lg border border-border text-sm",
        // 접히는 높이와 함께 여백도 움직여 카드가 한 번에 줄어든다.
        "transition-[padding] duration-slow ease-out",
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
        <StateLabel
          testId="task-card-state"
          state={card.state}
          partial={work && card.partial}
          className="shrink-0 font-medium"
        >
          {work ? workStateText(card) : taskStateText(card.state)}
        </StateLabel>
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
        {card.state === "FAILED" ? (
          <Button
            type="button"
            variant="link"
            size="xs"
            onClick={() => actions.onRetry(card)}
          >
            다시 맡기기
          </Button>
        ) : null}
        {/* 아래 접히는 묶음이 메뉴 단추의 넓힌 자리 위에 그려지지 않게 한 겹 올린다. */}
        <div className="relative z-1 ml-auto flex items-center">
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
      <WorkConditions conditions={card.conditions} />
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
      {/* 진행 중인 일 카드는 맡은 에이전트의 최근 동작 세 줄을 펼쳐 보인다(work-in-view spec REQ3, DECISION11) */}
      {only !== null ? (
        <RecentSteps card={card} line={only} actions={actions} />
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
      {only?.timedOut === "LOGIN" && (
        <p className="mt-1 text-muted-foreground">
          <ExpiredLogin
            login={only.expiredLogin}
            onReopen={actions.onReopenLogin}
          />
        </p>
      )}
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
            only.timedOut !== "LOGIN" &&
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
          // 아래 접히는 묶음이 넓힌 자리 위에 그려지지 않게 한 겹 올린다.
          className="relative z-1 mt-1 px-0"
          onClick={() => setOpen((value) => !value)}
        >
          {open ? "접기" : "바뀐 내용 보기"}
        </Button>
      ) : null}
      {/* 접힌 동안에도 보고를 그려 두어 끝난 카드가 미끄러지듯 접히고 펼쳐진다(work-in-view design "접힘 움직임") */}
      <Collapse open={!folded || open} data-testid="work-report-fold">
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
      </Collapse>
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
      {/* 맡은 에이전트의 질문 카드다. 그때까지의 보고 아래에 둔다(multi-task-card spec DECISION42). 접힌 카드에도 그려 답한 질문 한 줄과 그만둔 질문을 보인다(delegated-ask 스펙 REQ4, REQ6) */}
      {card.asks.map((ask) => (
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
              {...handoffRetryProps(handoff, only, actions)}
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
        <LineOffers line={only} actions={actions} />
      ) : null}
    </>
  );
}
