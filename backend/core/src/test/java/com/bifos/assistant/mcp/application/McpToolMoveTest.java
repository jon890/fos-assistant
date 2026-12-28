package com.bifos.assistant.mcp.application;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.VariableTools;
import com.bifos.assistant.mcp.tool.ask.application.dto.AskUserArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskCreateArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskRefArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskStateArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskUpdateArguments;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.McpToolBean;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentAskAnswerArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateStepsArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentListArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStatusArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStopArguments;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpacePutArguments;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceReadArguments;
import com.bifos.assistant.mcp.tool.file.application.dto.FileSpaceSearchArguments;
import com.bifos.assistant.mcp.tool.artifact.application.dto.ArtifactWriteArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryForgetArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryReadArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemoryRememberArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemorySearchArguments;
import com.bifos.assistant.mcp.tool.memory.application.dto.MemorySetKindsArguments;
import com.bifos.assistant.mcp.tool.report.application.dto.ReportArguments;
import com.bifos.assistant.mcp.tool.knowledge.application.dto.KnowledgeArchiveArguments;
import com.bifos.assistant.mcp.tool.knowledge.application.dto.KnowledgeWriteArguments;
import com.bifos.assistant.mcp.tool.userprofile.application.dto.UserProfileUpdateArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeListArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReadArguments;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeArguments;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationReadArguments;
import com.bifos.assistant.mcp.tool.conversation.application.dto.ConversationSearchArguments;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationListArguments;
import com.bifos.assistant.mcp.tool.mediaobservation.application.dto.MediaObservationRecordArguments;
import com.bifos.assistant.mcp.tool.browserfile.application.dto.BrowserFileSaveArguments;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftImageArguments;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftPreviewArguments;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftReadArguments;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftSaveArguments;
import com.bifos.assistant.mcp.tool.contentdraft.application.dto.ContentDraftWriteArguments;
import com.bifos.assistant.mcp.tool.taskknowledge.application.dto.TaskKnowledgeReadArguments;
import com.bifos.assistant.mcp.tool.taskknowledge.application.dto.TaskKnowledgeResultArguments;
import com.bifos.assistant.mcp.tool.taskknowledge.application.dto.TaskKnowledgeWriteArguments;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpDoneArguments;
import com.bifos.assistant.mcp.tool.followup.application.dto.FollowUpProposeArguments;
import com.bifos.assistant.mcp.tool.task.application.dto.TaskToolInput;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 도구를 {@code McpTool} 인터페이스로 옮겨도 비서가 받는 목록이 글자까지 같은지 본다.
 *
 * <p>도구를 옮길 때 지운 {@code @McpToolMethod} 줄을 {@link Before} 로 가져온다. 설명과 스키마의 원본은 두 방식이 함께 쓰므로 도구의 글을 고치는 PR 은 이 파일을
 * 고치지 않는다. 모두 옮기면 옛 방식과 함께 지운다.
 */
class McpToolMoveTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 처음부터 {@code McpTool} 로 만들어 옛 선언이 없는 도구다. */
    private static final Set<McpToolName> BORN_NEW = Set.of(McpToolName.ACCOUNT_LIST, McpToolName.ACCOUNT_SAVE, McpToolName.ACCOUNT_CARD,
        McpToolName.MEMORY_UNDO, McpToolName.BROWSER_FILE_UPLOAD, McpToolName.TASK_SUGGESTION_CHECK, McpToolName.FILE_SPACE_SEND,
        McpToolName.BROWSER_SECRET_FILL);


    @Test
    @DisplayName("옮긴 도구의 이름, 순서, 설명, 입력 스키마, 부를 수 있는 조건이 옮기기 전과 같다")
    void keepsDefinitions() {
        List<McpToolDefinition> before = TestToolCatalogs.registryBefore(new Before()).definitions();
        List<McpToolDefinition> after = TestToolCatalogs.registry().definitions().stream().filter(tool -> !BORN_NEW.contains(tool.name())).toList();

        assertThat(after.stream().map(McpToolMoveTest::shown).toList()).as("옮긴 도구의 옛 선언을 Before 에 그대로 두었는지도 본다")
            .containsExactlyElementsOf(before.stream().map(McpToolMoveTest::shown).toList());
        assertThat(after.stream().map(McpToolDefinition::rules).toList()).containsExactlyElementsOf(before.stream().map(McpToolDefinition::rules).toList());
    }


    private static String shown(McpToolDefinition tool) {
        return String.join("\n", tool.name().wire(), String.valueOf(tool.order()), tool.description(), JSON.writeValueAsString(tool.inputSchema()));
    }


    /** 옮긴 도구의 옛 선언이다. 부르지 않는다. */
    @McpToolBean
    public static class Before implements VariableTools {
        @McpToolMethod(name = McpToolName.FILE_SPACE_PUT, order = 240, rules = McpToolRule.CHECK_CONVERSATION_ONLY)
        public McpToolResult filePut(McpCaller caller, FileSpacePutArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FILE_SPACE_SEARCH, order = 250, rules = McpToolRule.RETRYABLE)
        public McpToolResult fileSearch(McpCaller caller, FileSpaceSearchArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FILE_SPACE_READ, order = 260, rules = McpToolRule.RETRYABLE)
        public McpToolResult fileRead(McpCaller caller, FileSpaceReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_READ, order = 10,
            rules = {McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB})
        public McpToolResult memoryRead(McpCaller caller, MemoryReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_SEARCH, order = 290,
            rules = {McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB})
        public McpToolResult memorySearch(McpCaller caller, MemorySearchArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_REMEMBER, order = 280,
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB, McpToolRule.REPORTS_SAVE})
        public McpToolResult memoryRemember(McpCaller caller, MemoryRememberArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_SET_KINDS, order = 300,
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.REPORTS_SAVE})
        public McpToolResult memorySetKinds(McpCaller caller, MemorySetKindsArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_FORGET, order = 420,
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.NOT_IN_CHECK})
        public McpToolResult memoryForget(McpCaller caller, MemoryForgetArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONNECTOR_LIST, order = 270,
            rules = McpToolRule.RETRYABLE)
        public McpToolResult connectorList(McpCaller caller) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_REPORT, order = 100)
        public McpToolResult agentReport(McpCaller caller, ReportArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.ARTIFACT_WRITE, order = 20)
        public McpToolResult artifactWrite(McpCaller caller, ArtifactWriteArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.KNOWLEDGE_WRITE, order = 580,
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB, McpToolRule.REPORTS_SAVE})
        public McpToolResult knowledgeWrite(McpCaller caller, KnowledgeWriteArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.KNOWLEDGE_ARCHIVE, order = 590,
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB})
        public McpToolResult knowledgeArchive(McpCaller caller, KnowledgeArchiveArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.USER_PROFILE_READ, order = 430, rules = McpToolRule.RETRYABLE)
        public McpToolResult userProfileRead(McpCaller caller) {
            return null;
        }


        @McpToolMethod(name = McpToolName.USER_PROFILE_UPDATE, order = 440, rules = McpToolRule.WRITES_MEMORY)
        public McpToolResult userProfileUpdate(McpCaller caller, UserProfileUpdateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.WORK_TREE_LIST, order = 380, rules = McpToolRule.RETRYABLE)
        public McpToolResult workTreeList(McpCaller caller, WorkTreeListArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.WORK_TREE_READ, order = 390, rules = McpToolRule.RETRYABLE)
        public McpToolResult workTreeRead(McpCaller caller, WorkTreeReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.LIST_MEDIA_OBSERVATIONS, order = 120, rules = McpToolRule.RETRYABLE)
        public McpToolResult listMediaObservations(McpCaller caller, MediaObservationListArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.RECORD_MEDIA_OBSERVATION, order = 130, rules = McpToolRule.RETRYABLE)
        public McpToolResult recordMediaObservation(McpCaller caller, MediaObservationRecordArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONNECTION_RESUME, order = 272,
            rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY})
        public McpToolResult connectionResume(McpCaller caller, ConnectionResumeArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONVERSATION_SEARCH, order = 400,
            rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK})
        public McpToolResult conversationSearch(McpCaller caller, ConversationSearchArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONVERSATION_READ, order = 410,
            rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK})
        public McpToolResult conversationRead(McpCaller caller, ConversationReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_WRITE, order = 140)
        public McpToolResult contentDraftWrite(McpCaller caller, ContentDraftWriteArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_IMAGE, order = 160)
        public McpToolResult contentDraftImage(McpCaller caller, ContentDraftImageArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_READ, order = 150, rules = McpToolRule.RETRYABLE)
        public McpToolResult contentDraftRead(McpCaller caller, ContentDraftReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_PREVIEW, order = 170)
        public McpToolResult contentDraftPreview(McpCaller caller, ContentDraftPreviewArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_SAVE, order = 180,
            rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY})
        public McpToolResult contentDraftSave(McpCaller caller, ContentDraftSaveArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_KNOWLEDGE_WRITE, order = 610, rules = McpToolRule.WRITES_MEMORY)
        public McpToolResult taskKnowledgeWrite(McpCaller caller, TaskKnowledgeWriteArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_KNOWLEDGE_RESULT, order = 620, rules = McpToolRule.WRITES_MEMORY)
        public McpToolResult taskKnowledgeResult(McpCaller caller, TaskKnowledgeResultArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_KNOWLEDGE_READ, order = 600, rules = McpToolRule.RETRYABLE)
        public McpToolResult taskKnowledgeRead(McpCaller caller, TaskKnowledgeReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.BROWSER_FILE_SAVE, order = 575, rules = McpToolRule.NOT_IN_CHECK)
        public McpToolResult browserFileSave(McpCaller caller, BrowserFileSaveArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FOLLOW_UP_PROPOSE, order = 115)
        public McpToolResult followUpPropose(McpCaller caller, FollowUpProposeArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FOLLOW_UP_LIST, order = 360, rules = McpToolRule.RETRYABLE)
        public McpToolResult followUpList(McpCaller caller) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FOLLOW_UP_DONE, order = 370)
        public McpToolResult followUpDone(McpCaller caller, FollowUpDoneArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_LIST, order = 310, rules = McpToolRule.RETRYABLE)
        public McpToolResult taskList(McpCaller caller) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_READ, order = 311, rules = McpToolRule.RETRYABLE)
        public McpToolResult taskRead(McpCaller caller, TaskRefArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_CREATE, order = 312, rules = McpToolRule.OPENS_NEW_RUN)
        public McpToolResult taskCreate(McpCaller caller, TaskCreateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_UPDATE, order = 313, rules = McpToolRule.OPENS_NEW_RUN)
        public McpToolResult taskUpdate(McpCaller caller, TaskUpdateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_SET_STATE, order = 314, rules = {McpToolRule.RETRYABLE, McpToolRule.OPENS_NEW_RUN})
        public McpToolResult taskSetState(McpCaller caller, TaskStateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_DELETE, order = 315, rules = {McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY})
        public McpToolResult taskDelete(McpCaller caller, TaskRefArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_LIST, order = 30, rules = McpToolRule.RETRYABLE)
        public McpToolResult agentList(McpCaller caller, AgentListArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_STATUS, order = 33, rules = McpToolRule.RETRYABLE)
        public McpToolResult agentStatus(McpCaller caller, AgentStatusArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_STOP, order = 34, rules = McpToolRule.RETRYABLE)
        public McpToolResult agentStop(McpCaller caller, AgentStopArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_ASK_ANSWER, order = 111)
        public McpToolResult agentAskAnswer(McpCaller caller, AgentAskAnswerArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_DELEGATE, order = 31)
        public McpToolResult agentDelegate(McpCaller caller, AgentDelegateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_DELEGATE_STEPS, order = 32)
        public McpToolResult agentDelegateSteps(McpCaller caller, AgentDelegateStepsArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.ASK_USER, order = 110, rules = McpToolRule.ASKS_USER)
        public McpToolResult askUser(McpCaller caller, AskUserArguments arguments) {
            return null;
        }


        /** 설명을 여러 파일로 잇거나 설정에 따라 달라지는 도구의 옛 정의다. 설정은 {@link TestToolCatalogs#SETTINGS} 다. */
        @Override
        public ToolVariant variantOf(McpToolName tool) {
            DelegationProperties current = TestToolCatalogs.SETTINGS;
            return switch (tool) {
                case TASK_CREATE -> ToolVariant.builder().shared(List.of(new ToolVariant.Shared("write-rules", InstructionCatalog.TASK_WRITE_RULES)))
                    .fills(List.of(new ToolVariant.Fill("service-time", "Asia/Seoul"), new ToolVariant.Fill("start-text-max", String.valueOf(TaskToolInput.START_TEXT_MAX)))).build();
                case TASK_UPDATE -> ToolVariant.builder().shared(List.of(new ToolVariant.Shared("write-rules", InstructionCatalog.TASK_WRITE_RULES)))
                    .fills(ToolVariant.fill("start-text-max", TaskToolInput.START_TEXT_MAX)).build();
                case ASK_USER -> ToolVariant.builder().fills(List.of(new ToolVariant.Fill("titleRange", "1~40"), new ToolVariant.Fill("contentRange", "1~2000"),
                    new ToolVariant.Fill("questionsRange", "1~4"), new ToolVariant.Fill("optionsRange", "1~6"))).build();
                case AGENT_STATUS -> ToolVariant.builder().fills(ToolVariant.fill("statusWaitMax", current.statusWaitMax().toSeconds())).build();
                case AGENT_STOP -> current.planPreview()
                    ? ToolVariant.builder().parts(List.of("rules", "plan")).build()
                    : ToolVariant.builder().parts(List.of("rules")).schema(AgentStopArguments.SCHEMA_WITHOUT_PLAN).build();
                case AGENT_DELEGATE, AGENT_DELEGATE_STEPS -> delegateVariant(tool, current);
                default -> ToolVariant.FIXED;
            };
        }


        private static ToolVariant delegateVariant(McpToolName tool, DelegationProperties current) {
            long waitSeconds = current.delegateWaitMax().toSeconds();
            boolean waits = waitSeconds > 0;
            boolean plan = current.planPreview();
            var variant = ToolVariant.builder().fills(ToolVariant.fill("waitSeconds", waitSeconds))
                .shared(List.of(new ToolVariant.Shared("tier-rules", InstructionCatalog.DELEGATION_TIER_RULES)));
            if (tool == McpToolName.AGENT_DELEGATE) {
                return variant.parts(parts(waits ? "wait" : "nowait", "rules", waits ? "wait.end" : "nowait.end", plan ? "plan" : "")).build();
            }
            return variant.parts(parts("rules", waits ? "wait.end" : "nowait.end", plan ? "plan" : ""))
                .leadPart(plan ? "plan.lead" : null).schema(plan ? AgentDelegateStepsArguments.SCHEMA_WITH_PLAN : null).build();
        }


        private static List<String> parts(String... names) {
            return Stream.of(names).filter(name -> !name.isEmpty()).toList();
        }
    }
}
