package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.briefing.application.BriefingConnections;
import com.bifos.assistant.connector.briefing.application.dto.BoundConnection;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.taskcatalog.application.dto.SuggestTargetPick;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비서 제안 실행을 열 기본 비서와 맡길 곳을 고른다(docs/features/agent/task-catalog/design.md 의 「제안 실행(PR3)」 의 「맡길 곳」, 설계 DECISION8).
 *
 * <p>맡길 곳은 아침 브리핑과 같은 방법으로 고르되, 지금 쓸 수 있는 연결이 붙은 전문 에이전트 가운데 그 플러그인이 안정 단계인 것만이다. 기본 비서와 맡길 곳 모두 profile 에 판정
 * plugin 이 있어야 한다. 위험한 도구를 막는 장치가 그 plugin 이다. 기본 비서가 직접 읽을 서비스도 안정 단계만 고른다. 설치 상태나 카탈로그를 읽지 못하면 없는 것으로 본다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SuggestTargets {

    private final PrimaryAgents primaryAgents;
    private final AgentService agents;
    private final BriefingConnections connections;
    private final HermesConnectorClient installs;


    /** 기본 비서가 없거나 판정 plugin 이 없으면 비어 있다. */
    public Optional<SuggestTargetPick> of(CurrentUser owner) {
        Optional<Agent> primary = primaryAgents.of(owner);
        if (primary.isEmpty() || !guarded(primary.get())) {
            return Optional.empty();
        }
        Map<String, String> stable = stableConnectors();
        List<BoundConnection> usable = connections.targets(owner.id()).stream()
            .filter(binding -> stable.containsKey(binding.connection().connectorId()))
            .toList();
        List<String> services = usable.stream()
            .filter(binding -> binding.agentIds().contains(primary.get().id()))
            .map(binding -> stable.get(binding.connection().connectorId()))
            .sorted()
            .toList();
        Set<Long> bound = usable.stream()
            .flatMap(binding -> binding.agentIds().stream())
            .collect(Collectors.toSet());
        List<Delegate> delegates = agents.readableBy(owner).stream()
            .filter(agent -> !Objects.equals(agent.id(), primary.get().id()))
            .filter(agent -> Objects.equals(agent.ownerUserId(), owner.id()))
            .filter(agent -> bound.contains(agent.id()))
            .filter(this::guarded)
            .map(agent -> new Delegate(agent.id(), agent.code()))
            .toList();
        return Optional.of(new SuggestTargetPick(primary.get(), delegates, services));
    }


    /** 안정 단계 플러그인의 id 와 이름이다. 카탈로그를 읽지 못하면 비어 있어 직접 읽을 서비스와 맡길 곳이 없다. */
    private Map<String, String> stableConnectors() {
        try {
            Map<String, ConnectorManifest> catalog = connections.catalog().orElseGet(Map::of);
            return catalog.values().stream()
                .filter(manifest -> manifest.appearance().stable())
                .collect(Collectors.toMap(ConnectorManifest::id, ConnectorManifest::title));
        } catch (RuntimeException ex) {
            log.warn("비서 제안의 플러그인 카탈로그를 읽지 못했다 reason={}", ex.getClass().getSimpleName());
            return Map.of();
        }
    }


    private boolean guarded(Agent agent) {
        try {
            return installs.readToolGuard(agent.hermesProfile());
        } catch (RuntimeException ex) {
            log.warn("비서 제안의 판정 plugin 을 읽지 못했다 agentId={}", agent.id(), ex);
            return false;
        }
    }
}
