package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.ChatResponseContract;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import com.bifos.assistant.admin.memory.presentation.MemoryForgetAdminController;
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
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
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
import java.sql.Timestamp;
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
 * 기억 기록 API 가 지우기 기록을 「지웠어요」 줄로 내고, 다음 메시지 전에만 되돌리며, 다음 메시지와 관리자 확정이 지우기를 확정하는지 HTTP 경계에서 본다
 * (docs/features/memory/memory-capture-rules/spec.md 의 REQ4).
 */
@BackendIntegrationTest
class MemoryCaptureForgetApiTest {
    private static final long GROUP = 4472L;

    @Autowired
    MemoryCaptureController captureController;

    @Autowired
    MemoryForgetAdminController adminController;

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
    private CurrentUser admin;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        clean();
        ((StubHermesRunsClient)hermes).reset();
        mvc = MockMvcBuilders.standaloneSetup(captureController, adminController).setControllerAdvice(new GlobalExceptionHandler()).alwaysExpect(ChatResponseContract.matches()).build();
        String code = "forget-api-" + UUID.randomUUID().toString().substring(0, 8);
        AppUser dadRow = users.save(AppUser.of(code + "-dad@example.com", "아빠", GROUP, UserRole.MEMBER));
        AppUser adminRow = users.save(AppUser.of(code + "-admin@example.com", "관리자", GROUP, UserRole.ADMIN));
        dad = current(dadRow);
        admin = current(adminRow);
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
    @DisplayName("같은 대화에 다음 메시지를 보내면 지우기가 확정되어 되돌리기가 409 이고, 지웠어요 줄은 제목 없이 남는다")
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
            .andExpect(jsonPath("$[0].undoable").value(false));
    }


    @Test
    @DisplayName("관리자 확정은 그룹 사용자의 지우기 대기를 모두 확정하고, MEMBER 역할은 403 이다")
    void adminSettles() throws Exception {
        Memory memory = forgotten("회사 이야기", "아빠는 4471 회사에 다닌다");

        signIn(dad);
        mvc.perform(post("/api/v1/admin/memory/forget/settle"))
            .andExpect(status().isForbidden())
            .andExpect(matchesContract("admin"));
        assertThat(memoryRepository.findById(memory.id())).isPresent();

        signIn(admin);
        mvc.perform(post("/api/v1/admin/memory/forget/settle"))
            .andExpect(status().isOk())
            .andExpect(matchesContract("admin"))
            .andExpect(jsonPath("$.settled").value(1));
        assertThat(memoryRepository.findById(memory.id())).isEmpty();
    }


    @Test
    @DisplayName("마이그레이션은 승인을 기다리던 기억 지우기 카드를 만료로 닫는다")
    void migrationExpiresPendingForgetCards() {
        // 적용된 마이그레이션은 다시 돌지 않으므로 같은 문장을 지금 스키마에 한 번 더 실행해 칸 이름이 맞는지 본다
        String sql = new String(readMigration(), StandardCharsets.UTF_8);

        Instant created = Instant.parse("2026-12-01T00:00:00Z");
        Instant later = created.plusSeconds(3600);
        long forgetCard = pendingCard("memory_forget", "PENDING", created, later);
        long otherCard = pendingCard("memory_remember", "PENDING", created, later);
        long rejectedForget = pendingCard("memory_forget", "REJECTED", created, later);

        jdbc.execute(sql);

        assertThat(expiresAt(forgetCard)).as("기다리던 지우기 카드는 만들 때로 만료된다").isEqualTo(created);
        assertThat(expiresAt(otherCard)).as("다른 도구의 카드는 그대로다").isEqualTo(later);
        assertThat(expiresAt(rejectedForget)).as("이미 정한 지우기 카드는 그대로다").isEqualTo(later);
    }


    private long pendingCard(String tool, String status, Instant created, Instant expires) {
        String key = "forget-api-" + UUID.randomUUID();
        jdbc.update("""
            INSERT INTO connector_action (public_id, user_id, connector_id, tool_name, hermes_tool, decision, passed, status,
                origin_execution_id, dedupe_key, args_sha256, expires_at, created_at)
            VALUES (?, ?, 'fos-assistant', ?, ?, 'NEEDS_APPROVAL', FALSE, ?, ?, ?, 'sha', ?, ?)""",
            UUID.randomUUID().toString().replace("-", "").substring(0, 16).getBytes(StandardCharsets.US_ASCII),
            dad.id(), tool, "mcp_fos_assistant_" + tool, status, run.id(), key,
            Timestamp.from(expires), Timestamp.from(created));
        Long id = jdbc.queryForObject("SELECT id FROM connector_action WHERE dedupe_key = ?", Long.class, key);
        return id == null ? 0L : id;
    }


    private Instant expiresAt(long cardId) {
        return jdbc.queryForObject("SELECT expires_at FROM connector_action WHERE id = ?", Timestamp.class, cardId).toInstant();
    }


    private static byte[] readMigration() {
        try (var in = MemoryCaptureForgetApiTest.class.getResourceAsStream("/db/migration/V20261204150027__expire_pending_memory_forget.sql")) {
            assertThat(in).isNotNull();
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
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
