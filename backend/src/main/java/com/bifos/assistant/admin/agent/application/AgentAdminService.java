package com.bifos.assistant.admin.agent.application;

import com.bifos.assistant.admin.agent.application.dto.AgentCreateCommand;
import com.bifos.assistant.admin.agent.application.dto.AgentUpdateCommand;
import com.bifos.assistant.agent.application.AgentRegistrationService;
import com.bifos.assistant.agent.application.dto.AgentRegistration;
import com.bifos.assistant.agent.application.dto.AgentRevision;
import com.bifos.assistant.agent.application.dto.ManagedAgent;
import com.bifos.assistant.quality.application.EvaluationUserService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 관리자가 에이전트를 등록하고 고치는 유스케이스다.
 *
 * <p>관리자인지는 부르는 쪽이 먼저 확인한다. 저장과 실행 공간 키, 커밋 뒤 기본 도구는
 * {@link AgentRegistrationService} 가 맡는다. 이 서비스는 트랜잭션을 열지 않고, 평가 사용자 번호만 읽어 넘긴다.
 */
@Service
@RequiredArgsConstructor
public class AgentAdminService {
    private final AgentRegistrationService registration;
    private final EvaluationUserService evaluationUsers;


    /** 관리자가 이미 있는 profile 을 에이전트로 등록한다. */
    public ManagedAgent create(AgentCreateCommand command) {
        return registration.register(new AgentRegistration(
            command.code(),
            command.name(),
            command.hermesProfile(),
            command.apiBaseUrl(),
            command.costMode(),
            command.credentialScope(),
            command.visibility(),
            command.ownerEmail()));
    }


    /** 관리 목록에 보일 에이전트다. 지운 에이전트는 두지 않는다. */
    public List<ManagedAgent> list() {
        return registration.list();
    }


    /**
     * 관리자가 에이전트의 사용 여부와 공개 범위, 주소를 고친다. 주인은 바꾸지 못한다(ADR-20261205 / no-owner-change).
     */
    public ManagedAgent update(String code, AgentUpdateCommand command) {
        Long adminId = command.admin() == null ? null : command.admin().id();
        Long evaluationUserId = command.admin() == null
            ? null
            : evaluationUsers.idIn(command.admin().groupId()).orElse(null);
        return registration.revise(code, new AgentRevision(
            command.enabled(),
            command.visibility(),
            command.apiBaseUrl(),
            command.proactiveCheckWritesAllowed(),
            command.runtime(),
            adminId,
            evaluationUserId));
    }
}
