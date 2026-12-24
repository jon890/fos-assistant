package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 독립 기능 플러그인을 다시 연결할 때 붙일 원래 에이전트를 적고 읽는다(docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 *
 * <p>적을 때와 읽을 때 같은 기준으로 가린다. 읽을 때만 가리면 붙일 수 없는 번호가 자리를 차지해, 쓰던 에이전트가 있는데도 새로 만든다.
 */
@Component
@RequiredArgsConstructor
class HomeAgents {

    private final AgentRepository agents;
    private final PrimaryAgents primaryAgents;


    /** 연결이 적어 둔 번호의 에이전트를 지금도 붙일 수 있으면 그 에이전트다. 기본 비서는 독립 기능의 자리가 아니라 뺀다. */
    Optional<Agent> attachable(CurrentUser user, Long agentId) {
        return agents.findById(agentId)
            .filter(agent -> !agent.isDeleted() && user.id().equals(agent.ownerUserId()) && agent.visibility() == AgentVisibility.PRIVATE)
            .filter(agent -> !isPrimary(user, agent));
    }


    /**
     * 연결이 이 에이전트에서 떨어졌다. 적어 둔 원래 에이전트가 없거나 이제 붙일 수 없으면 이 에이전트를 원래 에이전트로 적는다. 기본 비서는
     * 적지 않는다. 부르는 쪽의 트랜잭션 안에서 부른다.
     */
    void left(CurrentUser user, ConnectorConnection connection, Agent agent) {
        if (isPrimary(user, agent) || connection.homeAgent().flatMap(id -> attachable(user, id)).isPresent()) {
            return;
        }
        connection.leftHome(agent.id());
    }


    private boolean isPrimary(CurrentUser user, Agent agent) {
        return primaryAgents.of(user).filter(primary -> primary.id().equals(agent.id())).isPresent();
    }
}
