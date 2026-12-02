package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.connector.connection.domain.BriefingBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorOAuth.VaultAccess;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Objects;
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
            throw ConnectorErrors.notFound();
        }
    }


    public CallResult call(ConnectorConnection connection, ConnectorManifest manifest) {
        VaultAccess oauth = connection.fields().auth().usesOAuth() ? VaultAccess.CURRENT : null;
        return verifier.callVault(connection.userId(), manifest, manifest.briefing().tool(), connection.vault(), oauth);
    }


    public record BoundConnection(ConnectorConnection connection, List<Long> agentIds) {
    }
}
