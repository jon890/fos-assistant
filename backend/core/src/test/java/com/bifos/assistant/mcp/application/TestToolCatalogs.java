package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.browserfile.application.McpBrowserFileTool;
import com.bifos.assistant.mcp.tool.artifact.application.McpArtifactTool;
import com.bifos.assistant.mcp.tool.connector.application.McpConnectorListTool;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectorListing;
import com.bifos.assistant.mcp.tool.contentdraft.application.McpContentDraftImageTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.McpContentDraftPreviewTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.McpContentDraftReadTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.McpContentDraftSaveTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.McpContentDraftWriteTool;
import com.bifos.assistant.mcp.tool.conversation.application.McpConversationReadTool;
import com.bifos.assistant.mcp.tool.conversation.application.McpConversationSearchTool;
import com.bifos.assistant.mcp.tool.delegate.application.McpAgentDelegateStepsTool;
import com.bifos.assistant.mcp.tool.delegate.application.McpAgentDelegateTool;
import com.bifos.assistant.mcp.tool.delegate.application.McpAgentListTool;
import com.bifos.assistant.mcp.tool.delegate.application.McpAgentStatusTool;
import com.bifos.assistant.mcp.tool.delegate.application.McpAgentStopTool;
import com.bifos.assistant.mcp.tool.delegate.application.McpAskAnswerTool;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpacePut;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceRead;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceSearch;
import com.bifos.assistant.mcp.tool.followup.application.McpFollowUpDoneTool;
import com.bifos.assistant.mcp.tool.followup.application.McpFollowUpListTool;
import com.bifos.assistant.mcp.tool.followup.application.McpFollowUpProposeTool;
import com.bifos.assistant.mcp.tool.knowledge.application.McpKnowledgeArchiveTool;
import com.bifos.assistant.mcp.tool.knowledge.application.McpKnowledgeWriteTool;
import com.bifos.assistant.mcp.tool.mediaobservation.application.McpMediaObservationListTool;
import com.bifos.assistant.mcp.tool.mediaobservation.application.McpMediaObservationRecordTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryForgetTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryKindsTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryReadTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.tool.memory.application.McpMemorySearchTool;
import com.bifos.assistant.mcp.tool.report.application.McpReportTool;
import com.bifos.assistant.mcp.tool.taskknowledge.application.McpTaskKnowledgeRead;
import com.bifos.assistant.mcp.tool.taskknowledge.application.McpTaskKnowledgeResultTool;
import com.bifos.assistant.mcp.tool.taskknowledge.application.McpTaskKnowledgeWriteTool;
import com.bifos.assistant.mcp.tool.userprofile.application.McpUserProfileReadTool;
import com.bifos.assistant.mcp.tool.userprofile.application.McpUserProfileUpdateTool;
import com.bifos.assistant.mcp.tool.worktree.application.McpWorkTreeListTool;
import com.bifos.assistant.mcp.tool.worktree.application.McpWorkTreeReadTool;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.mcp.application.port.AnsweredStuckCards;
import com.bifos.assistant.mcp.application.port.ApprovalResumes;
import com.bifos.assistant.mcp.application.port.TaskRequests;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.McpBrowserSimpleAuthRequestTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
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
     * @param stubs 부른 것을 확인할 가짜 도구. 정의는 같은 클래스의 실제 도구가 답하고 호출만 받는다
     */
    public static McpToolRegistry registry(McpTool<?>... stubs) {
        return registry(LiveProperties.fixed(DelegationProperties.class, SETTINGS), stubs);
    }


    /** 실제 도구에 하나를 더한 등록부다. */
    public static McpToolRegistry registryWith(McpTool<?> added) {
        List<McpTool<?>> tools = tools(LiveProperties.fixed(DelegationProperties.class, SETTINGS));
        tools.add(added);
        return new McpToolRegistry(tools);
    }


    private static List<McpTool<?>> tools(LiveProperties<DelegationProperties> properties) {
        return new ArrayList<>(List.of(
            new McpConnectorListTool(mock(ConnectorListing.class)), new McpMemoryKindsTool(null, null), new McpMemoryForgetTool(null, null, null, null),
            new McpUserProfileReadTool(null, null), new McpUserProfileUpdateTool(null, null, null), new McpMemoryRemember(null, null, null, null),
            new McpMemoryReadTool(null, null, null), new McpMemorySearchTool(null, null, null), new McpKnowledgeWriteTool(null, null, null, null),
            new McpKnowledgeArchiveTool(null, null, null), new McpReportTool(null), new McpArtifactTool(null, null),
            new McpTaskKnowledgeRead(null, null, null, null, null, null, null), new McpTaskKnowledgeWriteTool(null, null, null, null, null, null, null, null, null, null),
            new McpTaskKnowledgeResultTool(null, null, null, null), new McpFollowUpProposeTool(null, null, null, null), new McpFollowUpListTool(null, null),
            new McpFollowUpDoneTool(null, null, null, null, null, null), new McpConversationSearchTool(null, null), new McpConversationReadTool(null, null),
            new McpWorkTreeListTool(null, null), new McpWorkTreeReadTool(null, null), new McpFileSpacePut(null, null, null),
            new McpFileSpaceSearch(null, null, null), new McpFileSpaceRead(null, null), new McpMediaObservationListTool(null, null),
            new McpMediaObservationRecordTool(null, null, null), new McpContentDraftWriteTool(null, null, null), new McpContentDraftReadTool(null, null),
            new McpContentDraftImageTool(null, null), new McpContentDraftPreviewTool(null, null, null), new McpContentDraftSaveTool(null, null),
            new McpAgentListTool(null, null), new McpAskAnswerTool(null, null), new McpAgentDelegateTool(null, null, null, null, null, properties),
            new McpAgentDelegateStepsTool(null, null, null, null, null, null, properties), new McpAgentStatusTool(null, null, null, null, properties),
            new McpAgentStopTool(null, null, null, null, properties), new McpBrowserFileTool(null, null, null, null)));
    }


    private static McpToolRegistry registry(LiveProperties<DelegationProperties> properties, McpTool<?>... stubs) {
        List<McpTool<?>> tools = tools(properties);
        for (McpTool<?> stub : stubs) {
            tools.replaceAll(tool -> tool.getClass().isInstance(stub) ? new Stubbed<>(tool, stub) : tool);
        }
        return registryOf(tools.toArray(McpTool<?>[]::new));
    }


    /** 준 도구만 가진 등록부다. */
    public static McpToolRegistry registryOf(McpTool<?>... tools) {
        return new McpToolRegistry(List.of(tools));
    }


    /** 정의는 실제 도구가 답하고 호출은 가짜가 받는다. */
    private record Stubbed<A extends Record>(McpTool<A> real, McpTool<A> stub) implements McpTool<A> {

        @SuppressWarnings("unchecked")
        Stubbed(McpTool<A> real, Object stub) {
            this(real, (McpTool<A>)stub);
        }


        @Override
        public McpToolName name() {
            return real.name();
        }


        @Override
        public int order() {
            return real.order();
        }


        @Override
        public String lead() {
            return real.lead();
        }


        @Override
        public Set<McpToolRule> rules() {
            return real.rules();
        }


        @Override
        public Class<A> arguments() {
            return real.arguments();
        }


        @Override
        public ToolVariant variant() {
            return real.variant();
        }


        @Override
        public McpToolResult call(McpCaller caller, A arguments) {
            return stub.call(caller, arguments);
        }
    }


    /** 가짜 도구 서비스가 부를 수 있는 조건만은 실제 선언으로 답하게 한다. */
    public static void answerRules(McpToolService tools) {
        McpToolCatalog catalog = catalog(LiveProperties.fixed(DelegationProperties.class, SETTINGS));
        doAnswer(call -> catalog.rulesOf(call.getArgument(0))).when(tools).rulesOf(any());
    }
}
