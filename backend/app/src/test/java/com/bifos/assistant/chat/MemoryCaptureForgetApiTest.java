package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.ChatResponseContract;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.presentation.MemoryCaptureController;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 기억 기록 API 가 지우기 기록을 「지웠어요」 줄로 내고, 다음 메시지 전에만 되돌리며, 다음 메시지가 지우기를 확정하는지 HTTP 경계에서 본다
 * (docs/features/memory/memory-capture-rules/spec.md 의 REQ4). 저장한 기록에는 고칠 때 돌려보낼 버전 번호가 있는지도 본다.
 */
@BackendIntegrationTest
class MemoryCaptureForgetApiTest {
    private static final long GROUP = 4472L;

    @Autowired
    MemoryCaptureController captureController;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository memoryRepository;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    ChatService chat;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    private MockMvc mvc;
    private CurrentUser dad;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        clean();
        ((StubHermesRunsClient)hermes).reset();
        mvc = MockMvcBuilders.standaloneSetup(captureController).setControllerAdvice(new GlobalExceptionHandler()).alwaysExpect(ChatResponseContract.matches()).build();
        String code = "forget-api-" + UUID.randomUUID().toString().substring(0, 8);
        AppUser dadRow = users.save(AppUser.of(code + "-dad@example.com", "아빠", GROUP, UserRole.MEMBER));
        dad = current(dadRow);
        Agent agent = primaries.make(dadRow, agents.save(Agent.of(code, code, code, "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dadRow.id())));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "지우기 기록", agent.id(), Instant.now()));
        run = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .profileName(code)
            .hermesSessionId("forget-api-session")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
        messages.save(ChatMessage.fromAssistant(conversation.id(), "지웠어요", run.id(), Instant.now()));
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        clean();
    }


    private Memory forgotten(String title, String content) {
        Memory memory = memories.create(dad, MemoryScope.USER, title, content, false);
        forgetting.forget(dad, MemoryAccess.owner(), memory.id(), null, run.id(), conversation.id(), false);
        return memory;
    }


    private String listPath() {
        return "/api/v1/chat/conversations/" + conversation.publicId() + "/memory-captures";
    }


    @Test
    @DisplayName("기억한 기록은 기억의 지금 버전 번호를 싣고, 기억을 고치면 새 본문과 오른 번호를 싣는다")
    void listsCurrentRevision() throws Exception {
        signIn(dad);
        Memory memory = memories.create(dad, MemoryScope.USER, "좋아하는 과일", "사과를 좋아한다", false);
        captures.save(MemoryCapture.of(
            memory.id(), dad.id(), conversation.id(), run.id(), MemoryCaptureKind.CREATED, memory.revision(), null, false));

        mvc.perform(get(listPath()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].content").value("사과를 좋아한다"))
            .andExpect(jsonPath("$[0].revision").value(1));

        memories.update(dad, memory.id(), "배를 좋아한다", false, 1);

        mvc.perform(get(listPath()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].content").value("배를 좋아한다"))
            .andExpect(jsonPath("$[0].revision").value(2));
    }


    @Test
    @DisplayName("지운 뒤 기록 API 는 본문 없는 지웠어요 줄과 되돌리기를 내고, 되돌리기를 두 번 눌러도 한 번만 되돌린다")
    void listsAndUndoesForget() throws Exception {
        signIn(dad);
        Memory memory = forgotten("회사 이야기", "아빠는 4471 회사에 다닌다");

        mvc.perform(get(listPath()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].kind").value("FORGOTTEN"))
            .andExpect(jsonPath("$[0].status").value("FORGOTTEN"))
            .andExpect(jsonPath("$[0].title").value("회사 이야기"))
            .andExpect(jsonPath("$[0].content").value(""))
            .andExpect(jsonPath("$[0].undoable").value(true));
        MemoryCapture capture = captures.findAll().getFirst();

        mvc.perform(post("/api/v1/memory-captures/" + capture.id() + "/undo"))
            .andExpect(status().isOk()).andExpect(matchesContract("memory"));
        int revision = memoryRepository.findById(memory.id()).orElseThrow().revision();
        mvc.perform(post("/api/v1/memory-captures/" + capture.id() + "/undo")).andExpect(status().isOk());

        Memory restored = memoryRepository.findById(memory.id()).orElseThrow();
        assertThat(restored.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(restored.revision()).isEqualTo(revision);
        mvc.perform(get(listPath())).andExpect(jsonPath("$.length()").value(0));
    }


    @Test
    @DisplayName("같은 대화에 다음 메시지를 보내면 지우기가 확정되어 되돌리기가 409 이고, 지웠어요 줄은 제목과 버전 번호 없이 남는다")
    void nextMessageSettles() throws Exception {
        signIn(dad);
        Memory memory = forgotten("회사 이야기", "아빠는 4471 회사에 다닌다");
        MemoryCapture capture = captures.findAll().getFirst();
        ((StubHermesRunsClient)hermes).willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "x", null, TokenUsage.empty()));

        chat.send(dad, conversation.id(), "고마워", null);

        assertThat(memoryRepository.findById(memory.id())).isEmpty();
        mvc.perform(post("/api/v1/memory-captures/" + capture.id() + "/undo"))
            .andExpect(status().isConflict()).andExpect(matchesContract("memory"));
        mvc.perform(get(listPath()))
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].kind").value("FORGOTTEN"))
            .andExpect(jsonPath("$[0].status").value("FORGOTTEN"))
            .andExpect(jsonPath("$[0].title").value(""))
            .andExpect(jsonPath("$[0].revision").value(nullValue()))
            .andExpect(jsonPath("$[0].undoable").value(false));
    }


    private static void signIn(CurrentUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    private void clean() {
        jdbc.update("DELETE FROM connector_action WHERE dedupe_key LIKE 'forget-api-%'");
        captures.deleteAll();
        jdbc.update("DELETE FROM memory_revision");
        memoryRepository.deleteAll();
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = '지우기 기록')");
        jdbc.update("DELETE FROM agent_execution WHERE profile_name LIKE 'forget-api-%'");
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }
}
