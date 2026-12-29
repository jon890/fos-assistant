"use client";

import type { ReopenLogin } from "./expired-login";
import type { ReactNode } from "react";
import type { HandoffAction, Handoff } from "@/lib/handoff";
import type { ProductOffer } from "@/lib/product-offer";
import type { TaskCard } from "@/lib/task-card";
import {
  isMultiWork,
  type SubtaskLineState,
  type SubtaskResult,
} from "@/lib/work-card";
import type { SubtaskSteps } from "@/lib/work-report";
import type { AskAnswerOutcome } from "./delegated-ask-card";
import { PlanCardView, type PlanCardActions } from "./plan-card";
import { SingleTaskCardView } from "./single-task-card";
import type { TaskStopOutcome } from "./task-card-menu";
import { WorkCardView } from "./work-card";

export { useMinuteClock } from "./use-minute-clock";

/** 카드 안의 넘기기와 승인, 단추가 부르는 일이다. 대화 안의 카드가 쓴다. */
export type TaskCardActions = PlanCardActions & {
  /** 그 번호의 열린 넘기기다. 카드는 카드의 번호, 큰 작업 카드의 줄은 그 줄의 번호로 부른다 */
  handoffsOf: (handoffIds: readonly string[]) => Handoff[];
  /** 그 번호의 넘기기가 띄운 로그인과 연결 카드다. 맡긴 답 아래 따로 두지 않고 카드 안에 그린다(chat-service-connection spec DECISION100) */
  loginCardsOf?: (handoffIds: readonly string[]) => ReactNode[];
  onOpenHandoff: (handoff: Handoff) => void;
  onDoneHandoff: (handoff: Handoff, action: HandoffAction) => void;
  /** 로그인 만료로 끝난 줄의 "다시 열기" 다. 읽기 전용 지난 대화에도 준다. 이어 갈 수 있는지는 서버가 본다 */
  onReopenLogin?: ReopenLogin;
  /** 줄 안 넘기기의 「다시 하기」 가 거절된 까닭이다. 없으면 null 이다 */
  handoffErrorOf?: (handoffId: string) => string | null;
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
  /**
   * 일 카드 줄의 「작업 과정 보기」 를 처음 펼칠 때 그 줄의 작업 과정을 읽는다. `last` 를 주면 마지막 그 줄만 읽는다(진행 중 줄의 최근 세 줄).
   * 읽지 못하면 null 이다
   */
  subtaskSteps?: (
    card: TaskCard,
    subtaskId: number,
    last?: number,
  ) => Promise<SubtaskSteps | null>;
  /** 일 카드 안 질문 카드의 답을 보낸다. 그만두기처럼 이어 쓸 수 없는 대화에도 늘 준다. 없으면 질문 카드는 누를 수 없는 모양이다 */
  onAnswerAsk?: (
    card: TaskCard,
    askId: number,
    answers: string[][],
    selectedOptionIndexes: number[][],
  ) => Promise<AskAnswerOutcome>;
  /** 일 카드의 결과 답이 실패하거나 멈췄을 때 「결과 다시 전달」 이 부른다. 읽기 전용 대화는 주지 않는다 */
  onRetryDelivery?: (deliveryId: number) => void;
  deliveryRetrying?: boolean;
  /**
   * 하위 작업 줄이 띄운 상품 고르기 카드다(`SubtaskLine.offerIds`). 상품 카드 목록이 갖고, 이 카드는 답 아래가 아니라 줄 안에 그린다
   * (purchase-flow design 「PR7 카드 한 장(웹)」). 아직 읽지 못했으면 null 이다
   */
  offerOf?: (offerId: string) => ProductOffer | null;
  /** 시간이 지난 줄 카드의 「다시 찾기」 를 청한다. 막힌 준비 넘기기의 「다시 하기」 가 준비 시간이 지나 거절된 뒤 넘기기 카드가 부른다 */
  retryOffer?: (offerId: string) => void;
  /** 그 번호의 상품 고르기 카드를 그린다 */
  renderOffer?: (offerId: string) => ReactNode;
};

/** 큰 작업 카드 줄 그만두기의 결과다. 성공이면 그 줄 안에 보일 한 줄(없으면 null)과 그 뒤 줄의 상태, 실패면 확인 창에 보일 글이다 */
export type SubtaskStopOutcome =
  | { ok: true; notice: string | null; state: SubtaskLineState }
  | { ok: false; message: string };

export type TaskCardProps = {
  card: TaskCard;
  actions: TaskCardActions;
  renderApproval?: (actionId: string) => ReactNode;
};

/**
 * 대화의 맡긴 일 카드다. 하위 작업이 둘 이상인 일 카드는 큰 작업 카드(`WorkCardView`)로, 그 밖은 지금 카드 모양으로 그린다
 * (multi-task-card spec DECISION12). 한 부품 안에서 가르면 줄이 늘어 모양이 바뀔 때 hook 순서가 바뀌어 부품을 나눈다.
 */
export function TaskCardView(props: TaskCardProps) {
  const { card, actions } = props;
  const plan = card.plan ? (
    <PlanCardView card={card} plan={card.plan} actions={actions} />
  ) : null;
  return (
    <>
      {plan}
      {card.state === "PLAN" ? null : isMultiWork(card) ? (
        <WorkCardView {...props} />
      ) : (
        <SingleTaskCardView {...props} />
      )}
    </>
  );
}
