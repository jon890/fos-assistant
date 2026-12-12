package com.bifos.assistant.connector.briefing.application;

import com.bifos.assistant.connector.briefing.application.dto.BoundConnection;
import com.bifos.assistant.connector.connection.application.ConnectorVerifier;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.domain.BriefingBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자 연결과 바인딩을 브리핑에 넘긴다. 줄 도구는 트랜잭션 밖에서 부른다. */
@Service
@RequiredArgsConstructor
public class BriefingConnections {

    private final ConnectorConnectionRepository connections;
    private final ConnectorVerifier verifier;
    private final HermesConnectorClient dashboard;


    public Optional<Map<String, ConnectorManifest>> catalog() {
        try {
            return Optional.of(ConnectorManifests.read(dashboard).stream()
                .collect(Collectors.toUnmodifiableMap(ConnectorManifest::id, Function.identity(), (first, ignored) -> first)));
        } catch (ApiException ex) {
            return Optional.empty();
        }
    }


    public List<ConnectorConnection> ready(long userId) {
        return connections.findByUserIdAndStatus(userId, ConnectionStatus.READY);
    }


    public List<BoundConnection> targets(long userId) {
        Map<ConnectorConnection, List<Long>> targets = connections.findBriefingBindings(userId, ConnectionStatus.READY, BindingStatus.READY)
            .stream().collect(Collectors.groupingBy(BriefingBinding::connection, LinkedHashMap::new,
                Collectors.mapping(BriefingBinding::agentId, Collectors.filtering(Objects::nonNull, Collectors.toList()))));
        return targets.entrySet().stream()
            .map(entry -> new BoundConnection(entry.getKey(), List.copyOf(entry.getValue())))
            .toList();
    }


    @Transactional
    public void update(long userId, String connectorId, boolean enabled) {
        if (connections.updateBriefingEnabled(userId, connectorId, enabled) == 0
            && connections.findByUserIdAndConnectorId(userId, connectorId).isEmpty()) {
            throw new ApiException(ErrorCode.CONNECTOR_NOT_FOUND, "no such connector");
        }
    }


    /** 요청자의 그 연결 행이 있어야 한다. 연결 상태는 보지 않는다. 없으면 {@code CONNECTOR_NOT_FOUND} 다. */
    public void requireOwned(long userId, String connectorId) {
        if (connections.findByUserIdAndConnectorId(userId, connectorId).isEmpty()) {
            throw new ApiException(ErrorCode.CONNECTOR_NOT_FOUND, "no such connector");
        }
    }


    public CallResult call(ConnectorConnection connection, ConnectorManifest manifest) {
        return verifier.briefing(connection, manifest);
    }

}
