package com.bifos.assistant.mcp;

import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 대화의 기억 지우기가 승인 카드 없이 지우고, 사람이 직접 지우라고 한 turn 에서만 지우는지 확인한다
 * (docs/features/memory/memory-capture-rules/spec.md 의 REQ4, REQ6).
 */
@BackendIntegrationTest
class McpMemoryForgetToolTest {
    private static final String PROFILE = "mcp-memory-forget";
    private static final String TOOL = "memory_forget";
    private static final String NOT_ASKED = "직접 기억을 지우라고 한 요청에서만 지운다";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository memoryRepository;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private AppUser admin;
    private Agent agent;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        clean();
        long groupId = 4471L;
        dad = users.save(AppUser.of("forget-dad-" + UUID.randomUUID() + "@example.com", "아빠", groupId, UserRole.MEMBER));
        admin = users.save(AppUser.of("forget-admin-" + UUID.randomUUID() + "@example.com", "관리자", groupId, UserRole.ADMIN));
        token = tokens.issue(PROFILE, "memory-forget").rawToken();
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(dad.id(), "기억 대화", agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("사용자가 지우라고 하면 카드 없이 지우기 대기로 바꾸고, 결과에 내용이 없으며 다음 실행에 들지 않는다")
    void forgetsWithoutCard() throws Exception {
        Memory memory = memories.create(current(dad), MemoryScope.USER, "회사 이야기", "아빠는 4471 회사에 다닌다", true);
        asked(dad, "회사 이야기 기억에서 지워 줘");

        JsonNode result = call(memory.id());

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).contains("지웠다").doesNotContain("회사", "승인 카드에서");
        assertThat(actions.findAll()).isEmpty();
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(memories.readableBy(current(dad))).isEmpty();
        assertThat(memories.alwaysInjectedFor(current(dad), memories.accessOf(current(dad), agent.id()))).isEmpty();
        assertThat(captures.findAll()).singleElement().satisfies(capture -> {
            assertThat(capture.kind()).isEqualTo(MemoryCaptureKind.FORGOTTEN);
            assertThat(capture.conversationId()).isEqualTo(conversation.id());
            assertThat(capture.executionId()).isEqualTo(run.id());
        });
    }


    @Test
    @DisplayName("남길 본문을 주면 그 본문만 남기고 지우며, 남길 본문의 비밀값은 받지 않는다")
    void forgetsPart() throws Exception {
        Memory memory = memories.create(current(dad), MemoryScope.USER, "음식", "매운 음식을 못 먹고 해산물을 좋아한다", false);
        asked(dad, "매운 음식 얘기는 기억에서 빼 줘");

        JsonNode secret = send(json.createObjectNode().put("memory_id", memory.id()).put("remaining_content", "카드 4111-1111-1111-1111"));
        assertThat(text(secret)).startsWith("status=secret_refused.");
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().content()).isEqualTo("매운 음식을 못 먹고 해산물을 좋아한다");

        JsonNode result = send(json.createObjectNode().put("memory_id", memory.id()).put("remaining_content", "해산물을 좋아한다"));

        assertThat(isError(result)).as(text(result)).isFalse();
        Memory revised = memoryRepository.findById(memory.id()).orElseThrow();
        assertThat(revised.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(revised.content()).isEqualTo("해산물을 좋아한다");
        assertThat(captures.findAll()).singleElement().satisfies(capture -> assertThat(capture.kind()).isEqualTo(MemoryCaptureKind.FORGOTTEN_PART));
    }


    @Test
    @DisplayName("남길 제목을 주면 제목도 고치고, 남길 본문 없이 제목만 주면 지우지 않는다")
    void forgetsPartWithTitle() throws Exception {
        Memory memory = memories.create(current(dad), MemoryScope.USER, "땅콩 알레르기", "땅콩 알레르기가 있고 해산물을 좋아한다", false);
        asked(dad, "알레르기 얘기는 기억에서 빼 줘");

        JsonNode titleOnly = send(json.createObjectNode().put("memory_id", memory.id()).put("remaining_title", "음식"));
        assertThat(isError(titleOnly)).isTrue();
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().title()).isEqualTo("땅콩 알레르기");

        JsonNode result = send(json.createObjectNode().put("memory_id", memory.id())
            .put("remaining_title", "음식").put("remaining_content", "해산물을 좋아한다"));

        assertThat(isError(result)).as(text(result)).isFalse();
        Memory revised = memoryRepository.findById(memory.id()).orElseThrow();
        assertThat(revised.title()).isEqualTo("음식");
        assertThat(revised.content()).isEqualTo("해산물을 좋아한다");
    }


    @Test
    @DisplayName("질문에 지우라는 말이 없거나, 사람의 질문이 없는 루트이거나, 맡긴 실행이면 지우지 않는다")
    void refusesWithoutHumanAsk() throws Exception {
        Memory memory = memories.create(current(dad), MemoryScope.USER, "회사 이야기", "본문", false);

        JsonNode unasked = call(memory.id());
        assertThat(isError(unasked)).isTrue();
        assertThat(text(unasked)).contains(NOT_ASKED);

        asked(dad, "오늘 날씨 알려 줘");
        assertThat(text(call(memory.id()))).contains(NOT_ASKED);

        AgentExecution parent = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, McpCallSigner.newRoot());
        jdbc.update("UPDATE agent_execution SET parent_execution_id = ? WHERE id = ?", parent.id(), run.id());
        asked(dad, "회사 이야기 기억에서 지워 줘");
        assertThat(text(call(memory.id()))).contains(NOT_ASKED);

        assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(captures.findAll()).isEmpty();
    }


    @Test
    @DisplayName("관리자가 청해도 그룹 기억은 지우지 않고 /memory 의 관리자에게 안내한다")
    void refusesGroupMemory() throws Exception {
        Memory group = memories.create(current(admin), MemoryScope.GROUP, "그룹 규칙", "그룹 본문", false);
        jdbc.update("UPDATE app_user SET role = 'ADMIN' WHERE id = ?", dad.id());
        asked(dad, "그룹 규칙 기억 지워");

        JsonNode result = call(group.id());

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("/memory", "관리자").doesNotContain("그룹 규칙");
        assertThat(memoryRepository.findById(group.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("다른 사용자의 기억은 없는 기억과 같은 결과이고, 스키마 밖 인자는 인자 오류다")
    void treatsOthersMemoryAsMissing() throws Exception {
        Memory others = memories.create(current(admin), MemoryScope.USER, "관리자의 기억", "남의 본문", false);
        asked(dad, "그 기억 지워 줘");

        JsonNode missing = call(999_999_999L);

        assertThat(isError(missing)).isTrue();
        assertThat(text(missing)).contains("찾지 못했다");
        assertThat(text(call(others.id()))).isEqualTo(text(missing));
        assertThat(memoryRepository.findById(others.id())).isPresent();
        assertThat(McpInvalidParams.is(send(json.createObjectNode()))).isTrue();
        assertThat(McpInvalidParams.is(send(json.createObjectNode().put("memory_id", "7")))).isTrue();
        assertThat(McpInvalidParams.is(send(json.createObjectNode().put("memory_id", 7).put("title", "회사")))).isTrue();
        assertThat(McpInvalidParams.is(send(json.createObjectNode().put("memory_id", 7).put("remaining_content", 3)))).isTrue();
    }


    @Test
    @DisplayName("먼저 살펴보기는 기억을 지우지 않는다")
    void checkTreeDoesNotForget() throws Exception {
        Memory memory = memories.create(current(dad), MemoryScope.USER, "살펴보기 기억", "본문", false);
        asked(dad, "그 기억 지워 줘");
        ProactiveCheck check = ProactiveCheck.started(dad.id(), agent.id(), conversation.id(), CheckTrigger.MANUAL, false, Instant.now());
        check.attachRoot(run.id(), root);
        ProactiveCheck saved = checks.save(check);
        try {
            JsonNode result = call(memory.id());

            assertThat(isError(result)).isTrue();
            assertThat(text(result)).startsWith("먼저 살펴보기에서는 쓸 수 없는 도구입니다.");
            assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);
        } finally {
            checks.delete(saved);
        }
    }


    @Test
    @DisplayName("비서가 쓴 제안의 시작 글에 지우라는 말이 있어도 지우지 않고, 사용자가 같은 메시지에 직접 쓴 말이 있으면 지운다")
    void refusesProposalStartText() throws Exception {
        Memory memory = memories.create(current(dad), MemoryScope.USER, "회사 이야기", "본문", false);
        String offered = "회사 이야기 기억에서 지워 줘";
        Instant now = Instant.now();
        SentParts.Part pressed = new SentParts.Part(1L, offered.length(), now, null, ResumeRef.proposal(UUID.randomUUID()));
        ask(ChatMessage.fromUser(conversation.id(), dad.id(), offered, now).withSentParts(new SentParts(List.of(pressed))));

        JsonNode refused = call(memory.id());

        assertThat(isError(refused)).isTrue();
        assertThat(text(refused)).contains(NOT_ASKED);
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);

        String typed = "회사 얘기는 잊어 줘. 기억에서 지워 줘";
        ask(ChatMessage.fromUser(conversation.id(), dad.id(), offered + "\n\n" + typed, now)
            .withSentParts(new SentParts(List.of(pressed, new SentParts.Part(2L, typed.length(), now)))));
        assertThat(isError(call(memory.id()))).isFalse();
    }


    private void ask(ChatMessage question) {
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", messages.save(question).id(), run.id());
    }


    private void asked(AppUser user, String question) {
        ChatMessage saved = messages.save(ChatMessage.fromUser(conversation.id(), user.id(), question, Instant.now()));
        questions.link(run.id(), saved.id());
    }


    private JsonNode call(Long memoryId) throws Exception {
        return send(json.createObjectNode().put("memory_id", memoryId));
    }


    private JsonNode send(ObjectNode arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", TOOL).set("arguments", arguments);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(request.toString(), token, root)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        if (body.has("result")) {
            McpToolResultShape.assertCallToolResult(TOOL, body.path("result"));
        }
        return body;
    }


    private void clean() {
        actions.deleteAll();
        captures.deleteAll();
        jdbc.update("DELETE FROM memory_revision");
        memoryRepository.deleteAll();
        jdbc.update("UPDATE agent_execution SET parent_execution_id = NULL WHERE profile_name = ?", PROFILE);
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = '기억 대화')");
        jdbc.update("DELETE FROM conversation WHERE title = '기억 대화'");
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private static boolean isError(JsonNode result) {
        return result.path("result").path("isError").asBoolean();
    }


    private static String text(JsonNode result) {
        return result.path("result").path("content").get(0).path("text").asString();
    }
}
