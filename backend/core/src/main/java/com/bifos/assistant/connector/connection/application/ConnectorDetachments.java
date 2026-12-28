package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOperationFailure;
import com.bifos.assistant.connector.connection.application.port.ConnectionApprovals;
import com.bifos.assistant.connector.connection.application.port.ConnectorRelayConnections;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingOrigin;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 바인딩을 profile 에서 떼고, 뗀 까닭에 맞게 승인 줄과 연결이 기억하는 에이전트를 정리한다(ADR-20261204 / connector-binding).
 *
 * <p>권한은 보지 않고 잠그지 않는다. 부르는 쪽이 주인을 확인하고 사용자 행과 에이전트 행을 잠근 트랜잭션 안에서 부른다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorDetachments {
    private static final String STEP_DETACH = "detach";

    private final ConnectorBindingRepository bindings;
    private final HermesConnectorClient connector;
    private final ConnectionApprovals approvals;
    private final HomeAgents homeAgents;
    private final ConnectorRelayConnections relayConnections;
    private final Clock clock;


    /**
     * 주인이 에이전트에서 연결을 뗀다.
     *
     * <p>그 에이전트가 판정한 승인 줄만 끝낸다. 상시 허락은 사용자와 커넥터에 묶여 다른 에이전트의 바인딩에도 걸리므로 두고,
     * 떼기는 도구 목록에서 이름을 빼므로 재시작을 기다리지 않는다. 일부러 뗀 것이라, 이렇게 떼어 붙은 곳이 없어지면 연결을 끊거나 다시 붙일 때까지
     * 저절로 붙이지 않는다.
     */
    void detachByOwner(CurrentUser user, Agent agent, ConnectorConnection connection, ConnectorBinding binding) {
        approvals.rejectPendingFor(connection, agent.id(), now());
        try {
            detach(binding);
        } catch (RuntimeException ex) {
            ConnectorBindingInstalls.warn(STEP_DETACH, connection.connectorId(), ex);
            throw new ConnectorOperationFailure();
        }
        if (bindings.findByConnectionId(connection.id()).isEmpty()) {
            homeAgents.left(user, connection, agent);
            connection.detachedByOwner(agent.id());
        }
    }


    /**
     * 지우는 에이전트의 바인딩을 모두 뗀다.
     *
     * <p>profile 에서 떼고 행을 지운다. 뒤의 삭제가 실패해 트랜잭션이 되돌려지면 행은 남고 profile 에서는 떼어진 상태다.
     * 다음 연결 확인이 설치가 configured 가 아닌 것을 보고 그 바인딩을 {@code PENDING} 으로 둔다.
     */
    void detachAll(Agent agent) {
        for (ConnectorBinding binding : bindings.findByAgentId(agent.id())) {
            ConnectorConnection connection = binding.connection();
            String connectorId = connection.connectorId();
            approvals.rejectPendingFor(connection, agent.id(), now());
            try {
                detach(binding);
            } catch (RuntimeException ex) {
                ConnectorBindingInstalls.warn(STEP_DETACH, connectorId, ex);
                throw new ConnectorOperationFailure();
            }
            connection.agentDeleted(agent.id());
        }
    }


    /** 연결을 끊으면서 바인딩을 떼고, 다시 연결할 때 붙일 원래 에이전트를 적는다. 외부 호출이 실패하면 {@link #detach} 와 같다. */
    void detachForDisconnect(CurrentUser user, ConnectorBinding binding) {
        detach(binding);
        if (binding.origin() != BindingOrigin.COMPANION) {
            homeAgents.left(user, binding.connection(), binding.agent());
        }
    }


    /** 자동으로 붙인 줄을 거둘 때에는 직접 뗀 선택을 기록하지 않는다. */
    void detachCompanion(ConnectorBinding binding) {
        approvals.rejectPendingFor(binding.connection(), binding.agent().id(), now());
        detach(binding);
    }


    /**
     * 바인딩을 profile 에서 떼고 행을 지운다. 외부 호출이 실패하면 예외를 그대로 던지고 행은 남는다.
     *
     * <p>카탈로그에서 빠진 커넥터도 대시보드가 소유 기록으로 서버와 env를 지운다.
     */
    public void detach(ConnectorBinding binding) {
        Agent agent = binding.agent();
        String profile = agent.hermesProfile();
        String connectorId = binding.connection().connectorId();
        connector.unbindConnector(profile, connectorId, agent.sandboxOwner());
        bindings.delete(binding);
        relayConnections.forget(binding.id());
    }


    private Instant now() {
        return Instant.now(clock);
    }
}
