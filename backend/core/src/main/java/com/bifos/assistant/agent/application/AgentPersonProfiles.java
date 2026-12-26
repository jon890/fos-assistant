package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.port.ProfileProvisioning;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.user.application.port.PersonProfiles;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 사람을 더하는 {@code user} 에게 에이전트 표의 profile 이름과 profile 만들기를 내준다. 트랜잭션을 따로 열지 않는다. */
@Component
@RequiredArgsConstructor
class AgentPersonProfiles implements PersonProfiles {

    private final AgentRepository agents;
    private final ProfileProvisioning provisioning;


    @Override
    public boolean usedByAgent(String profileName) {
        return agents.existsByHermesProfile(profileName);
    }


    @Override
    public void provision(String profileName) {
        provisioning.provision(profileName);
    }
}
