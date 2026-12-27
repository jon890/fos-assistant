package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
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
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 새 기억과 새 지식 문서를 만들기 전에 비슷한 쓰는 중 주제 문서를 찾아 돌려보내는지 확인한다
 * (docs/features/memory/memory-capture-rules/spec.md 의 REQ3).
 */
@BackendIntegrationTest
class McpMemorySimilarTest {
    private static final String PROFILE = "mcp-memory-similar";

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
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private String token;
    private String root;
    private Long conversationId;


    @BeforeEach
    void setUp() {
        clear();
        dad = users.save(AppUser.of("mcp-similar-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.ADMIN));
        token = tokens.issue(PROFILE, "similar").rawToken();
        Agent agent = McpCallSigner.agentFor(agents, PROFILE);
        conversationId = conversations.save(Conversation.startedBy(dad.id(), "비슷한 주제 검사", agent.id(), Instant.now())).id();
        newTurn();
    }


    @AfterEach
    void tearDown() {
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


    @Test
    @DisplayName("같은 주제의 지식 문서가 있으면 새 문서를 만들지 않고 번호와 주제를 돌려준다")
    void returnsSimilarDocumentInsteadOfCreating() throws Exception {
        Long moving = created(call("knowledge_write", write("moving", "이사 준비", "다음 달 15일까지 판교로 이사 준비")));
        newTurn();

        String result = text(call("knowledge_write", write("moving-2027", "이사 준비 일정", "이사 준비는 15일까지 끝낸다")));

        assertThat(result).startsWith("saved=false status=similar_found\n").contains("번호 " + moving).contains("이사 준비");
        assertThat(own()).hasSize(1);
    }


    @Test
    @DisplayName("같은 답에서 같은 문서로 돌려보낸 뒤 다시 부르면 문구가 달라도 만든다")
    void createsWhenOnlyShownDocumentMatchesAgain() throws Exception {
        created(call("knowledge_write", write("moving", "이사 준비", "다음 달 15일까지 판교로 이사 준비")));
        newTurn();
        assertThat(text(call("knowledge_write", write("moving-2027", "이사 준비 일정", "이사 준비는 15일까지 끝낸다"))))
            .startsWith("saved=false status=similar_found\n");

        String again = text(call("knowledge_write", write("moving-boxes", "이사 준비 짐", "이사 준비로 짐 상자를 산다")));

        assertThat(again).startsWith("saved=true status=created");
        assertThat(own()).hasSize(2);
    }


    @Test
    @DisplayName("같은 답에서 다른 문서가 새로 걸리면 다시 돌려보낸다")
    void refusesAgainWhenAnotherDocumentMatches() throws Exception {
        created(call("knowledge_write", write("moving", "이사 준비", "다음 달 판교로 이사")));
        newTurn();
        Long food = created(call("memory_remember", remember("음식 선호", "매운 음식을 못 먹는다")));
        newTurn();
        assertThat(text(call("knowledge_write", write("moving-2027", "이사 준비 일정", "판교 이사 일정")))).startsWith("saved=false status=similar_found\n");

        String second = text(call("memory_remember", remember("음식 취향", "매운 음식은 못 먹고 순한 음식을 좋아한다")));

        assertThat(second).startsWith("saved=false status=similar_found\n").contains("번호 " + food).contains("memory_remember 로 고친다");
    }


    @Test
    @DisplayName("memory_remember 의 새 기억도 지식 문서와 기억을 함께 보고 돌려보낸다")
    void rememberSeesKnowledgeDocuments() throws Exception {
        Long moving = created(call("knowledge_write", write("moving", "이사 준비", "다음 달 판교로 이사")));
        newTurn();

        String result = text(call("memory_remember", remember("판교 이사", "다음 달 판교로 이사한다")));

        assertThat(result).startsWith("saved=false status=similar_found\n").contains("번호 " + moving).contains("(문서 knowledge, knowledge_write 로 고친다)");
    }


    @Test
    @DisplayName("memory_id 로 고치기와 replaces 가 있는 합치기는 비슷한 주제를 보지 않는다")
    void skipsUpdatesAndMerges() throws Exception {
        Long food = created(call("memory_remember", remember("음식 선호", "매운 음식을 못 먹는다")));
        newTurn();

        assertThat(text(call("memory_remember", remember("음식 선호", "매운 음식과 땅콩을 못 먹는다").put("memory_id", food))))
            .startsWith("saved=true status=updated");
        ObjectNode merge = remember("음식 선호 정리", "매운 음식과 땅콩을 못 먹는다");
        merge.putArray("replaces").add(food);
        assertThat(text(call("memory_remember", merge))).startsWith("saved=true status=created");
    }


    @Test
    @DisplayName("똑같은 글을 다시 기억하면 돌려보내지 않고 이미 기억한다고 답한다")
    void sameTextIsAlreadyKnown() throws Exception {
        created(call("memory_remember", remember("음식 선호", "매운 음식을 못 먹는다")));
        newTurn();

        assertThat(text(call("memory_remember", remember("음식 선호", "매운 음식을 못 먹는다")))).startsWith("saved=true status=already_saved");
    }


    @Test
    @DisplayName("보관한 문서는 비슷한 주제로 보지 않는다")
    void ignoresArchivedTopics() throws Exception {
        Long moving = created(call("knowledge_write", write("moving", "이사 준비", "다음 달 판교로 이사")));
        call("knowledge_archive", json.createObjectNode().put("memory_id", moving));
        newTurn();

        assertThat(text(call("knowledge_write", write("moving-2027", "이사 준비 일정", "판교 이사 일정")))).startsWith("saved=true status=created");
    }


    @Test
    @DisplayName("비슷한 주제의 일반 문서가 있어도 next-step- key 의 습관 문서는 첫 호출에서 새로 만들어진다")
    void habitIsNotReturnedToOrdinaryDocument() throws Exception {
        created(call("knowledge_write", write("accountbook", "가계부 등록 기준", "구매 뒤 가계부 등록은 생활비로 분류한다")));
        newTurn();
        // 대조: 같은 글을 일반 key 로 쓰면 그 문서로 돌려보낸다
        assertThat(text(call("knowledge_write", write("accountbook-after", "가계부 등록 습관", "구매 뒤 가계부 등록을 제안한다"))))
            .startsWith("saved=false status=similar_found\n");
        newTurn();

        String result = text(call("knowledge_write", write("next-step-purchase-accountbook", "가계부 등록 습관", "구매 뒤 가계부 등록을 제안한다")));

        assertThat(result).startsWith("saved=true status=created");
        assertThat(own()).hasSize(2);
    }


    @Test
    @DisplayName("비슷한 습관 문서가 있으면 새 next-step- 문서는 그 번호로 돌려보낸다")
    void habitIsReturnedToSimilarHabit() throws Exception {
        Long habit = created(call("knowledge_write", write("next-step-purchase-accountbook", "가계부 등록 습관", "구매 뒤 가계부 등록을 제안한다")));
        newTurn();

        String result = text(call("knowledge_write", write("next-step-order-accountbook", "가계부 등록 제안", "구매 뒤 가계부 등록을 제안한다")));

        assertThat(result).startsWith("saved=false status=similar_found\n").contains("번호 " + habit);
    }


    @Test
    @DisplayName("비슷한 것이 습관 문서뿐이면 일반 지식 문서와 기억은 돌려보내지 않고 만든다")
    void ordinaryWritesIgnoreHabits() throws Exception {
        created(call("knowledge_write", write("next-step-purchase-accountbook", "가계부 등록 습관", "구매 뒤 가계부 등록을 제안한다")));
        newTurn();

        assertThat(text(call("knowledge_write", write("accountbook", "가계부 등록 기준", "구매 뒤 가계부 등록은 생활비로 분류한다"))))
            .startsWith("saved=true status=created");
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ? AND document_key = 'accountbook'", dad.id());
        newTurn();
        assertThat(text(call("memory_remember", remember("가계부 분류 취향", "구매 뒤 가계부 등록은 생활비로 분류한다")))).startsWith("saved=true status=created");
    }


    @Test
    @DisplayName("묶음은 묶음하고만 비교한다. 비슷한 일반 문서와 습관 문서로는 돌려보내지 않고, 비슷한 묶음은 번호와 제목을 알린 뒤 다시 부르면 만든다")
    void linkedRecordComparesOnlyWithLinkedRecords() throws Exception {
        created(call("knowledge_write", write("movie-taste", "영화 별빛 항해 예매", "영화 별빛 항해 예매를 좋아한다")));
        created(call("knowledge_write", write("next-step-movie", "영화 별빛 항해 예매 습관", "영화 별빛 항해 예매 뒤 장부에 적는다")));
        newTurn();
        Long first = created(call("knowledge_write", write("linked-record-movie-1", "딸린 기록: 영화 별빛 항해(12월 26일 예매)", "영화 별빛 항해 예매 15시")));
        newTurn();

        ObjectNode another = write("linked-record-movie-2", "딸린 기록: 영화 별빛 항해(12월 28일 예매)", "영화 별빛 항해 예매 19시");
        assertThat(text(call("knowledge_write", another))).startsWith("saved=false status=similar_found\n").contains("번호 " + first + " ", "12월 26일 예매");
        assertThat(text(call("knowledge_write", another))).startsWith("saved=true status=created");
        assertThat(own()).hasSize(4);
    }


    @Test
    @DisplayName("비슷한 것이 묶음뿐이면 일반 지식 문서와 기억, 습관 문서는 돌려보내지 않고 만든다")
    void otherWritesIgnoreLinkedRecords() throws Exception {
        created(call("knowledge_write", write("linked-record-movie-1", "딸린 기록: 영화 별빛 항해 예매", "영화 별빛 항해 예매 15시")));
        for (ObjectNode other : List.of(write("movie-taste", "영화 별빛 항해 예매", "영화 별빛 항해 예매를 좋아한다"),
            write("next-step-movie", "영화 별빛 항해 예매 습관", "영화 별빛 항해 예매 뒤 장부에 적는다"))) {
            newTurn();
            assertThat(text(call("knowledge_write", other))).startsWith("saved=true status=created");
        }
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ? AND document_key = 'movie-taste'", dad.id());
        newTurn();
        assertThat(text(call("memory_remember", remember("영화 별빛 항해 취향", "영화 별빛 항해 예매를 좋아한다")))).startsWith("saved=true status=created");
    }


    @Test
    @DisplayName("사람이 시작한 실행이 replaces 로 묶음을 주면 새 문서는 만들고 묶음은 대신하지 못한 번호로 알린다")
    void linkedRecordIsNeverReplaced() throws Exception {
        Long linked = created(call("knowledge_write", write("linked-record-movie-1", "딸린 기록: 영화 별빛 항해 예매", "영화 별빛 항해 예매 15시")));
        ObjectNode document = write("linked-record-movies", "딸린 기록: 영화 모음", "영화 예매 모음");
        document.putArray("replaces").add(linked);
        ObjectNode memory = remember("영화 예매 모음", "영화 예매 모음");
        memory.putArray("replaces").add(linked);
        ObjectNode sameKey = write("linked-record-movie-1", "딸린 기록: 새 영화", "새 영화 예매");
        sameKey.putArray("replaces").add(linked);

        assertThat(text(call("knowledge_write", document))).startsWith("saved=true status=created").contains(" not_replaced=" + linked + "\n");
        assertThat(text(call("memory_remember", memory))).startsWith("saved=true status=created").contains(" not_replaced=" + linked + "\n");
        assertThat(call("knowledge_write", sameKey).path("isError").asBoolean()).as("key 도 넘겨주지 않는다").isTrue();

        Memory kept = memories.findById(linked).orElseThrow();
        assertThat(kept.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(kept.documentKey()).isEqualTo("linked-record-movie-1");
        assertThat(kept.content()).isEqualTo("영화 별빛 항해 예매 15시");
    }


    @ParameterizedTest
    @ValueSource(strings = {"linked-record-movie", "next-step-movie"})
    @DisplayName("제목과 본문이 똑같아도 묶음이나 습관 문서는 일반 문서와 서로 이미 저장된 글로 보지 않고, 같은 종류끼리는 already_saved 다")
    void sameTextDoesNotMixKinds(String kindKey) throws Exception {
        Long plain = created(call("knowledge_write", write("movie", "영화 별빛 항해 예매", "15시, 19,000원")));
        newTurn();
        Long special = created(call("knowledge_write", write(kindKey, "영화 별빛 항해 예매", "15시, 19,000원")));
        assertThat(special).isNotEqualTo(plain);

        for (String key : List.of(kindKey, kindKey + "-2")) {
            newTurn();
            assertThat(text(call("knowledge_write", write(key, "영화 별빛 항해 예매", "15시, 19,000원"))))
                .startsWith("saved=true status=already_saved memory_id=" + special + "\n");
        }
        newTurn();
        assertThat(text(call("memory_remember", remember("영화 별빛 항해 예매", "15시, 19,000원"))))
            .startsWith("saved=true status=already_saved memory_id=" + plain + "\n");
        assertThat(own()).extracting(Memory::id).containsExactlyInAnyOrder(plain, special);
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


    /** 새로 남긴 결과의 번호다. 결과 글 끝의 번호를 읽지 않고 가장 최근 줄로 찾는다. */
    private Long created(JsonNode result) {
        assertThat(text(result)).doesNotStartWith("saved=false");
        return own().stream().map(Memory::id).max(Long::compare).orElseThrow();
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
