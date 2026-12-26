package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.tool.delegate.application.McpAgentListTool;
import com.bifos.assistant.mcp.tool.delegate.application.McpAskAnswerTool;
import com.bifos.assistant.mcp.tool.delegate.application.McpDelegateStatusTools;
import com.bifos.assistant.mcp.tool.delegate.application.McpDelegateTools;
import com.bifos.assistant.mcp.tool.account.application.service.McpAccountTools;
import com.bifos.assistant.mcp.tool.artifact.application.McpArtifactTool;
import com.bifos.assistant.mcp.tool.followup.application.McpFollowUpTools;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryReadTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.tool.knowledge.application.McpKnowledgeTools;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryForgetTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.McpContentDraftSnapshots;
import com.bifos.assistant.mcp.tool.contentdraft.application.McpContentDraftTools;
import com.bifos.assistant.mcp.tool.mediaobservation.application.McpMediaObservationTools;
import java.util.ArrayList;
import java.util.List;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceRead;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceSearch;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpacePut;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import com.bifos.assistant.mcp.tool.connector.application.McpConnectorListTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryKindsTool;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.mcp.application.port.AnsweredStuckCards;
import com.bifos.assistant.mcp.application.port.ApprovalResumes;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectorListing;
import com.bifos.assistant.mcp.application.port.TaskRequests;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.McpBrowserSimpleAuthRequestTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.tool.browserfile.application.McpBrowserFileTool;
import com.bifos.assistant.mcp.tool.conversation.application.McpConversationTools;
import com.bifos.assistant.mcp.tool.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.tool.taskknowledge.application.McpTaskKnowledgeWrites;
import com.bifos.assistant.mcp.tool.userprofile.application.McpUserProfileTools;
import com.bifos.assistant.mcp.tool.report.application.McpReportTool;
import com.bifos.assistant.mcp.tool.worktree.application.McpWorkTreeTools;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Duration;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** 실제 도구 서비스의 정의로 만든 도구 목록이다. 정의를 만들 때 부르지 않는 협력 객체는 비워 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestToolCatalogs {
    private static final DelegationProperties SETTINGS = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO);


    public static McpToolCatalog catalog(LiveProperties<DelegationProperties> properties) {
        var resources = new McpBrowserTabDefinitions();
        return new McpToolCatalog(
            new McpApprovalResumeTool(mock(ApprovalResumes.class), mock(BrowserToolAccess.class), mock(AnsweredStuckCards.class)),
            new McpTaskTools(mock(TaskRequests.class), null, new ServiceTimeProperties("Asia/Seoul")),
            new McpServiceConnectTool(null, null, null, null, null, null, null, new McpBrowserRetries(), resources, null), new McpBrowserTurnWaitTool(null, null, null),
            new McpBrowserLoginNeededTool(null, null, null, null, null, null, null, null, resources, null, null),
            new McpBrowserSimpleAuthRequestTool(null, null, null, null, new SavedLoginProperties(true, true), null, null, null, new ServiceTimeProperties("Asia/Seoul")),
            registry(properties), resources);
    }


    /**
     * 실제 도구의 정의를 가진 등록부다. 도구가 쓰는 서비스는 비워 두어 부르면 실패한다.
     *
     * @param stubs 부른 것을 확인할 가짜 도구. 같은 클래스의 도구 자리에 들어간다
     */
    public static McpToolRegistry registry(Object... stubs) {
        return registry(LiveProperties.fixed(DelegationProperties.class, SETTINGS), stubs);
    }


    private static McpToolRegistry registry(LiveProperties<DelegationProperties> properties, Object... stubs) {
        List<Object> tools = new ArrayList<>(List.of(new McpConnectorListTool(mock(ConnectorListing.class)), new McpMemoryKindsTool(null, null),
            new McpMemoryForgetTool(null, null, null, null), new McpUserProfileTools(null, null), new McpAccountTools(null, null), new McpMemoryRemember(null, null, null, null), new McpMemoryReadTool(null, null, null, null, null), new McpKnowledgeTools(null, null, null, null),
            new McpReportTool(null), new McpBrowserFileTool(null, null, null, null), new McpArtifactTool(null, null), new McpTaskKnowledgeWrites(null, null, null, null, null, null, null, null, null, null, null), new McpFollowUpTools(null, null, null, null, new ServiceTimeProperties("Asia/Seoul"), null, null),
            new McpConversationTools(null, null, null), new McpWorkTreeTools(null), new McpFileSpacePut(null, null, null),
            new McpFileSpaceSearch(null, null, null), new McpFileSpaceRead(null, null), new McpTaskKnowledgeRead(null, null, null, null, null, null, null),
            new McpMediaObservationTools(null, null, null, null, null), new McpContentDraftTools(null, null, null, null, null),
            new McpContentDraftSnapshots(null, null, null, null), new McpAgentListTool(null, null), new McpAskAnswerTool(null, null),
            new McpDelegateTools(null, null, null, null, null, null, null, properties), new McpDelegateStatusTools(null, null, null, null, null, null, properties)));
        for (Object stub : stubs) {
            tools.replaceAll(tool -> tool.getClass().isInstance(stub) ? stub : tool);
        }
        return registryOf(tools.toArray());
    }


    /** 준 bean 만 훑어 시작을 마친 등록부다. */
    public static McpToolRegistry registryOf(Object... tools) {
        var beans = new StaticListableBeanFactory();
        for (int i = 0; i < tools.length; i++) {
            beans.addBean("tool" + i, tools[i]);
        }
        var registry = new McpToolRegistry(beans);
        registry.afterSingletonsInstantiated();
        return registry;
    }


    /** 가짜 도구 서비스가 부를 수 있는 조건만은 실제 선언으로 답하게 한다. */
    public static void answerRules(McpToolService tools) {
        McpToolCatalog catalog = catalog(LiveProperties.fixed(DelegationProperties.class, SETTINGS));
        doAnswer(call -> catalog.rulesOf(call.getArgument(0))).when(tools).rulesOf(any());
    }
}
