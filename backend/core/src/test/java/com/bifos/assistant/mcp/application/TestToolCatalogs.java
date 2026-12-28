package com.bifos.assistant.mcp.application;

import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentListTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentStatusTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentStopTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAskAnswerTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentDelegateTool;
import com.bifos.assistant.mcp.tool.delegate.application.service.McpAgentDelegateStepsTool;
import com.bifos.assistant.mcp.tool.account.application.service.McpAccountCardTool;
import com.bifos.assistant.mcp.tool.account.application.service.McpAccountListTool;
import com.bifos.assistant.mcp.tool.account.application.service.McpAccountSaveTool;
import com.bifos.assistant.mcp.tool.artifact.application.McpArtifactTool;
import com.bifos.assistant.mcp.tool.followup.application.service.McpFollowUpDoneTool;
import com.bifos.assistant.mcp.tool.followup.application.service.McpFollowUpListTool;
import com.bifos.assistant.mcp.tool.followup.application.service.McpFollowUpProposeTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryReadTool;
import com.bifos.assistant.mcp.tool.memory.application.service.McpMemorySearchTool;
import com.bifos.assistant.mcp.tool.memory.application.service.McpMemoryUndoTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.tool.knowledge.application.service.McpKnowledgeArchiveTool;
import com.bifos.assistant.mcp.tool.knowledge.application.service.McpKnowledgeWriteTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryForgetTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.service.McpContentDraftImageTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.service.McpContentDraftPreviewTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.service.McpContentDraftReadTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.service.McpContentDraftSaveTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.service.McpContentDraftWriteTool;
import com.bifos.assistant.mcp.tool.contentdraft.application.support.ContentDraftCalls;
import com.bifos.assistant.mcp.tool.mediaobservation.application.service.McpMediaObservationListTool;
import com.bifos.assistant.mcp.tool.mediaobservation.application.service.McpMediaObservationRecordTool;
import com.bifos.assistant.mcp.tool.mediaobservation.application.support.MediaObservationCalls;
import com.bifos.assistant.mcp.server.presentation.McpSdkServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.springframework.boot.info.BuildProperties;
import tools.jackson.databind.json.JsonMapper;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceRead;
import com.bifos.assistant.mcp.tool.file.application.service.McpFileSpaceSendTool;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpaceSearch;
import com.bifos.assistant.mcp.tool.file.application.McpFileSpacePut;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import com.bifos.assistant.mcp.tool.connector.application.McpConnectorListTool;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryKindsTool;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.mcp.application.port.AnsweredStuckCards;
import com.bifos.assistant.mcp.application.port.ApprovalResumes;
import com.bifos.assistant.mcp.tool.ask.application.service.McpAskTool;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectorListing;
import com.bifos.assistant.mcp.tool.connector.application.service.McpConnectionResumeTool;
import com.bifos.assistant.mcp.tool.suggestion.application.service.McpTaskSuggestionCheckTool;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskCreateTool;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskDeleteTool;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskListTool;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskReadTool;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskStateTool;
import com.bifos.assistant.mcp.tool.task.application.service.McpTaskUpdateTool;
import com.bifos.assistant.mcp.browser.application.BrowserToolAccess;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserRetries;
import com.bifos.assistant.mcp.browser.application.McpBrowserSimpleAuthRequestTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.tool.browserfile.application.service.McpBrowserFileTool;
import com.bifos.assistant.mcp.tool.browserfile.application.service.McpBrowserFileUploadTool;
import com.bifos.assistant.mcp.tool.conversation.application.service.McpConversationReadTool;
import com.bifos.assistant.mcp.tool.conversation.application.service.McpConversationSearchTool;
import com.bifos.assistant.mcp.tool.conversation.application.support.PastConversationCalls;
import com.bifos.assistant.mcp.tool.taskknowledge.application.service.McpTaskKnowledgeReadTool;
import com.bifos.assistant.mcp.tool.taskknowledge.application.service.McpTaskKnowledgeResultTool;
import com.bifos.assistant.mcp.tool.taskknowledge.application.service.McpTaskKnowledgeWriteTool;
import com.bifos.assistant.mcp.tool.userprofile.application.service.McpUserProfileReadTool;
import com.bifos.assistant.mcp.tool.userprofile.application.service.McpUserProfileUpdateTool;
import com.bifos.assistant.mcp.tool.userprofile.application.support.UserProfileReplies;
import com.bifos.assistant.mcp.tool.report.application.McpReportTool;
import com.bifos.assistant.mcp.tool.worktree.application.service.McpWorkTreeListTool;
import com.bifos.assistant.mcp.tool.worktree.application.service.McpWorkTreeReadTool;
import com.bifos.assistant.mcp.tool.worktree.application.support.WorkTreeCalls;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.time.Duration;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** 실제 도구 서비스의 정의로 만든 도구 목록이다. 정의를 만들 때 부르지 않는 협력 객체는 비워 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestToolCatalogs {
    static final DelegationProperties SETTINGS = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO);


    /** 요청을 실제 MCP SDK 로 읽고 답하는 서버다. */
    public static McpSdkServer server() {
        Properties build = new Properties();
        build.setProperty("version", "test");
        return new McpSdkServer(new BuildProperties(build), JsonMapper.builder().build());
    }


    public static McpToolCatalog catalog(LiveProperties<DelegationProperties> properties) {
        return catalog(registry(properties));
    }


    /** 준 등록부의 도구와 아직 옮기지 않은 도구를 모은 목록이다. */
    public static McpToolCatalog catalog(McpToolRegistry registry) {
        var resources = new McpBrowserTabDefinitions();
        return new McpToolCatalog(
            new McpApprovalResumeTool(mock(ApprovalResumes.class), mock(BrowserToolAccess.class), mock(AnsweredStuckCards.class)),
            new McpServiceConnectTool(null, null, null, null, null, null, null, new McpBrowserRetries(), resources, null), new McpBrowserTurnWaitTool(null, null, null),
            new McpBrowserLoginNeededTool(null, null, null, null, null, null, null, null, resources, null, null),
            new McpBrowserSimpleAuthRequestTool(null, null, null, null, new SavedLoginProperties(true, true), null, new ServiceTimeProperties("Asia/Seoul")),
            registry, resources);
    }


    /**
     * 실제 도구의 정의를 가진 등록부다. 도구가 쓰는 서비스는 비워 두어 부르면 실패한다.
     *
     * @param stubs 부른 것을 확인할 가짜 도구. 같은 클래스의 도구 자리에 들어간다. {@link McpTool} 이면 정의는 실제 도구가 답하고 호출만 받는다
     */
    public static McpToolRegistry registry(Object... stubs) {
        return registry(LiveProperties.fixed(DelegationProperties.class, SETTINGS), stubs);
    }


    /** 그 도구의 지금 정의다. 비서가 받는 목록에 없으면 실패한다. */
    public static McpToolDefinition definition(McpToolRegistry registry, McpToolName name) {
        return registry.definitions().stream().filter(tool -> tool.name() == name).findFirst().orElseThrow();
    }


    /** 준 자리에서 지시문을 읽는 등록부다. 도구와 {@code stubs} 는 {@link #registry(Object...)} 와 같다. */
    public static McpToolRegistry registryReading(InstructionSets sets, Object... stubs) {
        return started(sets, stubbed(LiveProperties.fixed(DelegationProperties.class, SETTINGS), stubs));
    }


    /** 인터페이스로 옮긴 도구를 모두 빼고 그 옛 선언을 넣은 등록부다. */
    static McpToolRegistry registryBefore(Object moved) {
        List<Object> tools = tools(LiveProperties.fixed(DelegationProperties.class, SETTINGS));
        tools.removeIf(McpTool.class::isInstance);
        tools.add(moved);
        return registryOf(tools.toArray());
    }


    private static List<Object> tools(LiveProperties<DelegationProperties> properties) {
        return new ArrayList<>(List.of(new McpConnectorListTool(mock(ConnectorListing.class)), new McpConnectionResumeTool(null), new McpMemoryKindsTool(null, null),
            new McpMemoryForgetTool(null, null, null, null, null), new McpMemoryUndoTool(null, null, null), new McpUserProfileReadTool(null, new UserProfileReplies()), new McpUserProfileUpdateTool(null, null, null, new UserProfileReplies()), new McpAccountListTool(null), new McpAccountSaveTool(null, null, null), new McpAccountCardTool(null, null, null), new McpMemoryRemember(null, null, null, null, null), new McpMemoryReadTool(null, null, null), new McpMemorySearchTool(null, null, null, null),
            new McpKnowledgeWriteTool(null, null, null, null, null),
            new McpKnowledgeArchiveTool(null, null, null),
            new McpReportTool(null), new McpBrowserFileTool(null, null, null, null), new McpBrowserFileUploadTool(null, null, null, null, null), new McpArtifactTool(null, null), new McpTaskKnowledgeWriteTool(null, null, null, null, null, null, null, null, null, null, null, null), new McpTaskKnowledgeResultTool(null, null, null, null), new McpFollowUpProposeTool(null, null, null, new ServiceTimeProperties("Asia/Seoul")), new McpFollowUpListTool(null, null),
            new McpFollowUpDoneTool(null, null, null, null, null, null, null),
            new McpTaskListTool(null, null), new McpTaskReadTool(null, null), new McpTaskCreateTool(null, null, null, new ServiceTimeProperties("Asia/Seoul")),
            new McpTaskUpdateTool(null, null, null, null), new McpTaskStateTool(null, null, null), new McpTaskDeleteTool(null, null),
            new McpConversationSearchTool(null, new PastConversationCalls(null)), new McpConversationReadTool(null, new PastConversationCalls(null)), new McpWorkTreeListTool(null, new WorkTreeCalls()), new McpWorkTreeReadTool(null, new WorkTreeCalls()), new McpTaskSuggestionCheckTool(null, null), new McpFileSpacePut(null, null, null),
            new McpFileSpaceSearch(null, null, null), new McpFileSpaceRead(null, null, null), new McpFileSpaceSendTool(null, null, null, null), new McpTaskKnowledgeReadTool(null, null, null, null, null, null, null, null),
            new McpMediaObservationListTool(null, new MediaObservationCalls(null, null)), new McpMediaObservationRecordTool(null, null, new MediaObservationCalls(null, null)), new McpContentDraftWriteTool(null, null, new ContentDraftCalls(null, null)), new McpContentDraftReadTool(null, new ContentDraftCalls(null, null)), new McpContentDraftImageTool(null, new ContentDraftCalls(null, null)),
            new McpContentDraftPreviewTool(null, null, new ContentDraftCalls(null, null)), new McpContentDraftSaveTool(null, new ContentDraftCalls(null, null)), new McpAgentListTool(null, null), new McpAskAnswerTool(null, null),
            new McpAskTool(null, null, null),
            new McpAgentDelegateTool(null, null, null, null, null, properties), new McpAgentDelegateStepsTool(null, null, null, null, null, null, properties), new McpAgentStatusTool(null, null, null, null, null, null, properties), new McpAgentStopTool(null, null, null, null, properties)));
    }


    private static McpToolRegistry registry(LiveProperties<DelegationProperties> properties, Object... stubs) {
        return registryOf(stubbed(properties, stubs));
    }


    private static Object[] stubbed(LiveProperties<DelegationProperties> properties, Object... stubs) {
        List<Object> tools = tools(properties);
        for (Object stub : stubs) {
            tools.replaceAll(tool -> !tool.getClass().isInstance(stub) ? tool : tool instanceof McpTool<?> real ? new Stubbed<>(real, stub) : stub);
        }
        return tools.toArray();
    }


    /** 준 도구만으로 시작을 마친 등록부다. */
    public static McpToolRegistry registryOf(Object... tools) {
        return started(InstructionTestSupport.sets(), tools);
    }


    private static McpToolRegistry started(InstructionSets sets, Object... tools) {
        List<McpTool<?>> implemented = new ArrayList<>();
        var beans = new StaticListableBeanFactory();
        for (int i = 0; i < tools.length; i++) {
            if (tools[i] instanceof McpTool<?> tool) {
                implemented.add(tool);
            } else {
                beans.addBean("tool" + i, tools[i]);
            }
        }
        var registry = new McpToolRegistry(implemented, beans, sets);
        registry.afterSingletonsInstantiated();
        return registry;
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
