"use client";

import { AgentAvatar } from "@/components/agent/agent-avatar";
import {
  useAnswerAgent,
  type AgentIdentity,
} from "@/components/agent/agent-badge";
import { useLatch } from "@/components/agent/use-latch";
import { resultLook } from "@/lib/avatar-look";
import { cn } from "cn";
import { useAnswerNameHidden } from "./assistant-row";
import { StateLabel } from "./state-label";
import {
  delegationStatusLabel,
  labelIdentity,
  requestedByText,
  resultArrivalText,
  type AgentLabel,
  type DelegationLine,
} from "@/lib/delegation";
import type { MentionDelegation } from "@/lib/mention";

/**
 * 답 본문 아래의 맡긴 줄이다. 「(이름표) 비서 → 쇼핑 담당에게 맡김 · 진행 중」. 맡긴 자리는 저장되지 않으므로 늘 본문 아래에
 * 두어 새로 고쳐도 같은 자리다(docs/features/agent/agent-team/design.md 의 DECISION13).
 */
export function DelegationLines({ lines }: { lines: DelegationLine[] }) {
  const from = useAnswerAgent();
  // 기본 비서가 맡긴 줄은 앞 이름 없이 「○○ 담당에게 맡김」 이다(chat-service-connection spec REQ13)
  const fromHidden = useAnswerNameHidden();
  if (lines.length === 0) return null;
  return (
    <ul className="mt-2 flex flex-col gap-1">
      {lines.map((line) => {
        const agent = labelIdentity(line.agent);
        return (
          <li
            key={line.executionId}
            data-testid="delegation-line"
            data-status={line.status}
            className="flex min-w-0 items-center gap-2 text-xs text-muted-foreground"
          >
            <AgentAvatar
              agent={agent}
              mood="idle"
              motion="still"
              className="size-6"
            />
            <span className="min-w-0 truncate">
              {fromHidden ? "" : `${from.name} → `}
              {agent.name}에게 맡김
            </span>
            <span aria-hidden="true">·</span>
            <StateLabel
              testId="delegation-status"
              state={line.status}
              className="shrink-0 font-medium"
            >
              {delegationStatusLabel(line.status)}
            </StateLabel>
          </li>
        );
      })}
    </ul>
  );
}

/**
 * `@` 로 맡긴 질문 아래의 줄이다. 「(이름표) 나 → 쇼핑 담당에게 맡김 · 진행 중」. 맡긴 줄과 같은 크기다
 * (docs/features/agent/agent-team/design.md 의 「PR4 @ 멘션」).
 */
export function MentionLine({ line }: { line: MentionDelegation }) {
  const agent = labelIdentity(line.agent);
  return (
    <p
      data-testid="mention-line"
      data-status={line.status}
      className="mt-1 flex min-w-0 max-w-full items-center gap-2 text-xs text-muted-foreground"
    >
      <AgentAvatar
        agent={agent}
        mood="idle"
        motion="still"
        className="size-6"
      />
      <span className="min-w-0 truncate">나 → {agent.name}에게 맡김</span>
      <span aria-hidden="true">·</span>
      <StateLabel
        testId="mention-status"
        state={line.status}
        className="shrink-0 font-medium"
      >
        {delegationStatusLabel(line.status)}
      </StateLabel>
    </p>
  );
}

/**
 * 결과 줄 앞의 캐릭터다. 끝남이나 실패 모습이고, 열어 둔 대화에서 사건으로 받은 줄만 한 번 움직인다
 * (docs/features/chat/agent-avatar/spec.md 의 REQ10, DECISION17). 이력을 다시 읽어 줄이 바뀌어도 받은 줄이었다는 것을 기억한다.
 */
export function ResultAvatar({
  agent,
  status,
  arrivedLive,
}: {
  agent: AgentIdentity;
  status: string;
  arrivedLive: boolean;
}) {
  const live = useLatch(arrivedLive);
  const look = resultLook({ status, arrivedLive: live });
  return (
    <AgentAvatar
      agent={agent}
      mood={look.mood}
      motion={look.motion}
      className="size-5"
      data-testid="result-avatar"
    />
  );
}

/** 결과 도착 줄이다. 결과마다 맡은 에이전트의 캐릭터와 「쇼핑 담당이 끝냈어요」 를 한 줄씩 그린다. */
export function ResultArrivalLines({
  lines,
  arrivedLive = false,
}: {
  lines: DelegationLine[];
  /** 열어 둔 대화에서 사건으로 받은 알림 줄이다 */
  arrivedLive?: boolean;
}) {
  return lines.map((line) => (
    <p
      key={line.executionId}
      data-testid="result-arrival"
      data-status={line.status}
      className="flex min-w-0 max-w-full items-center gap-2 text-sm"
    >
      <ResultAvatar
        agent={labelIdentity(line.agent)}
        status={line.status}
        arrivedLive={arrivedLive}
      />
      <span className="min-w-0 break-words">{resultArrivalText(line)}</span>
    </p>
  ));
}

/** 위임 자식처럼 대화의 에이전트가 아닌 에이전트가 요청한 승인 카드 위의 「쇼핑 담당이 요청」 줄이다. */
export function RequestedBy({
  label,
  grouped,
}: {
  label: AgentLabel;
  grouped: boolean;
}) {
  return (
    <p
      data-testid="approval-requested-by"
      className={cn(
        "flex min-w-0 items-center gap-2 text-sm text-muted-foreground",
        grouped ? null : "-mt-1",
      )}
    >
      <AgentAvatar
        agent={labelIdentity(label)}
        mood="idle"
        motion="still"
        className="size-6"
      />
      <span className="min-w-0 break-words">{requestedByText(label)}</span>
    </p>
  );
}
