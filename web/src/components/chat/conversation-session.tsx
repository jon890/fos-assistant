"use client";

import { FollowUpDropNoticeProvider } from "@/components/chat/follow-up-drop-notice";
import {
  AnswerAgentProvider,
  type AgentIdentity,
} from "@/components/agent/agent-badge";
import { useEffect, useMemo } from "react";
import { PrimaryAgentProvider } from "@/components/agent/agent-avatar";
import { ConversationSessionView } from "./conversation-session-view";
import { DelegatedToolsProvider } from "./delegated-tools-context";
import {
  commandSkillDescriptions,
  commandSkillNames,
  delegationDescriptions,
  delegationLabels,
} from "./skill-command";
import { useStarterSuggestions } from "./use-starter-suggestions";
import { useShellTitle } from "@/components/shell/app-shell";
import { useUseCaseHandoff } from "./use-use-case-handoff";
import { fetchCommandSkills } from "@/lib/chat-api";
import { chosenAssistantName } from "@/lib/agent";
import { agentLabel } from "@/lib/format";
import type { SkillListView } from "@/lib/skill";
import { ConversationSessionProps } from "./conversation-session-types";
import { useConversationSessionState } from "./use-conversation-session-state";
import { useConversationHistory } from "./use-conversation-history";
import { useConversationEvents } from "./use-conversation-events";
import { followServerTurnOf } from "./follow-server-turn";
import { useConversationQueue } from "./use-conversation-queue";
import { useQueuedConfirm } from "./use-queued-confirm";
import { useConversationSend } from "./use-conversation-send";
import { useConversationRetry } from "./use-conversation-retry";
import { useConversationControls } from "./use-conversation-controls";
import { useConversationObservation } from "./use-conversation-observation";
import { useConversationEffects } from "./use-conversation-effects";
import { useSkillDelegation } from "./use-skill-delegation";
import { useMessagePages } from "./use-message-pages";

export function ConversationSession(props: ConversationSessionProps) {
  const state = useConversationSessionState(props);
  const { conversationId, currentConversation, agents, agentCode } = props;
  const {
    freshStart,
    turns,
    sending,
    outgoing,
    skillCommands,
    setSkillCommands,
  } = state;
  const conversationHistory = useConversationHistory({ ...state, ...props });
  const paging = useMessagePages(state);
  const serverTurn = followServerTurnOf({
    ...state,
    ...conversationHistory,
  });
  const conversationEvents = useConversationEvents({
    ...state,
    ...props,
    ...conversationHistory,
    ...serverTurn,
  });
  const queuedConfirm = useQueuedConfirm(state);
  const conversationQueue = useConversationQueue({
    ...state,
    ...props,
    ...queuedConfirm,
    send: (...args) => send(...args),
  });
  const conversationSend = useConversationSend({
    ...state,
    ...props,
    ...conversationHistory,
    ...conversationEvents,
    ...conversationQueue,
  });
  const { send } = conversationSend;
  const conversationRetry = useConversationRetry({
    ...state,
    ...props,
    ...conversationHistory,
    ...conversationEvents,
  });
  const conversationControls = useConversationControls({
    ...state,
    ...props,
    ...conversationHistory,
  });
  useConversationObservation({
    ...state,
    ...props,
    ...conversationHistory,
    ...serverTurn,
  });
  useConversationEffects({
    ...state,
    ...props,
    ...conversationEvents,
    ...serverTurn,
    ...conversationControls,
  });

  const agentLocked = conversationId !== null;

  // 에이전트 행이 없는 대화는 agentCode 가 null 이다. 대화 목록이 먼저 읽혀 빈 코드가 첫 에이전트로 채워져도
  // 그 에이전트의 모델과 사진 단추와 스킬이 이 대화에 보이지 않게, 상태가 아니라 이 값으로 막는다.
  const agentMissing =
    currentConversation !== undefined && currentConversation.agentCode === null;
  const selectedAgent = currentConversation
    ? agentLabel(currentConversation.agentName)
    : agents.find((agent) => agent.code === agentCode)?.name;
  const room = currentConversation?.purpose === "ROOM";
  // 비어 있는 기본 대화도 처음 화면처럼 인사와 시작 제안을 보인다. 이력을 다 읽은 뒤에만 판단한다.
  // 대화 줄이 늦게 오면 목적을 모르므로 비어 있으면 기본 대화로 보고 시작 화면을 먼저 그린다. 입력창이 아래에 그려졌다 가운데로 옮겨 가지 않게 한다.
  const emptyRoom =
    (room || currentConversation === undefined) &&
    !state.messagesLoading &&
    state.pending.queue.items.length === 0;
  const startScreen =
    (freshStart || emptyRoom) &&
    turns.length === 0 &&
    !sending &&
    outgoing === null;
  // 기본 대화의 휴대폰 위 막대는 비서 얼굴과, 이름을 짓기 전이면 앱 이름, 지었으면 그 이름이다(warm-companion 스펙 REQ9, agent-avatar 스펙 DECISION6, DECISION24).
  useShellTitle(
    room
      ? chosenAssistantName(currentConversation?.agentName)
      : startScreen
        ? null
        : (selectedAgent ?? null),
  );
  const currentAgent = agentMissing
    ? undefined
    : agents.find((agent) => agent.code === agentCode);
  // 대화 줄이나 에이전트 목록을 읽기 전에는 머리 줄이 대화의 에이전트를 모른다. 그동안 이름 칸을 비워 "없어요" 가 잠깐 보이지 않게 한다.
  // 에이전트 행이 없는 대화는 대화 줄만으로 "지운 에이전트" 를 알므로 목록을 기다리지 않는다.
  const agentPending =
    !agentMissing &&
    (props.agentsLoading ||
      (conversationId !== null && currentConversation === undefined));
  const starters = useStarterSuggestions(
    startScreen && currentAgent ? currentAgent.code : null,
  );
  const skillCommandsEnabled = currentAgent !== undefined;
  const commandAgentCode = skillCommandsEnabled ? currentAgent.code : null;
  // 비서 대화면 비서 스킬 뒤에 맡길 전문 에이전트의 스킬을 붙이고, 그 스킬로 시작한 글은 맡기기로 보낸다(스펙 assistant-hub REQ10).
  const { delegationTargets, submit } = useSkillDelegation({
    ...state,
    ...conversationHistory,
    primary: currentAgent?.primary === true,
    submit: conversationQueue.submit,
  });
  // 사용 사례 탭의 「시작하기」 가 남긴 글을 기본 대화가 처음 준비됐을 때 보낸다(single-chat-ui design DECISION20).
  // 글은 비서의 제안이나 템플릿이 쓴 것이라, 말풍선은 그대로 그리되 단추가 넣은 글로 표시한다.
  useUseCaseHandoff(room && !state.messagesLoading, (text) => {
    void submit([], text, undefined, undefined, undefined, {
      button: true,
    });
  });
  const skillNames =
    commandAgentCode !== null && skillCommands?.agentCode === commandAgentCode
      ? [...skillCommands.names, ...delegationLabels(delegationTargets)]
      : undefined;
  const skillDescriptions = {
    ...skillCommands?.descriptions,
    ...delegationDescriptions(delegationTargets),
  };

  useEffect(() => {
    if (commandAgentCode === null) return;
    let active = true;
    fetchCommandSkills(commandAgentCode)
      .then((response) =>
        response.ok ? (response.json() as Promise<SkillListView>) : null,
      )
      .then((list) => {
        if (active && list)
          setSkillCommands({
            agentCode: commandAgentCode,
            names: commandSkillNames(list),
            descriptions: commandSkillDescriptions(list),
          });
      })
      .catch(() => {
        // 읽지 못하면 `/` 목록을 띄우지 않는다. 보내면 Control Plane 이 이름을 판별한다.
      });
    return () => {
      active = false;
    };
  }, [commandAgentCode]);

  // 답 이름표는 대화 줄의 값으로 그린다. 꺼진 에이전트는 목록에 없기 때문이다. 대화 줄이 아직 없는 새 대화만 목록 값을 쓴다.
  const listedAgent = agents.find((agent) => agent.code === agentCode);
  const source = currentConversation
    ? {
        name: agentLabel(currentConversation.agentName),
        code: currentConversation.agentCode,
        icon: currentConversation.agentIcon,
        color: currentConversation.agentColor,
      }
    : listedAgent
      ? {
          name: listedAgent.name,
          code: listedAgent.code,
          icon: listedAgent.icon,
          color: listedAgent.color,
        }
      : { name: "비서", code: null };
  // 모든 답 줄이 context 로 이 값을 읽는다. 답 조각마다 새 객체를 내리면 긴 대화의 답 줄이 모두 다시 그려지므로 값이 같으면 같은 참조를 둔다.
  const answerAgent: AgentIdentity = useMemo(
    () => ({
      name: source.name,
      code: source.code,
      icon: source.icon,
      color: source.color,
    }),
    [source.name, source.code, source.icon, source.color],
  );

  // 캐릭터가 기본 비서를 알아보는 code 다(agent-avatar 설계 DECISION12). 카드와 결과 줄의 이름표 값에는 기본 비서인지가 없다.
  // 목록을 읽기 전에도 기본 대화의 에이전트는 기본 비서라 그 code 를 먼저 쓴다.
  const primaryCode =
    agents.find((agent) => agent.primary)?.code ??
    (room ? (currentConversation?.agentCode ?? null) : null);

  return (
    <PrimaryAgentProvider value={primaryCode}>
      <DelegatedToolsProvider value={state.delegatedTools}>
        <AnswerAgentProvider value={answerAgent}>
          <FollowUpDropNoticeProvider>
            <ConversationSessionView
              {...state}
              {...props}
              {...conversationHistory}
              {...conversationQueue}
              {...conversationSend}
              {...conversationRetry}
              {...conversationControls}
              submit={submit}
              followServerTurn={serverTurn.followServerTurn}
              agentLocked={agentLocked}
              agentMissing={agentMissing}
              currentAgent={currentAgent}
              agentPending={agentPending}
              startScreen={startScreen}
              skillNames={skillNames}
              skillDescriptions={skillDescriptions}
              starters={starters}
              answerAgent={answerAgent}
              paging={paging}
            />
          </FollowUpDropNoticeProvider>
        </AnswerAgentProvider>
      </DelegatedToolsProvider>
    </PrimaryAgentProvider>
  );
}
