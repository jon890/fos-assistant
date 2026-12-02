package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.runcard.application.port.BrowserRunCards;
import com.bifos.assistant.browser.runcard.application.port.BrowserRunOrigins;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.usage.execution.application.ExecutionProgress;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 브라우저 카드가 묻는 두 가지를 답한다(docs/features/connectors/chat-service-connection/design.md 의 「PR5 브라우저 카드」). 루트 실행의 트리가 띄운
 * 열린 사람 카드가 있는지, 플러그인이 쥔 탭이 어느 루트 실행의 것인지다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserRuns implements BrowserRunCards, BrowserRunOrigins {

    private final ConnectorHandoffRepository handoffs;
    private final AgentExecutionRepository executions;
    private final ExecutionProgress progress;
    private final ConnectorCatalogCache catalog;


    @Override
    @Transactional(readOnly = true)
    public boolean waiting(long rootExecutionId) {
        return handoffs.existsOpenCardInTree(rootExecutionId, List.of(ActionStatus.PENDING, ActionStatus.EXECUTING));
    }


    /**
     * 그 사용자의 도는 실행 가운데 마지막으로 시작한 도구가 「내 브라우저」 를 쓰는 플러그인 도구인 실행들의 루트가 하나면 그 번호다. 둘 이상이면 어느
     * 실행의 탭인지 몰라 적지 않는다.
     */
    @Override
    @Transactional(readOnly = true)
    public Optional<Long> root(long userId) {
        // 도는 실행은 몇 개뿐이라 상태로 읽고 사용자로 고른다.
        List<AgentExecution> running = executions.findByStatus(ExecutionStatus.RUNNING).stream()
            .filter(execution -> execution.userId() != null && execution.userId() == userId).toList();
        if (running.isEmpty()) {
            return Optional.empty();
        }
        Set<String> browserTools = catalog.manifests().stream()
            .filter(ConnectorManifest::ownerBrowser)
            .flatMap(manifest -> manifest.tools().stream().map(ConnectorTool::name))
            .collect(Collectors.toSet());
        Map<Long, String> lastTools = progress.lastTools(running.stream().map(AgentExecution::id).toList());
        Set<Long> roots = running.stream()
            .filter(execution -> browserTool(lastTools.get(execution.id()), browserTools))
            .map(AgentExecution::treeRootId)
            .collect(Collectors.toSet());
        return roots.size() == 1 ? roots.stream().findFirst() : Optional.empty();
    }


    /** Hermes 의 도구 이름은 {@code mcp__<서버>__<도구>} 꼴이다. 끝 이름이 그 플러그인 도구인지 본다. */
    static boolean browserTool(String toolName, Set<String> browserTools) {
        if (toolName == null || !toolName.startsWith("mcp__")) {
            return false;
        }
        return browserTools.contains(toolName.substring(toolName.lastIndexOf("__") + 2));
    }
}
