package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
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
import java.time.Clock;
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
 * 사람이 시작하지 않은 실행과 하루 정리의 기억 도구가 이어서 할 일 습관 문서를 다루지 못하는지 실제 HTTP 경계에서 본다(docs/features/proactive/next-step-habit/design.md
 * 의 「사람이 없는 실행에서 습관 문서 빼기」). 모든 값은 합성이다.
 */
@BackendIntegrationTest
class McpNextStepHabitAccessTest {
    private static final String PROFILE = "mcp-next-step-habit";
    private static final String HABIT_KEY = "next-step-purchase";
    private static final String HABIT_BODY = "구매가 끝나면 장부에 적을지 제안한다";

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
    MemoryRepository memories;

    @Autowired
    MemoryService memoryService;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Clock clock;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;
    private Memory habit;


    @BeforeEach
    void setUp() {
        clear();
        dad = users.save(AppUser.of("mcp-habit-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.MEMBER));
        token = tokens.issue(PROFILE, "habit").rawToken();
        conversation = conversations.save(
            Conversation.startedBy(dad.id(), "습관 대화", McpCallSigner.agentFor(agents, PROFILE).id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        habit = memoryService.createDocument(currentDad(), "core", HABIT_KEY, "이어서 할 일: 장부", HABIT_BODY);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM chat_message WHERE conversation_id = ?", conversation.id());
        jdbc.update("DELETE FROM conversation WHERE user_id = ?", dad.id());
        clear();
    }


    @Test
    @DisplayName("사람이 시작한 실행은 습관 문서를 찾고 읽고 고치고 보관한다")
    void humanRunHandlesHabit() throws Exception {
        origin(false);

        assertThat(text(search())).contains("\"id\":" + habit.id());
        assertThat(text(read())).contains(HABIT_BODY);
        assertThat(isError(rewrite("구매가 끝나면 장부에 적는다"))).isFalse();
        assertThat(isError(archive())).isFalse();
        assertThat(stored().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("사람이 시작하지 않은 실행은 습관 문서를 찾기, 읽기, 고치기, 보관, 합치기로 다루지 못하고 다른 문서는 그대로 다룬다")
    void unattendedRunCannotHandleHabit() throws Exception {
        origin(true);
        Memory other = memoryService.createDocument(currentDad(), "core", "ledger", "장부 위치", "장부는 책상 위 구매 파일이다");

        assertHabitUntouched();
        assertThat(text(search())).contains("\"id\":" + other.id());
        assertThat(isError(call("knowledge_archive", json.createObjectNode().put("memory_id", other.id())))).isFalse();
        assertThat(memories.findById(other.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("사람이 시작하지 않은 실행은 습관 문서를 새로 만들지 못하고, 이미 있는 key 라는 것도 듣지 못한다")
    void unattendedRunCannotCreateHabit() throws Exception {
        origin(true);

        JsonNode fresh = write("next-step-report");
        JsonNode same = write(HABIT_KEY);

        assertThat(memories.findAll()).filteredOn(memory -> dad.id().equals(memory.ownerUserId())).extracting(Memory::id).containsExactly(habit.id());
        assertThat(text(same)).isEqualTo(text(fresh)).doesNotContain(String.valueOf(habit.id()));
    }


    @Test
    @DisplayName("사람이 시작하지 않은 실행은 지워 달라는 글이 있어도 습관 문서를 지우지 못하고, 사람이 시작한 실행은 지운다")
    void unattendedRunCannotForgetHabit() throws Exception {
        ChatMessage asked = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "장부 습관은 기억에서 지워 줘", Instant.now()));
        questions.link(run.id(), asked.id());

        origin(true);
        call("memory_forget", json.createObjectNode().put("memory_id", habit.id()));
        assertThat(stored().status()).isEqualTo(MemoryStatus.ACCEPTED);

        origin(false);
        call("memory_forget", json.createObjectNode().put("memory_id", habit.id()));
        assertThat(stored().status()).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("값이 빈 옛 실행은 무인 표시가 있으면 습관 문서를 다루지 못하고, 없으면 다룬다")
    void oldRunFollowsUnattendedMark() throws Exception {
        jdbc.update("UPDATE agent_execution SET from_unattended_work = NULL, unattended = TRUE WHERE id = ?", run.id());
        assertThat(isError(read())).isTrue();

        jdbc.update("UPDATE agent_execution SET unattended = FALSE WHERE id = ?", run.id());
        assertThat(text(read())).contains(HABIT_BODY);
    }


    @Test
    @DisplayName("하루 정리는 사람이 연 실행으로 적혀 있어도 습관 문서를 다루지 못한다")
    void organizeRunCannotHandleHabit() throws Exception {
        origin(false);
        ProactiveCheck check = ProactiveCheck.started(
            dad.id(), run.agentId(), conversation.id(), CheckTrigger.MEMORY_ORGANIZE, false, clock.instant());
        check.recordTargetCollections(List.of("core"));
        check.attachRoot(run.id(), null);
        checks.save(check);

        assertHabitUntouched();
    }


    /** 다섯 도구를 차례로 부르고, 습관 문서의 글과 상태가 그대로인지 본다. */
    private void assertHabitUntouched() throws Exception {
        Memory source = memoryService.createDocument(currentDad(), "core", "receipt", "영수증", "영수증은 서랍에 둔다");

        assertThat(text(search())).doesNotContain("\"id\":" + habit.id(), HABIT_BODY);
        assertThat(isError(read())).isTrue();
        assertThat(isError(rewrite("습관을 바꿔 쓴다"))).isTrue();
        assertThat(isError(archive())).isTrue();
        ObjectNode merge = json.createObjectNode().put("document_key", "receipt-ledger").put("title", "영수증과 장부").put("content", "영수증은 서랍, 장부는 책상")
            .put("collection", "core");
        merge.putArray("replaces").add(source.id()).add(habit.id());
        call("knowledge_write", merge);

        Memory after = stored();
        assertThat(after.content()).isEqualTo(HABIT_BODY);
        assertThat(after.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(after.retrieval()).isNotEqualTo(MemoryRetrieval.ARCHIVE);
    }


    private void origin(boolean fromUnattendedWork) {
        jdbc.update("UPDATE agent_execution SET from_unattended_work = ? WHERE id = ?", fromUnattendedWork, run.id());
    }


    private Memory stored() {
        return memories.findById(habit.id()).orElseThrow();
    }


    private JsonNode search() throws Exception {
        return call("memory_search", json.createObjectNode().put("query", "구매 장부"));
    }


    private JsonNode read() throws Exception {
        return call("memory_read", json.createObjectNode().put("id", habit.id()));
    }


    private JsonNode archive() throws Exception {
        return call("knowledge_archive", json.createObjectNode().put("memory_id", habit.id()));
    }


    private JsonNode rewrite(String content) throws Exception {
        return call("knowledge_write",
            json.createObjectNode().put("memory_id", habit.id()).put("title", "이어서 할 일: 장부").put("content", content));
    }


    private JsonNode write(String key) throws Exception {
        return call("knowledge_write", json.createObjectNode().put("document_key", key).put("title", "이어서 할 일: 보고").put("content", "보고서를 쓰면 공유를 제안한다")
            .put("collection", "core"));
    }


    private static boolean isError(JsonNode result) {
        return result.path("isError").asBoolean();
    }


    private CurrentUser currentDad() {
        return new CurrentUser(dad.id(), dad.email(), "아빠", 1L, UserRole.MEMBER);
    }


    private JsonNode call(String tool, ObjectNode arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        ObjectNode params = request.putObject("params");
        params.put("name", tool);
        params.set("arguments", arguments);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(json.writeValueAsString(request), token, root)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("본문: %s", response.body()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        assertThat(body.has("error")).as("본문: %s", response.body()).isFalse();
        return body.path("result");
    }


    private static String text(JsonNode result) {
        return result.path("content").get(0).path("text").asString();
    }


    private void clear() {
        jdbc.update("DELETE FROM proactive_check WHERE root_execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", PROFILE);
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", PROFILE);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
    }


    @Test
    @DisplayName("사람이 시작하지 않은 실행은 종류가 붙은 습관 문서를 종류로 찾지 못하고 종류도 바꾸지 못하며, 답이 0건과 같다")
    void unattendedRunCannotFindHabitByKind() throws Exception {
        origin(false);
        ObjectNode find = json.createObjectNode();
        find.putArray("kinds").add("career");
        String empty = text(call("memory_search", find.deepCopy()));
        ObjectNode set = json.createObjectNode().put("memory_id", habit.id());
        set.putArray("kinds").add("career");
        call("memory_set_kinds", set.deepCopy());
        assertThat(text(call("memory_search", find.deepCopy()))).contains("\"id\":" + habit.id());

        origin(true);
        set.putArray("kinds").add("resume");

        assertThat(text(call("memory_search", find.deepCopy()))).isEqualTo(empty);
        assertThat(text(call("memory_set_kinds", set))).startsWith("saved=false status=target_not_found\n");
        assertThat(stored().kinds().keys()).containsExactly("career");
    }
}
