package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 기본 비서를 가린다(docs/features/agent/agent-team/design.md 의 DECISION7, DECISION25).
 *
 * <p>칸을 두지 않는다. 기본 비서는 첫 로그인이 사용자의 기본 profile 을 가리키게 만든 에이전트이고, 만들기는 허용 목록이 쥔
 * profile 이름을 받지 않으므로 기본 profile 을 가리키는 에이전트는 그것뿐이다.
 */
@Service
@RequiredArgsConstructor
public class PrimaryAgents {

    private final AgentRepository agents;
    private final ReservedProfileNames reservedProfileNames;


    /** 요청자의 기본 비서다. 주인이 요청자이고 profile 이 요청자의 기본 profile 인 지우지 않은 에이전트다. 없으면 비어 있다. */
    public Optional<Agent> of(CurrentUser user) {
        return reservedProfileNames.profileOf(user.email())
            .flatMap(agents::findByHermesProfileAndDeletedAtIsNull)
            .filter(agent -> Objects.equals(agent.ownerUserId(), user.id()));
    }


    /**
     * 주어진 에이전트 가운데 주인의 기본 비서인 것의 번호다. 주인이 있고 profile 이 그 주인의 기본 profile 과 같은 에이전트다.
     *
     * <p>관리 목록이 다른 사용자의 비서를 알아보게 쓴다(docs/features/chat/assistant-presence/design.md 의 「관리자 응답의 비서 표시(PR2)」).
     * profile 이름이 허용 목록의 누군가 것인지만 보지 않는다. 주인을 다른 사용자로 바꾼 옛 비서도 비서로 보이기 때문이다. 허용 목록은 주인들을
     * 모아 한 번만 읽는다.
     */
    public Set<Long> ownersPrimaryIds(Collection<Agent> agents) {
        Set<Long> owners = agents.stream()
            .map(Agent::ownerUserId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, String> profiles = reservedProfileNames.profilesOfUsers(owners);
        return agents.stream()
            .filter(agent -> agent.ownerUserId() != null
                && Objects.equals(profiles.get(agent.ownerUserId()), agent.hermesProfile()))
            .map(Agent::id)
            .collect(Collectors.toSet());
    }
}
