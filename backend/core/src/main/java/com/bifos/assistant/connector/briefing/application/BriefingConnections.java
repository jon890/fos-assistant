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


    /** 브리핑 설정에 보이는 연결이다. 권한이 만료된 연결도 넣어, 매일 오는 다시 연결 안내를 사용자가 끌 수 있게 한다. */
    public List<ConnectorConnection> listed(long userId) {
        return candidates(userId).stream().map(BoundConnection::connection).toList();
    }


    /** 준비된 연결과 그 연결이 준비된 에이전트다. */
    public List<BoundConnection> targets(long userId) {
        return candidates(userId).stream().filter(each -> !each.connection().reconnectRequired()).toList();
    }


    /**
     * 브리핑이 읽거나 만료를 알릴 후보다. 준비된 연결과 권한이 만료돼 다시 연결해야 하는 연결을 붙은 에이전트와 함께 준다. 만료된 동안 설치가 준비 안 됨이 될 수 있어 만료된
     * 연결은 바인딩의 상태를 보지 않는다.
     */
    public List<BoundConnection> candidates(long userId) {
        return connections.findBriefingBindings(userId, ConnectionStatus.READY, BindingStatus.READY, ConnectionStatus.PENDING).stream()
            .filter(each -> each.connection().status() == ConnectionStatus.READY || each.connection().reconnectRequired())
            .collect(Collectors.groupingBy(BriefingBinding::connection, LinkedHashMap::new,
                Collectors.mapping(BriefingBinding::agentId, Collectors.filtering(Objects::nonNull, Collectors.toList()))))
            .entrySet().stream()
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
