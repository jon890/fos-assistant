package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.application.dto.AgentRegistration;
import com.bifos.assistant.agent.application.dto.AgentRevision;
import com.bifos.assistant.agent.application.dto.ManagedAgent;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.UserIds;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 에이전트를 등록하고 고친 뒤 관리 화면 값으로 돌려준다.
 *
 * <p>관리자인지는 부르는 쪽이 먼저 확인한다. 잠금 조회와 닿는지 확인과 저장이 한 트랜잭션 안에서 돈다.
 */
@Service
@RequiredArgsConstructor
public class AgentRegistrationService {
    private final AgentRepository agents;
    private final AgentEndpointProbe endpointProbe;
    private final AgentRuntimeSetting runtimeSetting;
    private final AgentDefaultToolsets defaultToolsets;
    private final AgentProfileChanges profileChanges;
    private final UserIds userIds;
    private final AgentCapabilitiesReader capabilitiesReader;
    private final PrimaryAgents primaryAgents;


    /**
     * 이미 있는 profile 을 에이전트로 등록한다. 커밋한 뒤 요청 밖에서 운영 설정의 기본 도구를 켠다. 이미 켜진 실행 공간 도구는 커밋 전에 이 에이전트의
     * 실행 공간 키로 다시 저장한다.
     */
    @Transactional
    public ManagedAgent register(AgentRegistration command) {
        if (agents.findByCode(command.code()).isPresent()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "this agent code is already used");
        }
        Long ownerId = ownerId(command.ownerEmail());
        // 잘못된 주소나 profile 로 등록하면 그 에이전트의 모든 대화가 실패한다. 저장하기 전에 닿는지 본다.
        endpointProbe.requireReachable(command.apiBaseUrl(), command.hermesProfile());
        Agent agent = Agent.of(
            command.code(),
            command.name(),
            command.hermesProfile(),
            command.apiBaseUrl(),
            command.costMode(),
            command.credentialScope(),
            ownerId);
        Agent saved = agents.save(agent);
        // 이미 있는 profile 에 실행 공간 도구가 켜져 있으면 다른 주인 키나 옛 설정의 공간을 가리킬 수 있다. 쓸 수 있게 되기 전에 이 에이전트의
        // 키로 다시 저장하고, 옮기지 못하면 등록을 되돌린다.
        defaultToolsets.rewriteSandbox(saved);
        defaultToolsets.applyConfiguredAfterCommit(saved);
        profileChanges.created(saved);
        return ManagedAgent.of(saved, false, false);
    }


    /** 관리 목록에 보일 에이전트다. 지운 에이전트는 되살리지 못하므로 두지 않는다. */
    public List<ManagedAgent> list() {
        List<Agent> listed = agents.findAll().stream().filter(agent -> !agent.isDeleted()).toList();
        Map<Long, AgentCapabilities> capabilities = capabilitiesReader.read(listed);
        Set<Long> primaryIds = primaryAgents.ownersPrimaryIds(listed);
        return listed.stream()
            .map(agent -> ManagedAgent.of(
                agent,
                capabilities.getOrDefault(agent.id(), AgentCapabilities.NONE).connectorRemoved(),
                primaryIds.contains(agent.id())))
            .toList();
    }


    /**
     * 에이전트의 사용 여부와 주소, 런타임을 고친다. 주인은 바꾸지 못한다. 다른 요청이 그 행을 잠그고 있으면 기다리지 않고
     * {@code AGENT_BUSY} 로 거절한다.
     */
    public ManagedAgent revise(String code, AgentRevision revision) {
        Agent saved = profileChanges.update(code, () -> updateLocked(code, revision));
        return ManagedAgent.of(saved, false, primaryAgents.ownersPrimaryIds(List.of(saved)).contains(saved.id()));
    }


    private Agent updateLocked(String code, AgentRevision revision) {
        Agent agent = requireAgentForUpdate(code);
        String apiBaseUrl = effectiveApiBaseUrl(agent, revision.apiBaseUrl());
        boolean enabling = !agent.enabled() && revision.enabled();
        agent.changeEnabled(revision.enabled());
        if (!apiBaseUrl.equals(agent.apiBaseUrl())) {
            agent.changeApiBaseUrl(apiBaseUrl);
        }
        runtimeSetting.apply(agent, revision.runtime(), revision.adminId(), revision.evaluationUserId());
        // 기동 작업은 꺼진 에이전트의 실행 공간을 맞추지 않으므로 켤 때 지금 주인 키로 다시 저장한다. 거절될 수 있는 검사를 모두 마친 뒤
        // 저장 바로 앞에서 부르고, 주소를 바꾼 뒤라야 새 주소의 Hermes 를 읽는다.
        if (enabling) {
            defaultToolsets.rewriteSandbox(agent);
        }
        return agents.save(agent);
    }


    /**
     * 주소를 바꾸는 요청이면 닿는지 본 뒤에 바꾼다.
     *
     * <p>비어 있거나 지금 값과 같으면 아무것도 하지 않는다. 다른 것만 고치는 요청이 주소를 지우거나
     * 쓸데없이 Hermes 를 부르지 않게 한다. 끝의 {@code /} 만 다른 것도 같은 값으로 본다.
     */
    private String effectiveApiBaseUrl(Agent agent, String apiBaseUrl) {
        if (apiBaseUrl == null || apiBaseUrl.isBlank()) {
            return agent.apiBaseUrl();
        }
        String next = stripTrailingSlash(apiBaseUrl.strip());
        if (next.equals(agent.apiBaseUrl())) {
            return agent.apiBaseUrl();
        }
        endpointProbe.requireReachable(next, agent.hermesProfile());
        return next;
    }


    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }


    /**
     * 고칠 에이전트를 잠그고 읽는다. 지운 에이전트는 없는 에이전트와 같다.
     *
     * <p>여기서 막지 않으면 관리자가 {@code enabled=true} 로 지운 에이전트를 되살린다. 그 profile 은 이미
     * 거둬졌을 수 있다.
     */
    private Agent requireAgentForUpdate(String code) {
        Agent agent = agents.findByCodeForUpdate(code)
            .orElseThrow(() -> new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent"));
        if (agent.isDeleted()) {
            throw new ApiException(ErrorCode.AGENT_NOT_FOUND, "no such agent");
        }
        return agent;
    }


    /**
     * 받은 메일 주소의 사용자를 주인으로 고른다.
     *
     * <p>비어 있거나 없는 사용자면 거절한다. 번호 조회는 중복 코드 검사 다음이다.
     */
    private Long ownerId(String ownerEmail) {
        if (ownerEmail == null || ownerEmail.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "an agent needs an owner");
        }
        return userIds.idByEmail(ownerEmail);
    }
}
