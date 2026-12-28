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
        McpToolName.BROWSER_FILE_UPLOAD, McpToolName.TASK_SUGGESTION_CHECK);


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
        @McpToolMethod(name = McpToolName.FILE_SPACE_PUT, order = 240, lead = "Put an artifact or workspace file into the user file space (my files).", rules = McpToolRule.CHECK_CONVERSATION_ONLY)
        public McpToolResult filePut(McpCaller caller, FileSpacePutArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FILE_SPACE_SEARCH, order = 250, lead = "Search the user file space (my files) by words, kind, or date.", rules = McpToolRule.RETRYABLE)
        public McpToolResult fileSearch(McpCaller caller, FileSpaceSearchArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FILE_SPACE_READ, order = 260, lead = "Read the text of one file in the user file space (my files) by its link.", rules = McpToolRule.RETRYABLE)
        public McpToolResult fileRead(McpCaller caller, FileSpaceReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_READ, order = 10, lead = "Read the full body of a saved memory item by its id.",
            rules = {McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB})
        public McpToolResult memoryRead(McpCaller caller, MemoryReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_SEARCH, order = 290, lead = "Search saved memories and documents by text, or list career documents by kind.",
            rules = {McpToolRule.RETRYABLE, McpToolRule.MEMORY_JOB})
        public McpToolResult memorySearch(McpCaller caller, MemorySearchArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_REMEMBER, order = 280, lead = "Remember a lasting fact or preference about the user as a memory.",
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB, McpToolRule.REPORTS_SAVE})
        public McpToolResult memoryRemember(McpCaller caller, MemoryRememberArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_SET_KINDS, order = 300, lead = "Set the career document kinds of a saved memory without changing its text.",
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.REPORTS_SAVE})
        public McpToolResult memorySetKinds(McpCaller caller, MemorySetKindsArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.MEMORY_FORGET, order = 420, lead = "Forget (delete) a memory the user explicitly asked to remove.",
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.NOT_IN_CHECK})
        public McpToolResult memoryForget(McpCaller caller, MemoryForgetArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONNECTOR_LIST, order = 270, lead = "List plugins and their connection status when the user wants to connect one.",
            rules = McpToolRule.RETRYABLE)
        public McpToolResult connectorList(McpCaller caller) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_REPORT, order = 100, lead = "Report whether delegated work achieved its goal, the summary and changed fields.")
        public McpToolResult agentReport(McpCaller caller, ReportArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.ARTIFACT_WRITE, order = 20, lead = "Write an HTML, CSS, or image file as a conversation artifact.")
        public McpToolResult artifactWrite(McpCaller caller, ArtifactWriteArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.KNOWLEDGE_WRITE, order = 580, lead = "Write, update, or merge a personal document of the user in a chosen memory area.",
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB, McpToolRule.REPORTS_SAVE})
        public McpToolResult knowledgeWrite(McpCaller caller, KnowledgeWriteArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.KNOWLEDGE_ARCHIVE, order = 590, lead = "Archive a knowledge document or memory so it can be restored later.",
            rules = {McpToolRule.WRITES_MEMORY, McpToolRule.MEMORY_JOB})
        public McpToolResult knowledgeArchive(McpCaller caller, KnowledgeArchiveArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.USER_PROFILE_READ, order = 430, lead = "Read the user profile fields such as name, tone, place, and birthdays.", rules = McpToolRule.RETRYABLE)
        public McpToolResult userProfileRead(McpCaller caller) {
            return null;
        }


        @McpToolMethod(name = McpToolName.USER_PROFILE_UPDATE, order = 440, lead = "Update user profile fields when the user states a change about themselves.", rules = McpToolRule.WRITES_MEMORY)
        public McpToolResult userProfileUpdate(McpCaller caller, UserProfileUpdateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.WORK_TREE_LIST, order = 380, lead = "List or search work items on the user work tree board.", rules = McpToolRule.RETRYABLE)
        public McpToolResult workTreeList(McpCaller caller, WorkTreeListArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.WORK_TREE_READ, order = 390, lead = "Read one work tree item with its steps, results, and linked notes.", rules = McpToolRule.RETRYABLE)
        public McpToolResult workTreeRead(McpCaller caller, WorkTreeReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.LIST_MEDIA_OBSERVATIONS, order = 120, lead = "List the photo observations recorded in this conversation.", rules = McpToolRule.RETRYABLE)
        public McpToolResult listMediaObservations(McpCaller caller, MediaObservationListArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.RECORD_MEDIA_OBSERVATION, order = 130, lead = "Record what you observed in an attached photo.", rules = McpToolRule.RETRYABLE)
        public McpToolResult recordMediaObservation(McpCaller caller, MediaObservationRecordArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONNECTION_RESUME, order = 272, lead = "설명과 요지는 DB 가 갖는다",
            rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY})
        public McpToolResult connectionResume(McpCaller caller, ConnectionResumeArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONVERSATION_SEARCH, order = 400, lead = "Search the user's own past conversations by words or dates.",
            rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK})
        public McpToolResult conversationSearch(McpCaller caller, ConversationSearchArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONVERSATION_READ, order = 410, lead = "Read one past message with the lines around it.",
            rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK})
        public McpToolResult conversationRead(McpCaller caller, ConversationReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_WRITE, order = 140, lead = "Write or revise the content draft of this conversation.")
        public McpToolResult contentDraftWrite(McpCaller caller, ContentDraftWriteArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_IMAGE, order = 160, lead = "Turn an image made in this conversation into a draft photo.")
        public McpToolResult contentDraftImage(McpCaller caller, ContentDraftImageArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_READ, order = 150, lead = "Read the content draft of this conversation, optionally at a revision.", rules = McpToolRule.RETRYABLE)
        public McpToolResult contentDraftRead(McpCaller caller, ContentDraftReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_PREVIEW, order = 170, lead = "Compile a draft revision into a fixed preview for saving to a connected service.")
        public McpToolResult contentDraftPreview(McpCaller caller, ContentDraftPreviewArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.CONTENT_DRAFT_SAVE, order = 180, lead = "Start saving a draft preview to the connected service as a draft.",
            rules = {McpToolRule.RETRYABLE, McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY})
        public McpToolResult contentDraftSave(McpCaller caller, ContentDraftSaveArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_KNOWLEDGE_WRITE, order = 610, lead = "Write a personal task tip or propose a change to shared task knowledge.", rules = McpToolRule.WRITES_MEMORY)
        public McpToolResult taskKnowledgeWrite(McpCaller caller, TaskKnowledgeWriteArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_KNOWLEDGE_RESULT, order = 620, lead = "Record whether the task knowledge you followed actually worked.", rules = McpToolRule.WRITES_MEMORY)
        public McpToolResult taskKnowledgeResult(McpCaller caller, TaskKnowledgeResultArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_KNOWLEDGE_READ, order = 600, lead = "Read site or topic task knowledge before starting work on a website.", rules = McpToolRule.RETRYABLE)
        public McpToolResult taskKnowledgeRead(McpCaller caller, TaskKnowledgeReadArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.BROWSER_FILE_SAVE, order = 575, lead = "Give the user the file just downloaded or printed in the browser.", rules = McpToolRule.NOT_IN_CHECK)
        public McpToolResult browserFileSave(McpCaller caller, BrowserFileSaveArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FOLLOW_UP_PROPOSE, order = 115, lead = "Record a requested follow-up or propose an inferred follow-up.")
        public McpToolResult followUpPropose(McpCaller caller, FollowUpProposeArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FOLLOW_UP_LIST, order = 360, lead = "List the follow-ups currently tracked for the user.", rules = McpToolRule.RETRYABLE)
        public McpToolResult followUpList(McpCaller caller) {
            return null;
        }


        @McpToolMethod(name = McpToolName.FOLLOW_UP_DONE, order = 370, lead = "Mark follow-up done/started (user_said: user's own 'done'/'finish', not pasted).")
        public McpToolResult followUpDone(McpCaller caller, FollowUpDoneArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_LIST, order = 310, lead = "List the scheduled tasks of the user.", rules = McpToolRule.RETRYABLE)
        public McpToolResult taskList(McpCaller caller) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_READ, order = 311, lead = "Read one scheduled task of the user with its full instruction.", rules = McpToolRule.RETRYABLE)
        public McpToolResult taskRead(McpCaller caller, TaskRefArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_CREATE, order = 312, lead = "Create a scheduled task that runs once or on a cron schedule.", rules = McpToolRule.OPENS_NEW_RUN)
        public McpToolResult taskCreate(McpCaller caller, TaskCreateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_UPDATE, order = 313, lead = "Update the title, instruction, schedule, or notify setting of a scheduled task.", rules = McpToolRule.OPENS_NEW_RUN)
        public McpToolResult taskUpdate(McpCaller caller, TaskUpdateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_SET_STATE, order = 314, lead = "Pause or resume a scheduled task by setting its state.", rules = {McpToolRule.RETRYABLE, McpToolRule.OPENS_NEW_RUN})
        public McpToolResult taskSetState(McpCaller caller, TaskStateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.TASK_DELETE, order = 315, lead = "Delete a scheduled task the user asked to remove.", rules = {McpToolRule.NOT_IN_CHECK, McpToolRule.ATTENDED_ONLY})
        public McpToolResult taskDelete(McpCaller caller, TaskRefArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_LIST, order = 30, lead = "List agents the user can delegate work to, with their connectors and skills.", rules = McpToolRule.RETRYABLE)
        public McpToolResult agentList(McpCaller caller, AgentListArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_STATUS, order = 33, lead = "Check the status of delegated work and its agent executions.", rules = McpToolRule.RETRYABLE)
        public McpToolResult agentStatus(McpCaller caller, AgentStatusArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_STOP, order = 34, lead = "Stop delegated agent work, a subtask, or a single execution.", rules = McpToolRule.RETRYABLE)
        public McpToolResult agentStop(McpCaller caller, AgentStopArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_ASK_ANSWER, order = 111, lead = "Pass the user chat answer to a question a delegated agent is waiting on.")
        public McpToolResult agentAskAnswer(McpCaller caller, AgentAskAnswerArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_DELEGATE, order = 31, lead = "Delegate one task per unrelated result to another agent.")
        public McpToolResult agentDelegate(McpCaller caller, AgentDelegateArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.AGENT_DELEGATE_STEPS, order = 32, lead = "Delegate one user task split into steps to other agents at once.")
        public McpToolResult agentDelegateSteps(McpCaller caller, AgentDelegateStepsArguments arguments) {
            return null;
        }


        @McpToolMethod(name = McpToolName.ASK_USER, order = 110, lead = "Ask the user with a question card while doing delegated work.", rules = McpToolRule.ASKS_USER)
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
                    ? ToolVariant.builder().instructions(List.of(tool.wire(), "agent_stop_plan")).build()
                    : ToolVariant.builder().schema(AgentStopArguments.SCHEMA_WITHOUT_PLAN).build();
                case AGENT_DELEGATE, AGENT_DELEGATE_STEPS -> delegateVariant(tool, current);
                default -> ToolVariant.FIXED;
            };
        }


        private static ToolVariant delegateVariant(McpToolName tool, DelegationProperties current) {
            long waitSeconds = current.delegateWaitMax().toSeconds();
            boolean waits = waitSeconds > 0;
            boolean plan = current.planPreview();
            var variant = ToolVariant.builder().fills(ToolVariant.fill("waitSeconds", waitSeconds));
            if (tool == McpToolName.AGENT_DELEGATE) {
                return variant.instructions(files(waits ? "agent_delegate_wait_lead" : "agent_delegate_nowait_lead", tool.wire(), "agent_delegate_choice",
                    waits ? "agent_delegate_wait_end" : "agent_delegate_nowait_end", plan ? "agent_delegate_plan" : "")).build();
            }
            return variant.instructions(files(tool.wire(), "agent_delegate_choice", waits ? "agent_delegate_steps_wait" : "agent_delegate_steps_nowait", plan ? "agent_delegate_steps_plan" : ""))
                .lead(plan ? "Delegate a task split into steps, shown on a work card and started right away." : null).schema(plan ? AgentDelegateStepsArguments.SCHEMA_WITH_PLAN : null).build();
        }


        private static List<String> files(String... names) {
            return Stream.of(names).filter(name -> !name.isEmpty()).toList();
        }
    }
}
