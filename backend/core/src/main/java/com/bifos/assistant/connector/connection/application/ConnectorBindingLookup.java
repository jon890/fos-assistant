package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.connector.connection.application.dto.ConnectorConnectionRef;
import com.bifos.assistant.connector.connection.application.dto.ScheduledWriteTool;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import java.time.Instant;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.proactive.check.application.port.CheckPlugins;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 에이전트에 붙은 연결을 바인딩 행으로만 읽는다(ADR-20261204 / connector-binding).
 *
 * <p>서버 이름은 붙일 때 바인딩 행에 적어 둔 것을 쓰고 카탈로그를 부르지 않는다. 대화와 도구 저장이 turn 마다 대시보드를
 * 기다리지 않고, 운영자가 카탈로그에서 커넥터를 빼도 그 profile 에 설치된 서버 이름을 잃지 않는다. 바인딩 서비스와 다른
 * bean 으로 둔다. 이 조회를 쓰는 {@code agent} 의 서비스를 바인딩 서비스가 거꾸로 부르지 않게 하기 위해서다.
 *
 * <p>플러그인이 선언한 정기 작업(ADR-20261130 / plugin-routines)이 연결과 바인딩을 읽는 곳도 여기다. 위층의 {@code task} 가 연결 저장소를
 * 직접 읽지 않게 읽기만 연다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectorBindingLookup implements AgentConnectorBindings, CheckPlugins {
    /** Hermes 가 MCP 도구의 등록 이름에서 바꾸는 글자다. {@code hermes/docs/contract/tool-hooks.md} 의 「MCP 도구의 등록 이름」 과 같다. */
    private static final String OUTSIDE = "[^A-Za-z0-9_]";

    /** 등록 이름이 길면 Hermes 가 이 길이까지만 남기고 해시를 붙인다. 앞부분은 이보다 길면 맞지 않는다. */
    private static final int KEPT_CHARS = 55;

    private final ConnectorBindingRepository bindings;
    private final ConnectorConnectionRepository connections;
    private final ConnectorCatalogCache catalog;


    @Override
    public boolean hasBindings(Long agentId) {
        return bindings.existsByAgentId(agentId);
    }


    @Override
    public Set<String> connectorServers(Long agentId) {
        return Collections.unmodifiableSortedSet(new TreeSet<>(bindings.findByAgentId(agentId).stream()
            .map(ConnectorBinding::mcpServer)
            .filter(Objects::nonNull)
            .toList()));
    }


    @Override
    public Set<String> connectorToolPrefixes(Long agentId) {
        return Collections.unmodifiableSortedSet(new TreeSet<>(connectorServers(agentId).stream()
            .map(ConnectorBindingLookup::toolPrefix)
            .toList()));
    }


    /** 살펴보기 입력에 싣는다. 카탈로그를 읽지 못해도 살펴보기가 실패하지 않게 이름 대신 id 를 준다. */
    @Override
    @Transactional(readOnly = true)
    public List<Attached> attachedTo(Long userId, Long agentId) {
        Set<String> own = connectorIds(bindings.findByAgentId(agentId));
        Set<String> others = connectorIds(bindings.findByConnectionUserIdIn(List.of(userId)));
        others.removeAll(own);
        return Stream.concat(
            own.stream().map(id -> new Attached(id, titleOf(id), false)),
            others.stream().map(id -> new Attached(id, titleOf(id), true))).toList();
    }


    private static Set<String> connectorIds(List<ConnectorBinding> rows) {
        return rows.stream().map(binding -> binding.connection().connectorId()).collect(Collectors.toCollection(TreeSet::new));
    }


    private String titleOf(String connectorId) {
        try {
            return catalog.find(connectorId).map(ConnectorManifest::title).orElse(connectorId);
        } catch (RuntimeException ex) {
            log.warn("connector catalog unreadable for check input reason={}", ex.getClass().getSimpleName());
            return connectorId;
        }
    }


    /**
     * 그 에이전트에 쓰기 도구(위험도가 읽기가 아닌 도구)를 선언한 플러그인이 {@code READY} 연결과 바인딩으로 붙어 있는가. 평가 시나리오가 아침 브리핑의
     * 쓰기 0건을 판정하기 전에 준비 조건으로 본다(docs/features/admin/scenario-checks/design.md 의 "아침 브리핑의 쓰기 0건"). 카탈로그를 읽지 못하면
     * 예외가 그대로 나간다.
     */
    @Transactional(readOnly = true)
    public boolean bindsWriteTool(Long agentId) {
        List<String> connectorIds = bindings.findByAgentId(agentId).stream()
            .filter(binding -> binding.status() == BindingStatus.READY && binding.connection().status() == ConnectionStatus.READY)
            .map(binding -> binding.connection().connectorId())
            .distinct()
            .toList();
        return connectorIds.stream()
            .map(catalog::find)
            .flatMap(Optional::stream)
            .anyMatch(manifest -> manifest.tools().stream()
                .map(tool -> ConnectorToolPolicies.find(manifest, tool.name()))
                .flatMap(Optional::stream)
                .anyMatch(policy -> policy.risk() != ToolRisk.READ));
    }


    /**
     * 그 에이전트에 {@code READY} 로 붙은 연결의 도구 가운데 예약 작업에 열어도 된다고 선언한({@code scheduled_write}) 것이다. 카탈로그를 읽지 못하면
     * 예외가 그대로 나간다.
     */
    @Transactional(readOnly = true)
    public List<ScheduledWriteTool> scheduledWriteTools(Long agentId) {
        return bindings.findByAgentId(agentId).stream()
            .filter(binding -> binding.status() == BindingStatus.READY && binding.connection().status() == ConnectionStatus.READY)
            .map(binding -> binding.connection().connectorId())
            .distinct()
            .map(catalog::find)
            .flatMap(Optional::stream)
            .flatMap(manifest -> manifest.tools().stream()
                .flatMap(tool -> ConnectorToolPolicies.find(manifest, tool.name()).filter(ToolPolicy::opensForDirectedRun).stream()
                    .map(policy -> new ScheduledWriteTool(HermesToolName.of(manifest.mcpServer(), tool.name()), tool.title(),
                        tool.summary() == null ? tool.description() : tool.summary(), policy.scheduledWrite()))))
            .toList();
    }


    /** 그 상태인 연결 모두다. 매일 돌기가 쓴다. */
    @Transactional(readOnly = true)
    public List<ConnectorConnectionRef> withStatus(ConnectionStatus status) {
        return connections.findByStatus(status).stream()
            .map(connection -> new ConnectorConnectionRef(connection.userId(), connection.connectorId()))
            .toList();
    }


    /** 그 사용자의 그 플러그인 연결이 {@code READY} 인가. */
    @Transactional(readOnly = true)
    public boolean ready(Long userId, String connectorId) {
        return connections.findByUserIdAndConnectorId(userId, connectorId)
            .filter(connection -> connection.status() == ConnectionStatus.READY)
            .isPresent();
    }


    /** 그 연결이 {@code READY} 일 때 그 연결이 {@code READY} 바인딩으로 붙은 에이전트 번호다. 연결이 준비되지 않았으면 비어 있다. */
    @Transactional(readOnly = true)
    public List<Long> readyBoundAgentIds(Long userId, String connectorId) {
        return connections.findByUserIdAndConnectorId(userId, connectorId)
            .filter(connection -> connection.status() == ConnectionStatus.READY)
            .map(connection -> bindings.findByConnectionId(connection.id()).stream()
                .filter(binding -> binding.status() == BindingStatus.READY)
                .map(binding -> binding.agent().id())
                .toList())
            .orElse(List.of());
    }


    /** 그 연결의 칸 값이 바뀌어 저장된 마지막 시각이다. 연결이 없거나 모르면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Instant> settingsChangedAt(Long userId, String connectorId) {
        return connections.findByUserIdAndConnectorId(userId, connectorId).map(connection -> connection.settingsChangedAt());
    }


    /**
     * 그 서버 도구의 등록 이름이 늘 시작하는 글이다.
     *
     * <p>등록 이름은 {@code mcp__<서버>__<도구>} 이고 64자를 넘으면 앞 55자만 남긴다. 그래서 앞부분도 55자까지만 쓴다.
     */
    private static String toolPrefix(String server) {
        String prefix = "mcp__" + server.replaceAll(OUTSIDE, "_") + "__";
        return prefix.length() > KEPT_CHARS ? prefix.substring(0, KEPT_CHARS) : prefix;
    }
}
