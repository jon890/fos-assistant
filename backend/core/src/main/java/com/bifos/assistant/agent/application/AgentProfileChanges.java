package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.dto.PrivateAgentCreated;
import com.bifos.assistant.agent.application.port.AgentProfileCredentials;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 사본을 지우고 접근 범위를 바꾸는 순서를 사용자와 관리자 경로가 함께 쓴다. */
@Component
@RequiredArgsConstructor
public class AgentProfileChanges {

    private final AgentRepository agents;
    private final ObjectProvider<AgentProfileCredentials> credentials;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;


    /** 에이전트 잠금을 잡은 뒤 현재 행을 읽는다. 변경 트랜잭션이 끝날 때까지 잠금을 쥔다. */
    public <T> T locked(Long agentId, Function<Agent, T> change) {
        AgentProfileCredentials port = credentials.getIfAvailable();
        return port == null ? change.apply(current(agentId)) : port.locked(agentId, () -> change.apply(current(agentId)));
    }


    /** 트랜잭션 밖에서 사본을 지운다. 호출자는 locked 안에서 변경을 끝낸다. */
    public void clearWhileIdle(Agent agent) {
        credentials.ifAvailable(port -> port.clearWhileIdle(agent));
    }


    /** 관리자 수정은 사본을 거둔 뒤 기존 행 잠금을 열어 수정한다. */
    public Agent update(String code, Predicate<Agent> clearsProfile, Supplier<Agent> update) {
        Long id = agents.findIdByCode(code).orElseThrow(AgentProfileChanges::notFound);
        return locked(id, current -> {
            if (clearsProfile.test(current)) {
                clearWhileIdle(current);
            }
            return transactions.execute(status -> update.get());
        });
    }


    /** 새 비공개 에이전트는 커밋이 성공한 뒤 반영한다. */
    public void created(Agent agent) {
        if (agent.visibility() == AgentVisibility.PRIVATE) {
            events.publishEvent(new PrivateAgentCreated(agent.id()));
        }
    }


    private Agent current(Long agentId) {
        return agents.findById(agentId).filter(agent -> !agent.isDeleted()).orElseThrow(AgentProfileChanges::notFound);
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
    }
}
