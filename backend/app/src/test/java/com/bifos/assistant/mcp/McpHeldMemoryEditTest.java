package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.memory.profilehold.application.MemoryHeldRelease;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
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
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 비서가 가림이 있는 기억을 고치면 서버가 가린 칸 구절을 다시 붙이는지 실제 HTTP 경계에서 확인한다(docs/features/memory/user-profile/design.md 의
 * 「가린 글로 읽기(PR2)」, 설계 DECISION15).
 */
@BackendIntegrationTest
class McpHeldMemoryEditTest {
    private static final String PROFILE = "mcp-held-memory-edit";
    private static final String NAME_QUOTE = "지수라고 불러 줘.";
    private static final String WORK_QUOTE = "백엔드 개발자로 일한다.";
    private static final String FOOD = " 매운 건 못 먹고 해산물을 좋아한다";
    private static final String NOTICE = "칸 구절은 프로필로 옮기는 중이라 그대로 두었다";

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
    MemoryProfileHolds holds;

    @Autowired
    MemoryExecutionReads executionReads;

    @Autowired
    MemoryHeldRelease release;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser user;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        user = users.save(AppUser.of("held-edit-" + UUID.randomUUID() + "@example.com", "사용자", 1L, UserRole.MEMBER));
        token = tokens.issue(PROFILE, "held-edit").rawToken();
        Agent agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(user.id(), "가림 고침 대화", agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, user.id(), conversation.id(), PROFILE, root);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM chat_message WHERE conversation_id = ?", conversation.id());
        jdbc.update("DELETE FROM conversation WHERE id = ?", conversation.id());
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
    }


    @Test
    @DisplayName("memory_remember 로 가림이 있는 기억을 고치면 새 본문 뒤에 호칭 구절이 다시 붙고, 가림이 새 revision 으로 적히며, 실행에는 새 본문만 간다")
    void rememberReattachesHeldQuote() throws Exception {
        Memory memory = heldMemory("호칭과 음식", NAME_QUOTE + FOOD, List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)));

        JsonNode result = send("memory_remember", json.createObjectNode().put("memory_id", memory.id()).put("title", "음식")
            .put("content", "매운 건 못 먹고 회를 좋아한다").put("summary", "매운 것 못 먹음, 회 좋아함"));

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).startsWith("saved=true status=updated memory_id=").contains("기존 기억을 고쳤다.").contains(NOTICE, "user_profile_update");
        Memory revised = memoryRepository.findById(memory.id()).orElseThrow();
        assertThat(revised.content()).isEqualTo("매운 건 못 먹고 회를 좋아한다\n" + NAME_QUOTE);
        assertThat(revised.title()).isEqualTo("호칭과 음식");
        MemoryProfileHold hold = holds.holdOf(revised).orElseThrow();
        assertThat(hold.revision()).isEqualTo(revised.revision());
        assertThat(hold.heldFields()).containsExactly("name");
        assertThat(hold.title()).isEqualTo("음식");
        assertThat(executionReads.forExecution(List.of(revised), false)).singleElement().satisfies(view -> {
            assertThat(view.content()).isEqualTo("매운 건 못 먹고 회를 좋아한다");
            assertThat(view.title()).isEqualTo("음식");
            assertThat(view.summary()).isEqualTo("매운 것 못 먹음, 회 좋아함");
        });
    }


    @Test
    @DisplayName("knowledge_write 로 가림이 있는 지식 문서를 고치면 직업 구절이 다시 붙고 실행에는 새 본문만 간다")
    void knowledgeWriteReattachesHeldQuote() throws Exception {
        JsonNode created = send("knowledge_write", json.createObjectNode().put("document_key", "career-now").put("title", "커리어")
            .put("content", WORK_QUOTE + " 다음 달에 이직 면접이 있다"));
        assertThat(isError(created)).as(text(created)).isFalse();
        Memory document = memoryRepository.findAll().stream().filter(found -> user.id().equals(found.ownerUserId())).findFirst().orElseThrow();
        inTransaction(() -> {
            holds.write(document, MemoryProfileHold.split(document.revision(),
                List.of(new Segment("work", WORK_QUOTE), new Segment(null, " 다음 달에 이직 면접이 있다")), "커리어", null));
            return null;
        });

        JsonNode result = send("knowledge_write", json.createObjectNode().put("memory_id", document.id()).put("title", "커리어")
            .put("content", "다음 달 15일에 이직 면접이 있다"));

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).startsWith("saved=true status=updated memory_id=").contains(NOTICE);
        Memory revised = memoryRepository.findById(document.id()).orElseThrow();
        assertThat(revised.content()).isEqualTo("다음 달 15일에 이직 면접이 있다\n" + WORK_QUOTE);
        assertThat(holds.holdOf(revised).orElseThrow().revision()).isEqualTo(revised.revision());
        assertThat(executionReads.forExecution(List.of(revised), false)).singleElement()
            .satisfies(view -> assertThat(view.content()).isEqualTo("다음 달 15일에 이직 면접이 있다"));
    }


    @Test
    @DisplayName("memory_forget 로 가림이 있는 기억을 일부 지우면 남길 본문 뒤에 호칭 구절이 다시 붙고 일부 지우기 기록이 남는다")
    void forgetPartReattachesHeldQuote() throws Exception {
        Memory memory = heldMemory("호칭과 음식", NAME_QUOTE + FOOD, List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)));
        asked("매운 음식 얘기는 기억에서 빼 줘");

        JsonNode result = send("memory_forget", json.createObjectNode().put("memory_id", memory.id()).put("remaining_content", "해산물을 좋아한다"));

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).contains("지울 부분만 지우고", NOTICE);
        Memory revised = memoryRepository.findById(memory.id()).orElseThrow();
        assertThat(revised.content()).isEqualTo("해산물을 좋아한다\n" + NAME_QUOTE);
        assertThat(holds.holdOf(revised).orElseThrow().revision()).isEqualTo(revised.revision());
        assertThat(executionReads.forExecution(List.of(revised), false)).singleElement()
            .satisfies(view -> assertThat(view.content()).isEqualTo("해산물을 좋아한다"));
        assertThat(captures.findAll()).filteredOn(capture -> capture.memoryId().equals(memory.id())).singleElement()
            .satisfies(capture -> assertThat(capture.kind()).isEqualTo(MemoryCaptureKind.FORGOTTEN_PART));
    }


    @Test
    @DisplayName("구절을 붙이면 본문 상한을 넘을 때 고치지 않고 줄일 길이(상한에서 붙일 구절 길이를 뺀 값)를 알린다")
    void refusesWhenReattachedTooLong() throws Exception {
        Memory memory = heldMemory("호칭과 음식", NAME_QUOTE + FOOD, List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)));
        int allowed = 2000 - ("\n" + NAME_QUOTE).length();

        JsonNode result = send("memory_remember", json.createObjectNode().put("memory_id", memory.id()).put("title", "음식")
            .put("content", "가".repeat(2000)));

        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("본문을 " + allowed + "자 안으로 줄여 다시 부른다");
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().content()).isEqualTo(NAME_QUOTE + FOOD);
    }


    @Test
    @DisplayName("가림을 풀지 못한 기억을 memory_forget 로 일부 지우면 HTTP 오류 없이 지금은 고칠 수 없다는 도구 오류를 내고 본문이 그대로다")
    void forgetPartOnUnreadableHoldReturnsToolError() throws Exception {
        Memory memory = heldMemory("호칭과 음식", NAME_QUOTE + FOOD, List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)));
        jdbc.update("UPDATE memory SET profile_hold = ? WHERE id = ?", "v1.깨진-암호문", memory.id());
        asked("매운 음식 얘기는 기억에서 빼 줘");

        JsonNode result = send("memory_forget", json.createObjectNode().put("memory_id", memory.id()).put("remaining_content", "해산물을 좋아한다"));

        assertThat(isError(result)).as(text(result)).isTrue();
        assertThat(text(result)).contains("지금은 기억을 고칠 수 없다");
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().content()).isEqualTo(NAME_QUOTE + FOOD);
    }


    @Test
    @DisplayName("가림이 낡았거나 나누지 못한 기억은 고치지 않고 까닭을 알리며 본문이 그대로다")
    void refusesStaleAndUnsplit() throws Exception {
        Memory stale = inTransaction(() -> {
            Memory created = memories.create(current(), MemoryScope.USER, "생일", "지수 생일은 3월이다", false);
            holds.write(created, MemoryProfileHold.split(created.revision() - 1,
                List.of(new Segment("name", "지수"), new Segment(null, " 생일은 3월이다")), "생일", null));
            return created;
        });
        Memory unsplit = inTransaction(() -> {
            Memory created = memories.create(current(), MemoryScope.USER, "고양이", "지수는 고양이와 산다", false);
            holds.write(created, MemoryProfileHold.unsplitAt(created.revision()));
            return created;
        });

        JsonNode staleResult = send("memory_remember", json.createObjectNode().put("memory_id", stale.id()).put("title", "생일")
            .put("content", "생일은 4월이다"));
        JsonNode unsplitResult = send("memory_remember", json.createObjectNode().put("memory_id", unsplit.id()).put("title", "고양이")
            .put("content", "고양이 두 마리와 산다"));

        assertThat(isError(staleResult)).isTrue();
        assertThat(text(staleResult)).contains("다시 나누는 중이라 잠시 뒤 고칠 수 있다");
        assertThat(memoryRepository.findById(stale.id()).orElseThrow().content()).isEqualTo("지수 생일은 3월이다");
        assertThat(isError(unsplitResult)).isTrue();
        assertThat(text(unsplitResult)).contains("프로필 칸과 섞여 있어 고칠 수 없다", "기억 화면에서");
        assertThat(memoryRepository.findById(unsplit.id()).orElseThrow().content()).isEqualTo("지수는 고양이와 산다");
        assertThat(captures.findAll()).noneMatch(capture -> user.id().equals(capture.userId()));
    }


    @Test
    @DisplayName("가림이 있는 기억도 memory_forget 으로 통째로 지우면 받는다")
    void acceptsWholeForget() throws Exception {
        Memory memory = heldMemory("호칭과 음식", NAME_QUOTE + FOOD, List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)));
        asked("호칭과 음식 기억에서 지워 줘");

        JsonNode result = send("memory_forget", json.createObjectNode().put("memory_id", memory.id()));

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("확인으로 호칭 조각을 지운 것이 먼저 커밋된 뒤 비서가 고치면 지운 호칭 구절은 다시 붙지 않고 남은 직업 구절만 붙는다")
    void confirmedQuoteIsNotReattached() throws Exception {
        Memory memory = heldMemory("호칭과 직업과 음식", NAME_QUOTE + " " + WORK_QUOTE + FOOD, List.of(
            new Segment("name", NAME_QUOTE), new Segment(null, " "), new Segment("work", WORK_QUOTE), new Segment(null, FOOD)));
        // 확인 쪽 트랜잭션이 기억 줄을 잠그고 호칭 조각을 지운 뒤 커밋한다
        inTransaction(() -> {
            release.release(user.id(), List.of(memory.id()), "name");
            return null;
        });

        JsonNode result = send("memory_remember", json.createObjectNode().put("memory_id", memory.id()).put("title", "음식")
            .put("content", "매운 건 못 먹는다"));

        assertThat(isError(result)).as(text(result)).isFalse();
        Memory revised = memoryRepository.findById(memory.id()).orElseThrow();
        assertThat(revised.content()).isEqualTo("매운 건 못 먹는다\n" + WORK_QUOTE).doesNotContain("지수");
        assertThat(holds.holdOf(revised).orElseThrow().heldFields()).containsExactly("work");
    }


    private Memory heldMemory(String title, String content, List<Segment> segments) {
        return inTransaction(() -> {
            Memory created = memories.create(current(), MemoryScope.USER, title, content, false);
            String visible = segments.stream().filter(segment -> segment.field() == null).map(Segment::text).reduce("", String::concat);
            holds.write(created, MemoryProfileHold.split(created.revision(), segments, "음식", visible.strip()));
            return created;
        });
    }


    private void asked(String question) {
        ChatMessage saved = messages.save(ChatMessage.fromUser(conversation.id(), user.id(), question, Instant.now()));
        questions.link(run.id(), saved.id());
    }


    private JsonNode send(String tool, ObjectNode arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(request.toString(), token, root)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }


    private CurrentUser current() {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private static boolean isError(JsonNode result) {
        return result.path("result").path("isError").asBoolean();
    }


    private static String text(JsonNode result) {
        return result.path("result").path("content").get(0).path("text").asString();
    }


    @Test
    @DisplayName("프로필로 옮기는 중인 기억의 종류를 바꿔도 가림이 낡지 않아 가린 글이 그대로 읽힌다")
    void kindsKeepHeldView() throws Exception {
        Memory memory = heldMemory("호칭과 음식", NAME_QUOTE + FOOD, List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)));
        String before = text(send("memory_read", json.createObjectNode().put("id", memory.id())));
        ObjectNode set = json.createObjectNode().put("memory_id", memory.id());
        set.putArray("kinds").add("career");

        assertThat(text(send("memory_set_kinds", set))).startsWith("saved=true status=kinds_updated memory_id=" + memory.id() + " kinds=career\n");

        assertThat(text(send("memory_read", json.createObjectNode().put("id", memory.id())))).isEqualTo(before + "\n\n[지금 종류(kinds): career. 이 줄은 본문이 아니다]")
            .contains(FOOD.strip()).doesNotContain(NAME_QUOTE);
        ObjectNode find = json.createObjectNode();
        find.putArray("kinds").add("career");
        assertThat(text(send("memory_search", find))).contains("\"id\":" + memory.id()).doesNotContain("호칭");
    }
}
