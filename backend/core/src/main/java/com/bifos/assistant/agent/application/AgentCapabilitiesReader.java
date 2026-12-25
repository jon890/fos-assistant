package com.bifos.assistant.agent.application;

import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.application.port.AgentConnectorNames;
import com.bifos.assistant.agent.application.port.ProfileSkillFiles;
import com.bifos.assistant.agent.application.port.ReservedProfileNames;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 에이전트 목록의 할 수 있는 일을 한 번에 모은다(docs/features/agent/agent-team/design.md 「할 수 있는 일을 모으기」).
 *
 * <p>에이전트 목록 화면과 위임 도구 {@code agent_list} 가 같은 값을 쓴다. 플러그인은 바인딩을 한 번에 읽고, 스킬은 에이전트마다
 * 디렉터리 이름만 읽는다. Hermes 를 부르지 않는다. 어느 쪽을 읽지 못해도 예외를 올리지 않고 그 칸을 비운다.
 *
 * <p>붙은 플러그인이 모두 카탈로그에서 빠졌고 올린 스킬도 없는 에이전트는 {@link AgentCapabilities#connectorRemoved()} 를 켠다
 * (docs/features/agent/agent-team/flow.md 「플러그인이 없어진 에이전트」). 기본 비서는 켜지 않는다. 비서는 플러그인 없이도 대화의 입구다.
 */
@Service
@RequiredArgsConstructor
public class AgentCapabilitiesReader {
    private final AgentConnectorNames connectorNames;
    private final ProfileSkillFiles skillFiles;
    private final ReservedProfileNames reservedProfiles;


    /** 에이전트 번호마다의 할 수 있는 일이다. 목록의 모든 에이전트가 들어 있다. */
    public Map<Long, AgentCapabilities> read(List<Agent> agents) {
        if (agents.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = agents.stream().map(Agent::id).toList();
        Map<Long, List<String>> connectors = connectorNames.readyConnectorNames(ids);
        Map<Long, List<String>> detached = connectorNames.detachedConnectorNames(privateOwners(agents));
        Map<Long, List<AgentCapabilities.Preparing>> preparing = connectorNames.preparingConnectors(ids);
        Set<Long> removed = connectorNames.onlyRemovedConnectors(ids);
        Map<Long, AgentCapabilities> result = new HashMap<>();
        for (Agent agent : agents) {
            List<String> skills = skillFiles.uploadedNames(agent.hermesProfile());
            boolean connectorRemoved = removed.contains(agent.id())
                && skills.isEmpty()
                && !reservedProfiles.reservedByPerson(agent.hermesProfile());
            result.put(agent.id(), new AgentCapabilities(
                connectors.getOrDefault(agent.id(), List.of()), skills, connectorRemoved, detached.getOrDefault(agent.id(), List.of()),
                preparing.getOrDefault(agent.id(), List.of())));
        }
        return result;
    }


    /** 뗀 뒤 그룹에 공개한 에이전트는 다시 붙일 수 없고 주인의 서비스 이름이 다른 사람에게 보이므로 뺀다. */
    private static Map<Long, Long> privateOwners(List<Agent> agents) {
        return agents.stream()
            .filter(agent -> agent.visibility() == AgentVisibility.PRIVATE && agent.ownerUserId() != null)
            .collect(Collectors.toMap(Agent::id, Agent::ownerUserId));
    }
}
