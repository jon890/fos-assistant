package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 플러그인이 쥔 탭의 루트 실행을 찾는 판정을 본다(chat-service-connection 설계의 「PR5 브라우저 카드」). */
class ConnectorBrowserRunsTest {

    private static final long USER = 7L;

    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ExecutionProgress progress = mock(ExecutionProgress.class);
    private final ConnectorCatalogCache catalog = mock(ConnectorCatalogCache.class);
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final ConnectorActionRoots actionRoots = mock(ConnectorActionRoots.class);
    private final ConnectorBrowserRuns runs = new ConnectorBrowserRuns(mock(ConnectorHandoffRepository.class), executions, progress,
        catalog, actions, actionRoots);


    @BeforeEach
    void setUp() {
        ConnectorTool tool = mock(ConnectorTool.class);
        when(tool.name()).thenReturn("product_search");
        ConnectorManifest shop = mock(ConnectorManifest.class);
        when(shop.ownerBrowser()).thenReturn(true);
        when(shop.id()).thenReturn("shop");
        when(shop.tools()).thenReturn(List.of(tool));
        when(catalog.manifests()).thenReturn(List.of(shop));
        when(actions.findByUserIdAndStatusOrderByIdAsc(USER, ActionStatus.EXECUTING)).thenReturn(List.of());
        when(actionRoots.ofExecutions(anyCollection())).thenReturn(Map.of());
    }


    @Test
    @DisplayName("도는 실행의 마지막 도구가 브라우저 플러그인 도구이거나 다리 도구면 그 루트이고, 루트가 둘이면 적지 않는다")
    void runningRoots() {
        AgentExecution bridged = execution(31L, 30L);
        AgentExecution other = execution(41L, 40L);
        when(executions.findByStatus(ExecutionStatus.RUNNING)).thenReturn(List.of(bridged, other));
        when(progress.lastTools(anyCollection())).thenReturn(Map.of(31L, "tool_call", 41L, "web_search"));
        assertThat(runs.root(USER)).contains(30L);

        when(progress.lastTools(anyCollection())).thenReturn(Map.of(31L, "tool_call", 41L, "mcp__shop__product_search"));
        assertThat(runs.root(USER)).isEmpty();
    }


    @Test
    @DisplayName("답이 끝난 뒤 승인해 실행 중인 브라우저 플러그인 승인 줄이면 그 줄을 띄운 루트다")
    void approvedRoot() {
        when(executions.findByStatus(ExecutionStatus.RUNNING)).thenReturn(List.of());
        when(progress.lastTools(anyCollection())).thenReturn(Map.of());
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.connectorId()).thenReturn("shop");
        when(action.originExecutionId()).thenReturn(52L);
        when(actions.findByUserIdAndStatusOrderByIdAsc(USER, ActionStatus.EXECUTING)).thenReturn(List.of(action));
        when(actionRoots.ofExecutions(List.of(52L))).thenReturn(Map.of(52L, 50L));

        assertThat(runs.root(USER)).contains(50L);
    }


    private static AgentExecution execution(Long id, Long root) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(id);
        when(execution.userId()).thenReturn(USER);
        when(execution.treeRootId()).thenReturn(root);
        return execution;
    }
}
