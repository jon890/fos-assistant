package com.bifos.assistant.task.application;

import com.bifos.assistant.connector.briefing.application.BriefingConnections;
import com.bifos.assistant.connector.briefing.application.dto.BoundConnection;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.UserGuide;
import com.bifos.assistant.proactive.check.application.port.BriefingDelegateGuides;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.TaskRepository;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 브리핑이 맡길 에이전트에 붙은 켜진 서비스의 사용자 지침을 지금 설정에서 읽는다(briefing-personalization 스펙 DECISION21). 입력의 서비스 지침 구역과 같은
 * 조건이다. 끈 서비스, 카탈로그에 없는 서비스, 지침 칸을 풀지 못한 날은 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
class BriefingAgentGuides implements BriefingDelegateGuides {

    private final TaskRepository tasks;
    private final BriefingItems items;
    private final BriefingConnections connections;


    @Override
    public List<UserGuide> of(Long ownerUserId, Long agentId) {
        Map<String, String> guides = tasks.findFirstByOwnerUserIdAndKind(ownerUserId, TaskKind.BRIEFING)
            .flatMap(items::connectorGuides).orElseGet(Map::of);
        if (guides.isEmpty()) {
            return List.of();
        }
        Map<String, ConnectorManifest> catalog = connections.catalog().orElseGet(Map::of);
        return connections.targets(ownerUserId).stream()
            .filter(binding -> binding.connection().briefingEnabled() && binding.agentIds().contains(agentId))
            .map(BoundConnection::connection)
            .filter(connection -> guides.containsKey(connection.connectorId()) && catalog.containsKey(connection.connectorId()))
            .map(connection -> new UserGuide(catalog.get(connection.connectorId()).title(), guides.get(connection.connectorId())))
            .toList();
    }
}
