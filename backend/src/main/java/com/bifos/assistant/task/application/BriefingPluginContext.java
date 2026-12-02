package com.bifos.assistant.task.application;

import com.bifos.assistant.connector.connection.application.BriefingConnections;
import com.bifos.assistant.connector.connection.application.BriefingConnections.BoundConnection;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Guide;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Line;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.PluginLines;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 발화 한 번에 쓸 플러그인 줄과 안내를 모은다. */
@Slf4j
@Component
@RequiredArgsConstructor
class BriefingPluginContext {

    private final BriefingConnections connections;
    private final BriefingServices services;


    BriefingContext read(List<BoundConnection> bindings, Long primaryId, List<Delegate> delegates) {
        Map<String, ConnectorManifest> catalog = services.catalog().orElseGet(Map::of);
        List<PluginLines> lines = new ArrayList<>();
        List<Guide> guides = new ArrayList<>();
        List<String> excluded = new ArrayList<>();
        for (BoundConnection binding : bindings) {
            ConnectorConnection connection = binding.connection();
            ConnectorManifest manifest = catalog.get(connection.connectorId());
            if (!connection.briefingEnabled()) {
                excluded.add(manifest == null ? connection.connectorId() : manifest.title());
                continue;
            }
            if (manifest == null || manifest.briefing() == null) {
                continue;
            }
            List<String> codes = delegates.stream().filter(delegate -> binding.agentIds().contains(delegate.id()))
                .map(Delegate::code).toList();
            if (codes.isEmpty() && !binding.agentIds().contains(primaryId)) {
                continue;
            }
            if (manifest.briefing().instruction() != null) {
                guides.add(new Guide(manifest.title(), codes, manifest.briefing().instruction()));
            }
            if (manifest.briefing().tool() != null) {
                List<Line> result = lines(connection, manifest);
                if (!result.isEmpty()) {
                    lines.add(new PluginLines(manifest.title(), codes, result));
                }
            }
        }
        return new BriefingContext(lines, guides, excluded);
    }


    private List<Line> lines(ConnectorConnection connection, ConnectorManifest manifest) {
        try {
            CallResult call = connections.call(connection, manifest);
            if (!call.ok()) {
                log.warn("아침 브리핑 줄을 읽지 못했다 connectorId={} reason={}", manifest.id(), call.error());
                return List.of();
            }
            return BriefingLines.read(call.result());
        } catch (BriefingLines.Invalid ex) {
            log.warn("아침 브리핑 줄을 읽지 못했다 connectorId={} reason={}", manifest.id(), ex.getMessage());
            return List.of();
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑 줄을 읽지 못했다 connectorId={} reason={}", manifest.id(), DashboardCallFailed.describe(ex));
            return List.of();
        }
    }
}
