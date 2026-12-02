package com.bifos.assistant.task.application;

import com.bifos.assistant.connector.connection.application.BriefingConnections;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.task.application.dto.BriefingSetting;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 브리핑에서 사용할 플러그인의 선언과 사용자 설정을 읽는다. */
@Service
@RequiredArgsConstructor
public class BriefingServices {

    private final BriefingConnections connections;
    private final HermesConnectorClient dashboard;


    Optional<Map<String, ConnectorManifest>> catalog() {
        try {
            return Optional.of(ConnectorManifests.read(dashboard).stream()
                .collect(Collectors.toUnmodifiableMap(ConnectorManifest::id, Function.identity(), (first, ignored) -> first)));
        } catch (ApiException ex) {
            return Optional.empty();
        }
    }


    public void update(long userId, String connectorId, boolean enabled) {
        connections.update(userId, connectorId, enabled);
    }


    public BriefingSetting withConnectors(long userId, BriefingSetting schedule) {
        List<BriefingSetting.Connector> rows = catalog().map(catalog -> connections.ready(userId).stream()
            .filter(connection -> catalog.containsKey(connection.connectorId()))
            .map(connection -> row(connection, catalog.get(connection.connectorId())))
            .sorted(Comparator.comparing(BriefingSetting.Connector::title).thenComparing(BriefingSetting.Connector::connectorId))
            .toList()).orElse(null);
        return new BriefingSetting(schedule.enabled(), schedule.time(), schedule.timezone(), schedule.nextFireAt(), rows);
    }


    private static BriefingSetting.Connector row(ConnectorConnection connection, ConnectorManifest manifest) {
        String tool = manifest.briefing() == null ? null : manifest.briefing().tool();
        String summary = manifest.tools().stream()
            .filter(each -> each.name().equals(tool))
            .findFirst().map(ConnectorTool::summary).orElse(null);
        return new BriefingSetting.Connector(manifest.id(), manifest.title(), summary, connection.briefingEnabled());
    }
}
