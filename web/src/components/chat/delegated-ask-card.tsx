"use client";

import { useRef, useState } from "react";
import { labelIdentity, type AgentLabel } from "@/lib/delegation";
import { MAX_TEXT } from "@/lib/ask";
import { delegatedAskClosedText, type DelegatedAsk } from "@/lib/delegated-ask";
import type { TaskCard } from "@/lib/task-card";
import { AskCard, type AskCardState } from "./ask-card";
import type { TaskCardActions } from "./task-card";

/** 질문 카드 답의 결과다. 성공이면 서버가 적은 답, 실패면 카드 아래에 보일 글이다 */
export type AskAnswerOutcome =
  | { ok: true; answers: string[][] | null }
  | { ok: false; message: string };

/**
 * 맡은 에이전트가 일 카드에 올린 질문 카드 하나다(docs/features/agent/delegated-ask/design.md 의 「화면」).
 *
 * <p>비서의 선택 카드 부품(`AskCard`)으로 그리고, 보내면 대화에 메시지를 남기지 않고 답 API 를 부른다. 기한이 없어 하루가 지나도 닫히지
 * 않는다. 서버가 답함이나 닫힘으로 읽으면 그 값을 따른다. 보낸 뒤 서버가 아직 열림으로 읽으면(보내기 전에 나간 다시 읽기가 늦게 온 경우) 보낸
 * 답으로 답함을 보여 카드가 다시 열리지 않는다(rule-68). 카드를 다시 읽어도 부르는 쪽이 `askId` 열쇠로 이 부품을 남겨 고른 값과 직접
 * 입력 칸을 잃지 않는다(rule-61).
 *
 * <p>물은 에이전트가 줄의 맡은 에이전트와 다르면(하위 작업 안에서 다시 맡긴 실행의 질문) 위에 이름표를 둔다(스펙 REQ3).
 */
export function DelegatedAskCard({
  card,
  ask,
  lineAgent,
  actions,
}: {
  card: TaskCard;
  ask: DelegatedAsk;
  /** 질문 카드가 놓인 줄(하위 작업이 하나인 카드는 그 카드)의 맡은 에이전트다 */
  lineAgent: AgentLabel | null;
  actions: TaskCardActions;
}) {
  const [sent, setSent] = useState<string[][] | null>(null);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // 같은 틀에서 두 번 눌러도 답 API 는 한 번만 부른다. 상태는 다음 그리기에서야 바뀐다.
  const inFlight = useRef(false);

  const answered =
    ask.state === "ANSWERED" ? ask.answers : ask.state === "OPEN" ? sent : null;
  const state: AskCardState =
    ask.state === "CLOSED"
      ? "closed"
      : answered !== null || ask.state === "ANSWERED"
        ? "answered"
        : actions.onAnswerAsk
          ? "open"
          : "readonly";
  const asker = labelIdentity(ask.agent);
  const showAsker =
    ask.agent !== null && ask.agent.code !== (lineAgent?.code ?? null);

  async function submit(
    answers: string[][],
    selectedOptionIndexes: number[][],
  ) {
    if (inFlight.current || !actions.onAnswerAsk) return;
    inFlight.current = true;
    setSending(true);
    setError(null);
    const outcome = await actions.onAnswerAsk(
      card,
      ask.askId,
      answers,
      selectedOptionIndexes,
    );
    inFlight.current = false;
    setSending(false);
    if (outcome.ok) setSent(outcome.answers ?? answers);
    else setError(outcome.message);
  }

  return (
    <div
      data-testid="delegated-ask"
      data-ask-id={ask.askId}
      data-state={ask.state}
    >
      {showAsker ? (
        <p
          data-testid="delegated-ask-agent"
          className="text-xs font-medium text-muted-foreground"
        >
          {asker.name}의 질문
        </p>
      ) : null}
      <AskCard
        ask={ask}
        state={state}
        answered={answered}
        onSubmit={submit}
        closedText={delegatedAskClosedText(ask.closedReason)}
        sending={sending}
        inputMaxLength={MAX_TEXT}
        // 서버가 답함이나 닫힘으로 읽은 뒤에는 실패 글을 남기지 않는다. 카드 모양이 그 결과를 보인다.
        error={ask.state === "OPEN" ? error : null}
      />
    </div>
  );
}
