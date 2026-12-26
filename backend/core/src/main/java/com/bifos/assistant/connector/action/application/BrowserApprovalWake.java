package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.config.DelegationWakeProperties;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 범용 「내 브라우저」 승인 카드의 결과를 자동 turn 으로 이어 갈지 정한다(docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 승인한
 * 카드로 이어 가기」, ADR-20261201 / browser-approval-wake).
 *
 * <p>줄만 보는 조건은 {@link ControlPlaneActions#continues} 가 갖고, 여기서는 그 줄을 띄운 실행 트리에 사람이 있는지와 깨우기 설정을 더한다.
 * 먼저 살펴보기, 매일 깨우기, 예약 작업과 그 결과를 전하는 turn 이 띄운 카드는 이어 가지 않는다. 플러그인 도구의 사람 없는 실행 판정과 같은
 * {@link SessionOwnerResolver#unattendedTree} 를 쓴다. 판정에 쓰는 값은 실행이 끝난 뒤 바뀌지 않고 깨우기 설정만 바뀔 수 있다.
 */
@Component
@RequiredArgsConstructor
public class BrowserApprovalWake {
    private final AgentExecutionRepository executions;
    private final SessionOwnerResolver owners;
    private final LiveProperties<DelegationWakeProperties> wake;
    private final ConversationRepository conversations;
    private final AgentRepository agents;


    /** 그 줄을 띄운 실행 트리에 사람이 있는가. 실행을 찾지 못하면 없는 쪽으로 본다. */
    public boolean attended(ConnectorAction action) {
        if (action.originExecutionId() == null) {
            return false;
        }
        return executions.findById(action.originExecutionId()).map(origin -> !owners.unattendedTree(origin)).orElse(false);
    }


    /** 그 줄의 결과를 알림 줄과 함께 자동 turn 으로 전하는가. 아니면 알림 줄로만 남긴다. */
    public boolean continues(ConnectorAction action) {
        return wake.current().enabled() && continuable(action);
    }


    /**
     * 깨우기 설정을 보지 않고 줄과 실행 트리만으로 이어 가는 줄인가. 이미 자동 turn 으로 전한 결과를 다시 전달할 때 쓴다. 전한 뒤에 깨우기를
     * 꺼도 사용자가 고른 다시 전달에서 그 결과가 빠지지 않게 한다.
     */
    public boolean continuable(ConnectorAction action) {
        return ControlPlaneActions.continues(action) && attended(action);
    }


    /**
     * 그 카드를 요청한 실행의 에이전트가 대화의 에이전트와 다르면 그 에이전트의 이름이다. 자동 turn 은 대화의 에이전트가 받으므로, 모델 입력에 이
     * 이름을 넣어 그 에이전트에게 이어 맡기게 한다(설계 DECISION18). 같거나 모르면 빈 값이다.
     */
    public Optional<String> requester(ConnectorAction action) {
        if (action.conversationId() == null || action.agentId() == null) {
            return Optional.empty();
        }
        return conversations.findById(action.conversationId())
            .filter(conversation -> !Objects.equals(conversation.agentId(), action.agentId()))
            .flatMap(conversation -> agents.findById(action.agentId()))
            .map(Agent::name);
    }
}
