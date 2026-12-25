package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.application.port.AgentConnectorNames;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.config.ConnectorBindingProperties;
import com.bifos.assistant.connector.connection.domain.BoundConnector;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ReadyBinding;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 에이전트 목록에 보일 플러그인 이름을 읽는다(docs/features/agent/agent-team/design.md 「할 수 있는 일을 모으기」).
 *
 * <p>바인딩과 연결이 모두 {@code READY} 인 줄만 센다. 이름은 카탈로그 캐시의 manifest {@code title} 이다. 캐시를 쓰는 까닭은 이름이
 * 보관 시간만큼 늦어도 위험이 없고, 목록을 열 때마다 대시보드를 부르지 않기 위해서다. 카탈로그를 읽지 못하면 모든 이름을 비우고, manifest
 * 가 없는 플러그인만 뺀다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectorNameLookup implements AgentConnectorNames {
    private final ConnectorBindingRepository bindings;
    private final ConnectorCatalogCache catalog;
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingProperties properties;
    private final ConnectorAttachRetries retries;
    private final Clock clock;


    @Override
    public Map<Long, List<String>> readyConnectorNames(Collection<Long> agentIds) {
        if (agentIds.isEmpty()) {
            return Map.of();
        }
        List<ReadyBinding> usable = bindings.findUsableByAgentIds(agentIds, BindingStatus.READY, ConnectionStatus.READY);
        if (usable.isEmpty()) {
            return Map.of();
        }
        Map<String, Optional<String>> titles = new HashMap<>();
        Map<Long, TreeSet<String>> names = new TreeMap<>();
        try {
            for (ReadyBinding binding : usable) {
                Optional<String> title = titles.computeIfAbsent(
                    binding.connectorId(), id -> catalog.find(id).map(ConnectorManifest::title));
                title.ifPresent(value -> names.computeIfAbsent(binding.agentId(), key -> new TreeSet<>()).add(value));
            }
        } catch (RuntimeException ex) {
            log.warn("connector catalog unreadable for agent capabilities reason={}", ex.getClass().getSimpleName());
            return Map.of();
        }
        Map<Long, List<String>> result = new HashMap<>();
        names.forEach((agentId, values) -> result.put(agentId, List.copyOf(values)));
        return result;
    }


    /**
     * 보통 플러그인은 직접 떼어도 기본 비서에 저절로 붙으므로 독립 기능({@link ConnectorManifest#needsShell()})만 센다. 준비되지 않은 연결은 다시 붙일 수
     * 없어 뺀다. 직접 뗀 기록은 다시 붙이는 설치가 끝나야 지워지므로, 붙은 줄이 있는 연결도 뺀다.
     */
    @Override
    public Map<Long, List<String>> detachedConnectorNames(Map<Long, Long> ownerByAgentId) {
        if (ownerByAgentId.isEmpty()) {
            return Map.of();
        }
        List<ConnectorConnection> detached = connections.findByUserIdIn(ownerByAgentId.values().stream().distinct().toList()).stream()
            .filter(connection -> connection.status() == ConnectionStatus.READY)
            .filter(connection -> connection.detachedAgent().map(ownerByAgentId::get).filter(connection.userId()::equals).isPresent())
            .toList();
        if (detached.isEmpty()) {
            return Map.of();
        }
        Set<Long> bound = bindings.findBoundConnectionIds(detached.stream().map(ConnectorConnection::id).toList());
        Map<Long, TreeSet<String>> names = new HashMap<>();
        try {
            for (ConnectorConnection connection : detached) {
                if (bound.contains(connection.id())) {
                    continue;
                }
                catalog.find(connection.connectorId()).filter(ConnectorManifest::needsShell).ifPresent(
                    manifest -> names.computeIfAbsent(connection.detachedAgent().orElseThrow(), key -> new TreeSet<>()).add(manifest.title()));
            }
        } catch (RuntimeException ex) {
            log.warn("connector catalog unreadable for detached connectors reason={}", ex.getClass().getSimpleName());
            return Map.of();
        }
        return names.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
    }


    @Override
    public Map<Long, List<AgentCapabilities.Preparing>> preparingConnectors(Collection<Long> agentIds) {
        if (agentIds.isEmpty()) {
            return Map.of();
        }
        List<ConnectorBinding> pending = bindings.findByAgentIdInAndStatusAndConnectionStatus(
            agentIds, BindingStatus.PENDING, ConnectionStatus.READY);
        Instant now = clock.instant();
        try {
            return pending.stream()
                .flatMap(binding -> preparing(binding, now).stream())
                .sorted(Comparator.comparing(entry -> entry.getValue().name()))
                .collect(Collectors.groupingBy(Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toUnmodifiableList())));
        } catch (RuntimeException ex) {
            log.warn("connector catalog unreadable for preparing connectors reason={}", ex.getClass().getSimpleName());
            return Map.of();
        }
    }


    /** 서버가 이어 가지 않는 바인딩은 기다려도 준비되지 않으므로 빈 값이다. */
    private Optional<Map.Entry<Long, AgentCapabilities.Preparing>> preparing(ConnectorBinding binding, Instant now) {
        BoundAgentSummary summary = BoundAgentSummary.from(binding, retries.scheduled(binding, now), now, properties.applyDelay(), properties.cycleIdleMax());
        if (!summary.preparing()) {
            return Optional.empty();
        }
        return catalog.find(binding.connection().connectorId())
            .map(manifest -> Map.entry(binding.agent().id(), new AgentCapabilities.Preparing(manifest.title(), summary.readyInMinutes())));
    }


    /**
     * 카탈로그 캐시로 본다. 플러그인을 지운 뒤 보관 시간만큼 늦게 보여도 위험이 없다. Control Plane 이 받지 않는 선언도 빠진 것으로
     * 센다. 그 플러그인의 도구는 판정이 거절해 쓸 수 없기 때문이다.
     */
    @Override
    public Set<Long> onlyRemovedConnectors(Collection<Long> agentIds) {
        if (agentIds.isEmpty()) {
            return Set.of();
        }
        List<BoundConnector> bound = bindings.findBoundConnectorsByAgentIds(agentIds);
        if (bound.isEmpty()) {
            return Set.of();
        }
        Set<String> listed;
        try {
            listed = catalog.manifests().stream().map(ConnectorManifest::id).collect(Collectors.toSet());
        } catch (RuntimeException ex) {
            log.warn("connector catalog unreadable for removed connectors reason={}", ex.getClass().getSimpleName());
            return Set.of();
        }
        // 빈 카탈로그는 읽기 실패와 같이 본다. 대시보드가 막 떠 목록을 아직 못 읽은 때에 모든 전문 에이전트가 한꺼번에 빠지지 않게 한다.
        if (listed.isEmpty()) {
            return Set.of();
        }
        Set<Long> withListed = new HashSet<>();
        Set<Long> all = new HashSet<>();
        for (BoundConnector binding : bound) {
            all.add(binding.agentId());
            if (listed.contains(binding.connectorId())) {
                withListed.add(binding.agentId());
            }
        }
        all.removeAll(withListed);
        return Set.copyOf(all);
    }
}
