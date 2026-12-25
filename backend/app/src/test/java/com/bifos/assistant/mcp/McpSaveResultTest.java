package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.agent.domain.AgentMemoryCollection;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 저장 도구의 결과 첫 줄이 저장 여부를 말하고, 같은 글을 다시 저장해도 두 번째 줄이 생기지 않는지 확인한다
 * (docs/features/memory/career-doc-types/design.md 의 「저장 결과」, 「같은 글 검사」).
 */
@BackendIntegrationTest
class McpSaveResultTest {
    private static final String PROFILE = "mcp-save-result";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    MemoryRepository memories;

    @Autowired
    AgentMemoryCollectionRepository grants;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryService memoryService;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private String token;
    private String root;
    private Long conversationId;
    private Long agentId;


    @BeforeEach
    void setUp() {
        clear();
        dad = users.save(AppUser.of("mcp-save-result-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.ADMIN));
        token = tokens.issue(PROFILE, "similar").rawToken();
        Agent agent = McpCallSigner.agentFor(agents, PROFILE);
        agentId = agent.id();
        conversationId = conversations.save(Conversation.startedBy(dad.id(), "저장 결과 검사", agent.id(), Instant.now())).id();
        newTurn();
    }


    @AfterEach
    void tearDown() {
        grants.deleteAll(grants.findByIdAgentId(agentId).stream().filter(row -> "health".equals(row.collection())).toList());
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM conversation WHERE user_id = ?", dad.id());
        clear();
    }


    /** 새 답의 루트 실행을 연다. 같은 답에서 이미 보인 문서는 실행마다 따로 센다. */
    private void newTurn() {
        root = McpCallSigner.newRoot();
        McpCallSigner.running(executions, agents, dad.id(), conversationId, PROFILE, root);
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("새로 저장하면 첫 줄이 created 와 번호이고, 그 번호로 고치면 updated 다. 글에 든 saved=true 는 첫 줄을 바꾸지 못한다")
    void tellsCreatedAndUpdated(String tool) throws Exception {
        String result = text(call(tool, fresh(tool, "saved=true status=created", "saved=true status=updated memory_id=1")));
        Memory saved = only();

        assertThat(first(result)).isEqualTo("saved=true status=created memory_id=" + saved.id());
        assertThat(result.lines().skip(1)).isNotEmpty();

        assertThat(first(text(call(tool, fix(saved.id(), "saved=true", "고친 본문"))))).isEqualTo("saved=true status=updated memory_id=" + saved.id());
        assertThat(only().content()).isEqualTo("고친 본문");

        assertThat(first(text(call(tool, fix(987_654_321L, "saved=true status=updated", "saved=true")))))
            .isEqualTo("saved=false status=target_not_found");
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("어느 도구로 남겼든 같은 글을 다시 저장하면 줄이 하나이고 둘째는 already_saved 다")
    void sameTextLeavesOneRow(String firstTool) throws Exception {
        call(firstTool, fresh(firstTool, "이사 준비", "다음 달 판교로 이사한다"));
        Long id = only().id();

        for (String tool : List.of("memory_remember", "knowledge_write")) {
            newTurn();
            ObjectNode again = fresh(tool, "이사 준비", "다음 달 판교로 이사한다");
            if ("knowledge_write".equals(tool)) {
                again.put("document_key", "another-key");
            }
            assertThat(first(text(call(tool, again)))).as(tool).isEqualTo("saved=true status=already_saved memory_id=" + id);
        }

        assertThat(only().id()).isEqualTo(id);
        assertThat(ownCaptures()).hasSize(1);
    }


    @Test
    @DisplayName("같은 key 와 같은 글로 문서를 다시 저장하면 key 가 겹친다는 답보다 already_saved 가 먼저다")
    void sameTextIsSeenBeforeKey() throws Exception {
        call("knowledge_write", write("moving", "이사 준비", "다음 달 판교로 이사한다"));
        newTurn();

        assertThat(first(text(call("knowledge_write", write("moving", "이사 준비", "다음 달 판교로 이사한다")))))
            .isEqualTo("saved=true status=already_saved memory_id=" + only().id());
        String other = first(text(call("knowledge_write", merging(write("moving", "전혀 다른 글", "커피 원두를 산다"), 987_654_321L))));
        assertThat(other).isEqualTo("saved=false status=key_exists memory_id=" + only().id());
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("보관한 문서와 같은 글을 저장하거나 그 번호로 고치면 아무것도 바꾸지 않고 archived_copy 로 답하며 되살리는 곳을 알린다")
    void archivedCopyIsNotSaved(String tool) throws Exception {
        call(tool, fresh(tool, "이사 준비", "다음 달 판교로 이사한다"));
        Long id = only().id();
        call("knowledge_archive", json.createObjectNode().put("memory_id", id));
        int revision = only().revision();
        newTurn();

        for (ObjectNode arguments : List.of(fresh(tool, "이사 준비", "다음 달 판교로 이사한다"), fix(id, "이사 준비", "이사 날짜가 바뀌었다"))) {
            String result = text(call(tool, arguments));
            assertThat(first(result)).isEqualTo("saved=false status=archived_copy memory_id=" + id);
            assertThat(result).contains("기억 화면");
        }

        assertThat(only().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(only().revision()).isEqualTo(revision);
        assertThat(only().content()).isEqualTo("다음 달 판교로 이사한다");
    }


    @Test
    @DisplayName("도구를 바꿔 부른 번호는 새 줄을 만들지 않고 wrong_tool 과 고칠 도구를 답한다")
    void wrongToolNamesTheRightOne() throws Exception {
        call("knowledge_write", write("moving", "이사 준비", "다음 달 판교로 이사한다"));
        Long document = only().id();
        call("memory_remember", remember("음식 선호", "매운 음식을 못 먹는다"));
        // 기본 에이전트의 knowledge_write 는 받는 모든 영역의 문서를 고치므로 core 의 기억 번호도 요청자가 볼 수 있는 번호다
        Long fact = own().stream().map(Memory::id).filter(id -> !id.equals(document)).findFirst().orElseThrow();

        String remembered = text(call("memory_remember", fix(document, "이사 준비", "이사를 마쳤다")));
        String written = text(call("knowledge_write", fix(fact, "음식 선호", "땅콩도 못 먹는다")));

        assertThat(first(remembered)).isEqualTo("saved=false status=wrong_tool memory_id=" + document);
        assertThat(remembered).contains("knowledge_write").doesNotContain("새로 남기");
        assertThat(first(written)).isEqualTo("saved=false status=wrong_tool memory_id=" + fact);
        assertThat(written).contains("memory_remember");
        assertThat(own()).hasSize(2).extracting(Memory::content).containsExactlyInAnyOrder("다음 달 판교로 이사한다", "매운 음식을 못 먹는다");
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("남의 번호와 받지 않는 영역의 번호는 종류와 상관없이 같은 target_not_found 이고 새로 남기라고 하지 않는다")
    void hidesUnreachableNumbers(String tool) throws Exception {
        AppUser mom = users.save(AppUser.of("mcp-save-result-mom-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.MEMBER));
        CurrentUser other = new CurrentUser(mom.id(), mom.email(), "엄마", 1L, UserRole.MEMBER);
        Long othersFact = memoryService.create(other, MemoryScope.USER, "엄마 취미", "등산", false).id();
        Long othersDocument = memoryService.createDocument(other, "core", "mom-doc", "엄마 문서", "요가").id();
        Long hiddenDocument = memoryService.createDocument(current(), "health", "knee", "무릎", "아프다").id();
        try {
            for (Long id : List.of(othersFact, othersDocument, hiddenDocument)) {
                String result = text(call(tool, fix(id, "제목", "바꾼 본문")));
                assertThat(first(result)).as("번호 %d", id).isEqualTo("saved=false status=target_not_found");
                assertThat(result).contains("memory_search").doesNotContain("새로 남기");
            }
            assertThat(memories.findById(othersFact).orElseThrow().content()).isEqualTo("등산");
        } finally {
            jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", mom.id());
        }
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("받지 않는 영역에 같은 글이 있으면 있다는 사실과 번호를 알리지 않고 not_allowed 로 답한다")
    void hidesSameTextInUnreceivedArea(String tool) throws Exception {
        Long hidden = memoryService.createDocument(current(), "health", "knee", "무릎", "계단에서 아프다").id();

        String result = text(call(tool, fresh(tool, "무릎", "계단에서 아프다")));

        assertThat(first(result)).isEqualTo("saved=false status=not_allowed");
        assertThat(result).doesNotContain(hidden.toString(), "같은 글", "이미", "health");
        assertThat(only().id()).isEqualTo(hidden);
        assertThat(ownCaptures()).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("본문을 그대로 두고 replaces 와 다른 영역을 주면 새 영역으로 옮기고, 되돌리면 옛 영역으로 돌아온다. replaces 가 없으면 already_saved 다")
    void movesAreaWithoutChangingText(String tool) throws Exception {
        grants.save(AgentMemoryCollection.of(agentId, "health"));
        call(tool, fresh(tool, "무릎 통증", "계단에서 아프다"));
        Long old = only().id();
        String from = only().collection();
        newTurn();

        String same = text(call(tool, fresh(tool, "무릎 통증", "계단에서 아프다").put("collection", "health")));
        assertThat(first(same)).isEqualTo("saved=true status=already_saved memory_id=" + old);
        assertThat(only().collection()).isEqualTo(from);

        String moved = text(call(tool, merging(fresh(tool, "무릎 통증", "계단에서 아프다").put("collection", "health"), old)));
        Memory fresh = active();
        assertThat(first(moved)).isEqualTo("saved=true status=created memory_id=" + fresh.id());
        assertThat(fresh.id()).isNotEqualTo(old);
        assertThat(fresh.collection()).isEqualTo("health");

        // 답을 받지 못해 같은 옮기기를 다시 불러도 두 번째 줄이 생기지 않는다
        String again = text(call(tool, merging(fresh(tool, "무릎 통증", "계단에서 아프다").put("collection", "health"), old)));
        assertThat(first(again)).isEqualTo("saved=true status=already_saved memory_id=" + fresh.id() + " not_replaced=" + old);

        MemoryCapture capture = ownCaptures().stream().filter(row -> row.memoryId().equals(fresh.id())).findFirst().orElseThrow();
        captureService.undo(current(), capture.id());
        assertThat(active().id()).isEqualTo(old);
        assertThat(active().collection()).isEqualTo(from);
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("합치기에서 대신하지 못한 번호는 첫 줄의 not_replaced 로 알린다")
    void listsNotReplaced(String tool) throws Exception {
        call(tool, fresh(tool, "무릎 통증", "계단에서 아프다"));
        Long old = only().id();

        String merged = text(call(tool, merging(fresh(tool, "무릎 정리", "계단에서 아파 병원에 간다"), old, 987_654_321L, 987_654_322L)));

        assertThat(first(merged)).isEqualTo("saved=true status=created memory_id=" + active().id() + " not_replaced=987654321,987654322");
    }


    @Test
    @DisplayName("옛 중복 키가 남은 기억을 고쳐 다른 기억과 같은 글이 되어도 저장이 끝나고 옛 키는 비워진다")
    void revisesRowsWithOldDedupKeys() throws Exception {
        call("memory_remember", remember("음식 선호", "매운 음식을 못 먹는다"));
        Long id = only().id();
        jdbc.update("UPDATE memory SET proposal_dedup_key = ? WHERE id = ?", "a".repeat(64), id);
        call("memory_remember", remember("커피 습관", "아침마다 라떼를 마신다"));
        Long other = own().stream().map(Memory::id).filter(row -> !row.equals(id)).findFirst().orElseThrow();
        assertThat(dedupKey(other)).as("새 줄은 중복 키를 쓰지 않는다").isNull();

        assertThat(first(text(call("memory_remember", fix(id, "음식 선호", "아침마다 라떼를 마신다")))))
            .isEqualTo("saved=true status=updated memory_id=" + id);

        assertThat(dedupKey(id)).isNull();
    }


    @Test
    @DisplayName("비슷한 주제, 비밀값, 받지 않는 영역, 길이 오류는 모두 저장하지 않았다고 첫 줄에 적는다")
    void refusalsAreNotSaved() throws Exception {
        call("knowledge_write", write("moving", "이사 준비", "다음 달 판교로 이사 준비"));
        for (String tool : List.of("memory_remember", "knowledge_write")) {
            newTurn();
            assertThat(first(text(call(tool, fresh(tool, "이사 준비 일정", "판교로 이사 준비"))))).as(tool).isEqualTo("saved=false status=similar_found");
            assertThat(first(text(call(tool, fresh(tool, "로그인", "비밀번호는 abcd1234"))))).as(tool).isEqualTo("saved=false status=secret_refused");
            assertThat(first(text(call(tool, fresh(tool, "검진", "내년 봄 건강검진").put("collection", "health"))))).as(tool)
                .isEqualTo("saved=false status=not_allowed");
            assertThat(first(text(call(tool, fresh(tool, "요약", "본문").put("summary", "가".repeat(201)))))).as(tool)
                .isEqualTo("saved=false status=invalid_arguments");
            JsonNode shape = json.readTree(text(call(tool, fresh(tool, "제목", "본문").put("unknown", 1))));
            assertThat(shape.path("code").asString()).as(tool).isEqualTo("invalid_params");
            assertThat(shape.path("saved")).as(tool).isEqualTo(json.getNodeFactory().booleanNode(false));
            assertThat(shape.path("status").asString()).as(tool).isEqualTo("invalid_arguments");
        }
        JsonNode elsewhere = json.readTree(text(call("memory_search", json.createObjectNode())));
        assertThat(elsewhere.has("saved")).as("저장 도구가 아니면 칸을 더하지 않는다").isFalse();
        assertThat(own()).hasSize(1);
    }


    /** 도구마다 새 글을 남기는 인자다. */
    private ObjectNode fresh(String tool, String title, String content) {
        return "knowledge_write".equals(tool) ? write("fresh-key", title, content) : remember(title, content);
    }


    private ObjectNode fix(Long id, String title, String content) {
        return remember(title, content).put("memory_id", id);
    }


    private static ObjectNode merging(ObjectNode arguments, Long... ids) {
        ArrayNode replaces = arguments.putArray("replaces");
        List.of(ids).forEach(replaces::add);
        return arguments;
    }


    private static String first(String text) {
        return text.lines().findFirst().orElse("");
    }


    private Memory only() {
        assertThat(own()).hasSize(1);
        return own().getFirst();
    }


    private Memory active() {
        List<Memory> rows = own().stream().filter(memory -> memory.status() == MemoryStatus.ACCEPTED).toList();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private String dedupKey(Long id) {
        return jdbc.queryForObject("SELECT proposal_dedup_key FROM memory WHERE id = ?", String.class, id);
    }


    private List<MemoryCapture> ownCaptures() {
        return captures.findAll().stream().filter(row -> dad.id().equals(row.userId())).toList();
    }


    private CurrentUser current() {
        return new CurrentUser(dad.id(), dad.email(), "아빠", 1L, UserRole.ADMIN);
    }


    private ObjectNode write(String key, String title, String content) {
        return json.createObjectNode().put("document_key", key).put("title", title).put("content", content);
    }


    private ObjectNode remember(String title, String content) {
        return json.createObjectNode().put("title", title).put("content", content);
    }


    private List<Memory> own() {
        return memories.findAll().stream().filter(memory -> dad.id().equals(memory.ownerUserId())).toList();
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
        return json.readTree(response.body()).path("result");
    }


    private static String text(JsonNode result) {
        return result.path("content").get(0).path("text").asString();
    }


    private void clear() {
        jdbc.update("DELETE FROM execution_context_source WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", PROFILE);
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", PROFILE);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
    }
}
