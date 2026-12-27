package com.bifos.assistant.connector.briefing.application;

import com.bifos.assistant.connector.briefing.application.dto.BoundConnection;
import com.bifos.assistant.connector.connection.application.ConnectorVerifier;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.dto.ConnectionUsed;
import com.bifos.assistant.connector.connection.domain.BriefingBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사용자 연결과 바인딩을 브리핑에 넘긴다. 줄 도구는 트랜잭션 밖에서 부른다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BriefingConnections {

    private final ConnectorConnectionRepository connections;
    private final ConnectorVerifier verifier;
    private final ConnectorManifests connectorManifests;
    private final ApplicationEventPublisher events;


    public Optional<Map<String, ConnectorManifest>> catalog() {
        try {
            return Optional.of(connectorManifests.read().stream()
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


    /**
     * 브리핑에 켜 두었지만 서비스가 권한 갱신을 거절해 다시 연결할 때까지 읽을 수 없는 연결이다. 사용자가 끊은 연결과 연결을 마친 적 없는 줄은 들지 않는다.
     */
    public List<ConnectorConnection> lost(long userId) {
        return connections.findByUserIdAndStatus(userId, ConnectionStatus.PENDING).stream()
            .filter(connection -> connection.briefingEnabled() && connection.fields().auth().reconnectRequired())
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


    /** 줄 도구를 부른다. 성공하면 그 연결의 사용을 알린다. 사람에게 넘기고 멈춘 결과는 사용이 아니다. 알림이 실패해도 받은 줄은 그대로 쓴다. */
    public CallResult call(ConnectorConnection connection, ConnectorManifest manifest) {
        CallResult result = verifier.briefing(connection, manifest);
        if (result.ok() && !result.handedOff()) {
            try {
                events.publishEvent(new ConnectionUsed(connection.id(), connection.updatedAt()));
            } catch (RuntimeException ex) {
                log.warn("브리핑이 연결을 쓴 것을 알리지 못했다 connectionId={} reason={}", connection.id(), ex.getClass().getSimpleName());
            }
        }
        return result;
    }

}
