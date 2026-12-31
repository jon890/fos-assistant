package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.McpInvalidParams;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 비서가 합치기와 지우기를 문서 번호로 되돌리고, 되돌릴 수 없으면 까닭을 받는지 확인한다
 * (docs/features/memory/memory-capture-rules/design.md 의 「되돌리기 도구」).
 */
@BackendIntegrationTest
class McpMemoryUndoToolTest {
    private static final String PROFILE = "mcp-memory-undo";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    MemoryRepository memoryRepository;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Clock clock;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private AppUser mom;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        clean();
        dad = users.save(AppUser.of("undo-dad-" + UUID.randomUUID() + "@example.com", "아빠", 4472L, UserRole.ADMIN));
        mom = users.save(AppUser.of("undo-mom-" + UUID.randomUUID() + "@example.com", "엄마", 4472L, UserRole.MEMBER));
        token = tokens.issue(PROFILE, "memory-undo").rawToken();
        Long agentId = McpCallSigner.agentFor(agents, PROFILE).id();
        conversation = conversations.save(Conversation.startedBy(dad.id(), "기억 대화", agentId, clock.instant()));
        startRun(dad);
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("합친 뒤 글을 몇 번 보내도 합쳐 만든 문서의 번호로 되돌리면 옛 문서 둘이 본문과 key 까지 돌아오고, 다시 부르면 이미 되돌렸다고 답한다")
    void undoesMergeAfterLaterMessages() throws Exception {
        Memory first = document("walk-morning", "아침 산책", "아침마다 공원을 걷는다");
        Memory second = document("walk-evening", "저녁 산책", "저녁에도 걷는다");
        Long merged = merge("walk-morning", "산책", first, second);
        for (int i = 1; i <= 3; i++) {
            messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "다음 이야기", clock.instant().plusSeconds(i)));
        }

        ToolAnswer result = undo(merged);

        assertThat(result.error()).as(result.text()).isFalse();
        assertThat(result.text()).contains("합치기를 되돌렸다", String.valueOf(first.id()), String.valueOf(second.id())).doesNotContain("산책");
        assertRestored(first);
        assertRestored(second);
        assertThat(memoryRepository.findById(merged)).isEmpty();
        assertThat(undo(merged).text()).contains("이미 되돌린 것이다");
    }


    @Test
    @DisplayName("합친 지 24시간이 지났으면 되돌리지 않고 까닭을 준다")
    void refusesExpiredMerge() throws Exception {
        Memory old = document("trip-a", "여행 메모", "부산 여행");
        Long merged = merge("trip-b", "여행", old);
        jdbc.update("UPDATE memory_capture SET created_at = ? WHERE memory_id = ?",
            Timestamp.from(clock.instant().minus(Duration.ofHours(24))), merged);

        ToolAnswer result = undo(merged);

        assertThat(result.error()).isTrue();
        assertThat(result.text()).contains("24시간이 지나");
        assertThat(status(merged)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(status(old.id())).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("합친 뒤 고친 문서는 되돌리지 않고 까닭과 사용자가 앞 버전을 볼 곳, 지금 문서를 읽을 번호를 준다. 또 합쳤으면 마지막 문서의 번호를 준다")
    void refusesChangedMerge() throws Exception {
        Long merged = merge("trip-b", "여행", document("trip-a", "여행 메모", "부산 여행"));
        ToolAnswer edit = send("knowledge_write", new WriteCall(merged, null, null, "여행", "부산 여행 3박", null));
        assertThat(edit.error()).as(edit.text()).isFalse();

        ToolAnswer edited = undo(merged);

        assertThat(edited.error()).isTrue();
        assertThat(edited.text()).contains("그 뒤에 문서가 바뀌었다", "기억 화면", "이력 보기", "memory_read 에 id " + merged);
        assertThat(memoryRepository.findById(merged).orElseThrow().content()).isEqualTo("부산 여행 3박");

        Long last = merge("trip-c", "여행 정리", memoryRepository.findById(merged).orElseThrow());
        assertThat(undo(merged).text()).contains("memory_read 에 id " + last, "마지막 합치기를 되돌려도 이 합치기는 되돌릴 수 없다")
            .as("고친 문서를 또 합쳤으면 마지막 합치기만 풀리는 길을 권하지 않고, 합친 문서에 없는 이력도 안내하지 않는다")
            .doesNotContain("memory_undo 에", "이력 보기");
    }


    @Test
    @DisplayName("고치지 않은 문서를 두 번 더 합쳤으면 마지막 합치기부터 되돌리라고 알리고, 안내대로 차례로 부르면 맨 앞 합치기까지 되돌아간다")
    void guidesThroughLaterMerges() throws Exception {
        Memory first = document("trip-a", "여행 메모", "부산 여행");
        Long second = merge("trip-b", "여행", first);
        Long third = merge("trip-c", "여행 정리", memoryRepository.findById(second).orElseThrow());
        Long last = merge("trip-d", "여행 최종", memoryRepository.findById(third).orElseThrow());

        assertThat(undo(second).text()).contains("memory_undo 에 memory_id " + last).doesNotContain("이력 보기");
        assertThat(undo(last).error()).isFalse();
        assertThat(undo(second).text()).contains("memory_undo 에 memory_id " + third);
        assertThat(undo(third).error()).isFalse();
        assertThat(undo(second).error()).isFalse();

        assertThat(memoryRepository.findById(first.id()).orElseThrow().content()).isEqualTo("부산 여행");
    }


    @Test
    @DisplayName("두 번 더 합친 사이의 가운데 문서나 마지막 문서를 고쳤으면, 되돌리다 중간에서 막히므로 마지막 합치기부터 되돌리라고 권하지 않는다")
    void doesNotGuideThroughEditedMerges() throws Exception {
        Long second = merge("trip-b", "여행", document("trip-a", "여행 메모", "부산 여행"));
        Long third = merge("trip-c", "여행 정리", memoryRepository.findById(second).orElseThrow());
        edit(third, "여행 정리", "부산 여행 3박");
        merge("trip-d", "여행 최종", memoryRepository.findById(third).orElseThrow());

        assertThat(undo(second).text()).as("가운데 문서를 고쳤다")
            .contains("마지막 합치기를 되돌려도 이 합치기는 되돌릴 수 없다").doesNotContain("memory_undo 에");

        Long walk = merge("walk-b", "산책", document("walk-a", "산책 메모", "아침 산책"));
        Long lastWalk = merge("walk-c", "산책 정리", memoryRepository.findById(walk).orElseThrow());
        assertThat(undo(walk).text()).as("고치기 전").contains("memory_undo 에 memory_id " + lastWalk);
        edit(lastWalk, "산책 정리", "아침과 저녁 산책");

        assertThat(undo(walk).text()).as("마지막 문서를 고쳤다")
            .contains("마지막 합치기를 되돌려도 이 합치기는 되돌릴 수 없다").doesNotContain("memory_undo 에");
    }


    private void edit(Long memoryId, String title, String content) throws Exception {
        ToolAnswer result = send("knowledge_write", new WriteCall(memoryId, null, null, title, content, null));
        assertThat(result.error()).as(result.text()).isFalse();
    }


    @Test
    @DisplayName("지운 기억은 다음 글을 보내도 되돌리고, 24시간 뒤에는 실제 정리 전이어도 되돌리지 않는다")
    void undoesForgetAfterMessages() throws Exception {
        Memory memory = document("company", "회사 이야기", "본문");
        asked();
        forgetting.forget(current(dad), memories.accessOf(current(dad), run.agentId()), memory.id(), null, run.id(), conversation.id(), false);
        startRun(dad);
        ChatMessage undoQuestion = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "방금 지운 기억 되돌려 줘", clock.instant().plusSeconds(5)));
        questions.link(run.id(), undoQuestion.id());
        ToolAnswer undone = undo(memory.id());
        assertThat(undone.error()).as(undone.text()).isFalse();
        assertThat(undone.text()).contains("지우기를 되돌렸다").doesNotContain("회사");
        assertRestored(memory);

        forgetting.forget(current(dad), memories.accessOf(current(dad), run.agentId()), memory.id(), null, run.id(), conversation.id(), false);
        jdbc.update("UPDATE memory_capture SET created_at = ? WHERE memory_id = ? AND undone_at IS NULL",
            Timestamp.from(clock.instant().minus(Duration.ofHours(24))), memory.id());
        ToolAnswer expired = undo(memory.id());
        assertThat(expired.error()).isTrue();
        assertThat(expired.text()).contains("24시간이 지나").doesNotContain("이미 실제로 지워져");
        assertThat(memoryRepository.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("지우기는 사람의 질문이 없는 실행, 사람이 시작하지 않은 일에서 나온 실행, 맡긴 실행에서 되돌리지 않고, 합치기는 그 실행에서도 되돌린다")
    void undoesForgetOnlyForPerson() throws Exception {
        Memory memory = document("company", "회사 이야기", "본문");
        Memory old = document("trip-a", "여행 메모", "부산 여행");
        Long merged = merge("trip-b", "여행", old);
        forgetting.forget(current(dad), memories.accessOf(current(dad), run.agentId()), memory.id(), null, run.id(), conversation.id(), false);

        ToolAnswer unasked = undo(memory.id());
        assertThat(unasked.error()).isTrue();
        assertThat(unasked.text()).contains("사용자가 직접 말을 건 대화의 답에서만");

        AgentExecution child = run;
        asked();
        jdbc.update("UPDATE agent_execution SET from_unattended_work = TRUE WHERE id = ?", run.id());
        assertThat(undo(memory.id()).text()).isEqualTo(unasked.text());
        jdbc.update("UPDATE agent_execution SET from_unattended_work = FALSE WHERE id = ?", run.id());
        AgentExecution parent = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, McpCallSigner.newRoot());
        jdbc.update("UPDATE agent_execution SET parent_execution_id = ? WHERE id = ?", parent.id(), child.id());
        assertThat(undo(memory.id()).text()).isEqualTo(unasked.text());
        assertThat(status(memory.id())).isEqualTo(MemoryStatus.FORGOTTEN);

        assertThat(undo(merged).error()).isFalse();
        assertRestored(old);
    }


    @Test
    @DisplayName("같은 합치기를 동시에 두 번 되돌리면 한 번만 되돌아가고 다른 호출은 이미 되돌렸다고 답한다")
    void undoesOnceWhenCalledTwiceAtOnce() throws Exception {
        Memory old = document("trip-a", "여행 메모", "부산 여행");
        Long merged = merge("trip-b", "여행", old);
        CountDownLatch bothRead = new CountDownLatch(2);
        Answer<?> repositoryAnswer = mockingDetails(memoryRepository).getMockCreationSettings().getDefaultAnswer();
        // 두 호출이 모두 되돌리지 않은 기록과 합친 문서를 읽은 뒤에 되돌리기를 시작한다
        doAnswer(invocation -> {
            Object found = repositoryAnswer.answer(invocation);
            bothRead.countDown();
            bothRead.await(20, TimeUnit.SECONDS);
            return found;
        }).when(memoryRepository).findById(eq(merged));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ToolAnswer> first = pool.submit(() -> undo(merged));
            Future<ToolAnswer> second = pool.submit(() -> undo(merged));
            List<String> answers = List.of(first.get(30, TimeUnit.SECONDS).text(), second.get(30, TimeUnit.SECONDS).text());

            assertThat(answers).filteredOn(answer -> answer.contains("합치기를 되돌렸다")).hasSize(1);
            assertThat(answers).filteredOn(answer -> answer.contains("이미 되돌린 것이다")).hasSize(1);
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }
        assertRestored(old);
        assertThat(memoryRepository.findById(merged)).isEmpty();
    }


    @Test
    @DisplayName("다른 사용자의 합치기, 없는 번호, 합치지 않은 기억은 모두 같은 응답이고 바꾸지 않는다")
    void treatsOthersAsMissing() throws Exception {
        Memory old = document("trip-a", "여행 메모", "부산 여행");
        Long merged = merge("trip-b", "여행", old);
        Memory plain = document("fruit", "과일", "사과");
        String missing = undo(999_999_999L).text();
        assertThat(missing).contains("되돌릴 합치기나 지우기가 없다");
        assertThat(undo(plain.id()).text()).isEqualTo(missing);

        startRun(mom);
        assertThat(undo(merged).text()).isEqualTo(missing);
        assertThat(status(merged)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(status(old.id())).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(undo(null).invalidArguments()).isTrue();
    }


    @Test
    @DisplayName("memory_search 결과는 되돌릴 수 있는 합치기로 만든 문서에만 undoUntil 을 준다")
    void searchShowsUndoUntil() throws Exception {
        Long merged = merge("trip-b", "합성표식 여행", document("trip-a", "여행 메모", "부산 여행"));
        Memory plain = document("fruit", "합성표식 과일", "사과");

        String found = send("memory_search", new SearchCall("합성표식")).text();
        JsonNode items = json.readTree(found.substring(found.indexOf('{'), found.lastIndexOf('}') + 1)).path("items");

        assertThat(items.size()).isEqualTo(2);
        for (JsonNode item : items) {
            assertThat(item.has("undoUntil")).isEqualTo(item.path("id").asLong() == merged);
        }
        assertThat(items.valueStream().map(item -> item.path("id").asLong())).contains(plain.id());
    }


    @Test
    @DisplayName("하루 정리는 그 실행의 영역 안의 합치기만 되돌린다")
    void organizeStaysInItsAreas() throws Exception {
        Memory old = document("trip-a", "여행 메모", "부산 여행");
        Long merged = merge("trip-b", "여행", old);
        ProactiveCheck check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), CheckTrigger.MEMORY_ORGANIZE, false, clock.instant());
        check.recordTargetCollections(List.of("health"));
        check.attachRoot(run.id(), null);
        ProactiveCheck saved = checks.save(check);
        try {
            assertThat(undo(merged).text()).contains("되돌릴 합치기나 지우기가 없다");
            assertThat(status(old.id())).isEqualTo(MemoryStatus.FORGOTTEN);
        } finally {
            checks.delete(saved);
        }
    }


    private void startRun(AppUser user) {
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, user.id(), conversation.id(), PROFILE, root);
    }


    /** 이 실행을 사람이 보낸 글의 답으로 만든다. 그 글은 지우기보다 앞서 보낸 것이다. */
    private void asked() {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "기억을 정리해 줘", clock.instant().minusSeconds(60)));
        questions.link(run.id(), question.id());
    }


    private Memory document(String key, String title, String content) {
        return memories.createDocument(current(dad), "core", key, title, content);
    }


    /** 비서가 부르는 것과 같은 도구로 합치고 새 문서의 번호를 낸다. */
    private Long merge(String key, String title, Memory... olds) throws Exception {
        WriteCall arguments = new WriteCall(null, key, "core", title, title + " 을 하나로 모은 본문", Stream.of(olds).map(Memory::id).toList());
        ToolAnswer result = send("knowledge_write", arguments);
        assertThat(result.error()).as(result.text()).isFalse();
        return memoryRepository.findAll().stream().filter(row -> title.equals(row.title())).findFirst().orElseThrow().id();
    }


    private void assertRestored(Memory before) {
        Memory now = memoryRepository.findById(before.id()).orElseThrow();
        assertThat(now.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(now.content()).isEqualTo(before.content());
        assertThat(now.documentKey()).isEqualTo(before.documentKey());
    }


    private MemoryStatus status(Long id) {
        return memoryRepository.findById(id).orElseThrow().status();
    }


    private ToolAnswer undo(Long memoryId) throws Exception {
        return send("memory_undo", new UndoCall(memoryId));
    }


    private ToolAnswer send(String tool, Record arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", json.valueToTree(arguments));
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(request.toString(), token, root)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        JsonNode result = body.path("result");
        McpToolResultShape.assertCallToolResult(tool, result);
        return new ToolAnswer(result.path("content").get(0).path("text").asString(), result.path("isError").asBoolean(), McpInvalidParams.is(body));
    }


    private void clean() {
        captures.deleteAll();
        memoryRepository.deleteAll();
        jdbc.update("UPDATE agent_execution SET parent_execution_id = NULL WHERE profile_name = ?", PROFILE);
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    /** {@code memory_undo} 의 인자다. 번호가 null 이면 칸을 뺀다. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record UndoCall(Long memoryId) {
    }

    /** {@code knowledge_write} 의 인자 가운데 이 테스트가 쓰는 칸이다. null 인 칸은 뺀다. */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record WriteCall(Long memoryId, String documentKey, String collection, String title, String content, List<Long> replaces) {
    }

    /** {@code memory_search} 의 인자다. */
    private record SearchCall(String query) {
    }

    /** 도구가 돌려준 결과에서 이 테스트가 보는 값이다. */
    private record ToolAnswer(String text, boolean error, boolean invalidArguments) {
    }
}
