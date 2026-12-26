package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.chat.turn.application.port.ScheduledWriteTools;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 예약 작업의 지시문에 적을 열린 도구의 이름을 플러그인 선언에서 읽는다. 허용이 켜졌는지는 보지 않고 모델에게도 알리지 않는다. */
@Component
@RequiredArgsConstructor
public class ScheduledWriteToolNames implements ScheduledWriteTools {

    private final ConnectorBindingRepository bindings;
    private final ConnectorCatalogCache catalog;


    @Override
    public List<String> openTools(Long userId, Long agentId) {
        return bindings.findByAgentId(agentId).stream()
            .filter(binding -> binding.connection().userId().equals(userId)
                && binding.status() == BindingStatus.READY && binding.connection().status() == ConnectionStatus.READY)
            .flatMap(this::openToolsOf)
            .sorted()
            .toList();
    }


    private Stream<String> openToolsOf(ConnectorBinding binding) {
        return ConnectorActionDetails.readManifest(catalog, binding.connection().connectorId()).stream()
            .flatMap(manifest -> manifest.tools().stream()
                .filter(tool -> opened(manifest, tool))
                .map(tool -> HermesToolName.of(manifest.mcpServer(), tool.name())));
    }


    private static boolean opened(ConnectorManifest manifest, ConnectorTool tool) {
        return !tool.controlPlaneOnly()
            && ConnectorToolPolicies.find(manifest, tool.name()).filter(policy -> policy.scheduledWrite() != null).isPresent();
    }
}
