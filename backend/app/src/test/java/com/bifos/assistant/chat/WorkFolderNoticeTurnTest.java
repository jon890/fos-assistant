package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.WorkFolderNotice;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 대화 turn 의 실행 입력에 "작업 폴더" 단락이 붙는 조건을 확인한다(file-space-read 스펙 REQ8, DECISION19, 설계의 「"작업 폴더" 단락」).
 *
 * <p>요청자 혼자 쓰는 에이전트만 받는다. 파일이나 셸 도구가 켜졌으면 찾아 읽으라는 단락, 둘 다 꺼졌으면 읽을 수 없다고 답하라는 단락이다. 켜진 도구를
 * 읽지 못한 turn 과 그룹 공개 에이전트는 받지 않는다. 가짜 Hermes 는 실행 공간과 파일 도구를 돌리지 못해, 파일을 실제로 읽는지는 품질 묶음이 본다.
 */
@BackendIntegrationTest
class WorkFolderNoticeTurnTest {

    private static final String QUESTION = "작업 폴더에 만든 메모 읽어 줘";

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ChatAttachmentRepository attachmentRows;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    MemoryRepository memories;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void reset() {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        attachmentRows.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("파일 도구가 켜진 혼자 쓰는 에이전트에게 요청받은 작업 폴더 파일을 직접 쓰고 읽으라고 안내한다")
    void personalAgentWithFileToolGetsReadableNotice() {
        CurrentUser dad = member("folder-dad@example.com", "folder-dad", AgentVisibility.PRIVATE);
        when(toolsets.readEnabled(any(), any())).thenReturn(List.of("fos-assistant", "file"));

        String input = sentInput(dad, "folder-dad");

        assertThat(input).contains(WorkFolderNotice.READABLE).doesNotContain(WorkFolderNotice.UNREADABLE)
            .contains("\"작업 폴더\" 와 \"에이전트 작업 폴더\" 는 실행 공간의 /workspace/", "file_space_read",
                "작업 폴더에 파일을 만들어 달라고 하면 /workspace/ 아래에 파일 도구(없으면 셸)로 직접 쓴다",
                "대화에 붙여 받을 결과물을 요청했을 때만");
        assertThat(input.indexOf("[작업 폴더]")).isGreaterThan(input.indexOf("[스킬 관리]")).isLessThan(input.indexOf(QUESTION));
    }


    @Test
    @DisplayName("셸만 켜진 혼자 쓰는 에이전트도 셸로 읽으라는 같은 단락을 받는다")
    void personalAgentWithTerminalOnlyGetsReadableNotice() {
        CurrentUser dad = member("shell-dad@example.com", "shell-dad", AgentVisibility.PRIVATE);
        when(toolsets.readEnabled(any(), any())).thenReturn(List.of("fos-assistant", "terminal"));

        assertThat(sentInput(dad, "shell-dad")).contains(WorkFolderNotice.READABLE);
    }


    @Test
    @DisplayName("파일과 셸 도구가 모두 꺼진 혼자 쓰는 에이전트는 읽을 수 없다고 답하라는 단락을 받는다")
    void personalAgentWithoutFileToolsGetsUnreadableNotice() {
        CurrentUser dad = member("plain-folder-dad@example.com", "plain-folder-dad", AgentVisibility.PRIVATE);
        when(toolsets.readEnabled(any(), any())).thenReturn(List.of("fos-assistant", "web"));

        assertThat(sentInput(dad, "plain-folder-dad")).contains(WorkFolderNotice.UNREADABLE).doesNotContain(WorkFolderNotice.READABLE);
    }


    @Test
    @DisplayName("켜진 도구를 읽지 못한 turn 은 작업 폴더 단락을 받지 않는다")
    void unreadableToolsetsGetNoNotice() {
        CurrentUser dad = member("down-folder-dad@example.com", "down-folder-dad", AgentVisibility.PRIVATE);
        when(toolsets.readEnabled(any(), any())).thenThrow(new IllegalStateException("listener down"));

        assertThat(sentInput(dad, "down-folder-dad")).doesNotContain("[작업 폴더]");
    }


    @Test
    @DisplayName("그룹 공개 에이전트는 파일 도구가 켜져도 작업 폴더 단락을 받지 않는다")
    void groupAgentGetsNoNotice() {
        CurrentUser dad = member("group-folder-dad@example.com", "group-folder-dad", AgentVisibility.GROUP);
        when(toolsets.readEnabled(any(), any())).thenReturn(List.of("fos-assistant", "file", "terminal"));

        assertThat(sentInput(dad, "group-folder-dad")).doesNotContain("[작업 폴더]");
    }


    private String sentInput(CurrentUser user, String profile) {
        stub().willReturnInOrder(reply());
        chat.send(user, null, QUESTION, profile);
        assertThat(stub().received()).hasSize(1);
        return stub().received().getFirst().input();
    }


    private static HermesRunResult reply() {
        return HermesRunResult.of("run-1", "session", "completed", "읽었어요.", "model", "provider", TokenUsage.empty());
    }


    private CurrentUser member(String email, String profileName, AgentVisibility visibility) {
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        primaries.make(user, agents.save(Agent.of(
            profileName,
            profileName,
            profileName,
            "http://agent-runtime.test/p/" + profileName,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            visibility,
            user.id())));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }
}
