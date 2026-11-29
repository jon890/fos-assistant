package com.bifos.assistant.chat;

import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentColor;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.presentation.ChatController;
import com.bifos.assistant.chat.turn.presentation.ChatEventStreams;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.application.UserDisplayNameService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 대화가 가리키는 에이전트 행이 없을 때 목록과 한 줄 응답이 실패하지 않는지 본다.
 *
 * <p>목록은 그 줄의 에이전트 칸만 비우고 나머지를 돌려준다. 그 대화에 보내는 것은 없는 에이전트로 거절한다.
 */
@BackendIntegrationTest
class ConversationMissingAgentTest {

    @Autowired
    ConversationEntry conversationEntry;

    @Autowired
    ChatService chat;

    @Autowired
    ConversationAccess access;

    @Autowired
    AgentService agentService;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    AgentRepository agents;

    @Autowired
    MemoryRepository memories;

    @Autowired
    AppUserRepository users;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private MockMvc mvc;
    private CurrentUser dad;


    @BeforeEach
    void setUp() {
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
        mvc = MockMvcBuilders.standaloneSetup(new ChatController(
            chat,
            currentUser,
            new UserDisplayNameService(users),
            agentService,
            access,
            new ChatEventStreams(Duration.ofSeconds(20)),
            mock(ModelTierService.class),
            List.of(),
            mock(SourceReadSummaries.class),
            new AutoTurnNoticeStatuses(List.of()),
            mock(GeneratedImageService.class), mock(ArtifactPutFiles.class), conversationEntry, mock(NotificationService.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        when(currentUser.require()).thenReturn(dad);
    }


    private Agent agent(String code) {
        return agents.save(Agent.of(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            dad.id()));
    }


    private UUID conversationOf(Long agentId, String title) {
        return conversations
            .save(Conversation.startedBy(dad.id(), title, agentId, Instant.now()))
            .publicId();
    }


    private String sendBody(UUID conversationId) {
        return "{\"conversationId\":\"" + conversationId + "\",\"text\":\"이어 묻기\"}";
    }


    @Test
    @DisplayName("에이전트 행이 없는 대화도 목록에 오고 그 줄의 에이전트 칸만 비어 있다")
    void conversationWithoutAgentRowStaysInListWithOnlyAgentColumnEmpty() throws Exception {
        Agent kept = agent("kept");
        Agent gone = agent("gone");
        UUID keptId = conversationOf(kept.id(), "남은 대화");
        UUID orphanId = conversationOf(gone.id(), "행이 없는 대화");
        agents.deleteById(gone.id());

        mvc.perform(get("/api/v1/chat/conversations"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[?(@.id == '" + keptId + "')].agentCode")
                .value("kept"))
            .andExpect(jsonPath("$.items[?(@.id == '" + keptId + "')].agentName")
                .value("kept"))
            .andExpect(
                jsonPath("$.items[?(@.id == '" + orphanId + "')].title").value("행이 없는 대화"))
            .andExpect(jsonPath("$.items[?(@.id == '" + orphanId + "')].agentCode")
                .value(Matchers.contains((Object)null)))
            .andExpect(jsonPath("$.items[?(@.id == '" + orphanId + "')].agentName")
                .value(Matchers.contains((Object)null)));
    }


    @Test
    @DisplayName("지웠지만 정리 전인 에이전트의 대화도 에이전트 칸과 이름표 칸이 비어 있고, 남은 에이전트는 아이콘과 색을 싣는다")
    void deletedButUnpurgedAgentLeavesAgentColumnsEmpty() throws Exception {
        Agent kept = agent("kept");
        kept.changeIntroduction(AgentIntroduction.of("kept", null, "🛍️", AgentColor.ROSE));
        agents.save(kept);
        Agent deleted = agent("deleted");
        UUID keptId = conversationOf(kept.id(), "남은 대화");
        UUID deletedId = conversationOf(deleted.id(), "지운 에이전트의 대화");
        deleted.markDeleted(Instant.now());
        agents.save(deleted);

        mvc.perform(get("/api/v1/chat/conversations"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[?(@.id == '" + keptId + "')].agentIcon").value(Matchers.contains("🛍️")))
            .andExpect(jsonPath("$.items[?(@.id == '" + keptId + "')].agentColor").value(Matchers.contains("ROSE")))
            .andExpect(jsonPath("$.items[?(@.id == '" + deletedId + "')].agentCode")
                .value(Matchers.contains((Object)null)))
            .andExpect(jsonPath("$.items[?(@.id == '" + deletedId + "')].agentName")
                .value(Matchers.contains((Object)null)))
            .andExpect(jsonPath("$.items[?(@.id == '" + deletedId + "')].agentIcon")
                .value(Matchers.contains((Object)null)));
    }


    @Test
    @DisplayName("에이전트 행이 없는 대화의 이름을 바꾸면 에이전트 칸이 빈 줄을 돌려준다")
    void renamingConversationWithoutAgentRowReturnsRowWithEmptyAgentColumn() throws Exception {
        Agent gone = agent("gone");
        UUID id = conversationOf(gone.id(), "옛 이름");
        agents.deleteById(gone.id());

        mvc.perform(patch("/api/v1/chat/conversations/{id}", id)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"새 이름\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(id.toString()))
            .andExpect(jsonPath("$.title").value("새 이름"))
            .andExpect(jsonPath("$.agentCode").value(nullValue()));
    }


    @Test
    @DisplayName("에이전트 행이 없는 대화에 보내면 없는 에이전트로 거절한다")
    void sendingToConversationWithoutAgentRowIsRejectedAsMissingAgent() throws Exception {
        Agent gone = agent("gone");
        UUID id = conversationOf(gone.id(), "행이 없는 대화");
        agents.deleteById(gone.id());

        mvc.perform(post("/api/v1/chat/messages")
            .contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(id)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(ErrorCode.AGENT_NOT_FOUND.name()));
    }


    @Test
    @DisplayName("에이전트 행이 없는 대화의 메시지 목록은 읽힌다")
    void messageListOfConversationWithoutAgentRowIsReadable() throws Exception {
        Agent gone = agent("gone");
        UUID id = conversationOf(gone.id(), "행이 없는 대화");
        agents.deleteById(gone.id());

        mvc.perform(get("/api/v1/chat/conversations/{id}/messages", id))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
    }


    @Test
    @DisplayName("에이전트 번호가 없는 대화도 목록에 오고 보내면 없는 에이전트로 거절한다")
    void conversationWithoutAgentIdStaysInListAndSendIsMissingAgent() throws Exception {
        UUID id = conversationOf(null, "에이전트 없는 대화");

        mvc.perform(get("/api/v1/chat/conversations"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].id").value(id.toString()))
            .andExpect(jsonPath("$.items[0].agentCode").value(nullValue()))
            .andExpect(jsonPath("$.items[0].agentName").value(nullValue()));
        mvc.perform(post("/api/v1/chat/messages")
            .contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(id)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value(ErrorCode.AGENT_NOT_FOUND.name()));
    }
}
