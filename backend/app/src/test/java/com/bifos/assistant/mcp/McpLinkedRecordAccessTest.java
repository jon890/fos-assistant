package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.infra.repository.ResultDeliveryRepository;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.ContextItem;
import com.bifos.assistant.context.application.dto.ContextSource;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 예매와 딸린 기록을 묶은 문서를 누가 다루는지 실제 HTTP 경계와 문맥 조립에서 본다(docs/features/proactive/linked-change/design.md 의 「누구의 것인가」 와 「사람이 없는
 * 실행」). 모든 값은 합성이다.
 */
@BackendIntegrationTest
class McpLinkedRecordAccessTest {
    private static final String PROFILE = "mcp-linked-record";
    private static final String LINKED_KEY = "linked-record-movie-20261226";
    private static final String LINKED_BODY = "영화 별빛 항해 15시, 장부에 19,000원이 있다";
    private static final String MERGED_BODY = "영화 별빛 항해 15시, 장부에 19,000원이 있고 달력에 15시 일정이 있다";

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
    ContextAssembler assembler;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    ResultDeliveryRepository deliveries;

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
    private Memory linked;


    @BeforeEach
    void setUp() {
        clear();
        dad = users.save(AppUser.of("mcp-linked-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.MEMBER));
        mom = users.save(AppUser.of("mcp-linked-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.MEMBER));
        token = tokens.issue(PROFILE, "linked").rawToken();
        conversation = conversations.save(
            Conversation.startedBy(dad.id(), "예매 대화", McpCallSigner.agentFor(agents, PROFILE).id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        linked = memoryService.createDocument(currentDad(), "knowledge", LINKED_KEY, "딸린 기록: 영화 별빛 항해(2026-12-26 15:00 예매)", LINKED_BODY);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id IN (?, ?)", dad.id(), mom.id());
        jdbc.update("DELETE FROM memory_capture WHERE user_id IN (?, ?)", dad.id(), mom.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id IN (?, ?)", dad.id(), mom.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id IN (?, ?)", dad.id(), mom.id());
        jdbc.update("DELETE FROM result_delivery WHERE conversation_id = ?", conversation.id());
        jdbc.update("UPDATE agent_execution SET subtask_id = NULL WHERE conversation_id = ?", conversation.id());
        jdbc.update("DELETE FROM delegated_subtask WHERE conversation_id = ?", conversation.id());
        jdbc.update("DELETE FROM chat_message WHERE conversation_id = ?", conversation.id());
        jdbc.update("DELETE FROM conversation WHERE user_id = ?", dad.id());
        clear();
    }


    @Test
    @DisplayName("사람이 시작한 실행은 묶음을 새로 쓰고 찾고 읽고 고치고 보관한다")
    void humanRunHandlesLinkedRecord() throws Exception {
        origin(false);

        assertThat(text(write("linked-record-train"))).startsWith("saved=true status=created");
        assertThat(text(search())).contains("\"id\":" + linked.id());
        assertThat(text(read(linked))).contains(LINKED_BODY);
        assertThat(isError(rewrite(linked, "영화 별빛 항해 17시 15분"))).isFalse();
        assertThat(isError(archive(linked))).isFalse();
        assertThat(stored(linked).retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("사람이 시작한 실행은 묶음 둘을 새 묶음 하나로 합치고, 함께 준 다른 사용자의 묶음은 대신하지 못한 번호로만 알리고 그대로 둔다")
    void humanRunMergesOnlyOwnLinkedRecords() throws Exception {
        origin(false);
        Memory second = secondLinked();
        Memory hers = memoryService.createDocument(currentMom(), "knowledge", "linked-record-movie-mom", "딸린 기록: 영화 별빛 항해(엄마 예매)", "엄마 장부 21,000원");

        String result = text(mergeLinked("linked-record-movie-one", linked, second, hers));

        assertThat(result).startsWith("saved=true status=created").contains(" not_replaced=" + hers.id() + "\n").doesNotContain("엄마");
        assertThat(ownedBy(dad)).singleElement().satisfies(merged -> {
            assertThat(merged.documentKey()).isEqualTo("linked-record-movie-one");
            assertThat(merged.content()).isEqualTo(MERGED_BODY);
        });
        assertThat(List.of(stored(linked), stored(second))).extracting(Memory::status).containsOnly(MemoryStatus.FORGOTTEN);
        assertThat(stored(hers).status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(stored(hers).content()).isEqualTo("엄마 장부 21,000원");
    }


    @Test
    @DisplayName("사람이 시작하지 않은 실행과 하루 정리는 묶음 둘을 새 묶음으로도 합치지 못하고 둘 다 그대로 남는다")
    void unattendedRunsCannotMergeLinkedRecords() throws Exception {
        Memory second = secondLinked();

        origin(true);
        assertThat(text(mergeLinked("linked-record-movie-one", linked, second))).startsWith("saved=false status=not_allowed\n");
        assertThat(text(mergeLinked(LINKED_KEY, linked, second))).startsWith("saved=false status=not_allowed\n");

        organizeAllAreas();
        assertThat(text(mergeLinked("linked-record-movie-one", linked, second))).startsWith("saved=false status=linked_record\n");
        assertThat(text(mergeLinked(LINKED_KEY, linked, second))).startsWith("saved=false status=linked_record\n");

        assertThat(ownedBy(dad)).extracting(Memory::id).containsExactlyInAnyOrder(linked.id(), second.id());
        assertThat(stored(linked).content()).isEqualTo(LINKED_BODY);
        assertThat(stored(second).content()).isEqualTo(second.content());
    }


    @Test
    @DisplayName("사람이 시작하지 않은 실행은 묶음을 찾기, 읽기, 고치기, 보관, 합치기, 지우기로 다루지 못하고 새로 쓰지도 못한다")
    void unattendedRunCannotHandleLinkedRecord() throws Exception {
        origin(true);

        assertUntouchable(linked);
        JsonNode fresh = write("linked-record-train");
        assertThat(isError(fresh)).isTrue();
        assertThat(text(write(LINKED_KEY))).as("이미 있는 key 라는 것도 알리지 않는다").isEqualTo(text(fresh));
        assertThat(text(fresh)).startsWith("saved=false status=not_allowed\n");
        assertThat(ownedBy(dad)).extracting(Memory::documentKey).containsExactlyInAnyOrder(LINKED_KEY, "receipt-ledger");
    }


    @Test
    @DisplayName("사람이 시작한 실행의 문맥에는 묶음이 요약 구역 없이 색인의 제목으로만 있고, 사람이 시작하지 않은 실행의 문맥에는 없다")
    void contextShowsOnlyTitleToHumanRun() {
        Memory plain = memoryService.createDocument(currentDad(), "knowledge", "ledger", "장부 위치", "장부는 책상 위 파일이다");

        AssembledContext human = assembler.assemble(currentDad(), run.agentId(), null, false);
        AssembledContext unattended = assembler.assemble(currentDad(), run.agentId(), null, true);

        assertThat(refs(human, ContextSource.MEMORY_FACTS)).contains(ref(plain)).doesNotContain(ref(linked));
        assertThat(refs(human, ContextSource.MEMORY_INDEX)).contains(ref(linked));
        assertThat(human.instructions()).contains(linked.title()).doesNotContain(LINKED_BODY);
        assertThat(unattended.instructions()).contains("장부 위치").doesNotContain(linked.title());
    }


    @Test
    @DisplayName("같은 그룹의 다른 사용자의 묶음은 문맥, 검색, 목록에 없고 번호를 알아도 읽거나 고치거나 보관하거나 합치지 못한다")
    void otherUsersLinkedRecordIsInvisible() throws Exception {
        origin(false);
        Memory hers = memoryService.createDocument(currentMom(), "knowledge", "linked-record-movie-mom", "딸린 기록: 영화 별빛 항해(엄마 예매)", "엄마 장부 21,000원");

        assertUntouchable(hers);
        assertThat(assembler.assemble(currentDad(), run.agentId(), "영화 별빛 항해", false).instructions()).doesNotContain("엄마 예매");
        assertThat(memoryService.readableBy(currentDad())).extracting(Memory::id).contains(linked.id()).doesNotContain(hers.id());
        assertThat(text(write("linked-record-movie-mom"))).as("다른 사용자의 key 와 겹쳐도 알리지 않고 만든다").doesNotContain("이미 있다");
    }


    @Test
    @DisplayName("하루 정리는 자기 사용자의 묶음만 읽고 보관하며, 다른 사용자의 묶음은 읽지도 보관하지도 못한다")
    void organizeRunReadsAndArchivesOnlyOwn() throws Exception {
        organizeAllAreas();
        Memory hers = memoryService.createDocument(currentMom(), "knowledge", "linked-record-movie-mom", "딸린 기록: 영화 별빛 항해(엄마 예매)", "엄마 장부 21,000원");

        assertUntouchable(hers);
        assertThat(text(read(linked))).contains(LINKED_BODY);
        assertThat(text(rewrite(linked, "영화 별빛 항해"))).startsWith("saved=false status=linked_record\n");
        assertThat(stored(linked).content()).isEqualTo(LINKED_BODY);
        assertThat(isError(archive(linked))).isFalse();
        assertThat(stored(linked).retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("하루 정리가 맡긴 하위 실행은 묶음을 읽지도 보관하지도 못한다")
    void organizeChildCannotHandleLinkedRecord() throws Exception {
        organizeAllAreas();
        AgentExecution parent = run;
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        jdbc.update("UPDATE agent_execution SET parent_execution_id = ?, root_execution_id = ? WHERE id = ?", parent.id(), parent.id(), run.id());
        origin(true);

        assertUntouchable(linked);
    }


    @Test
    @DisplayName("묻지 말라는 말을 적은 문서는 하루 정리와 사람이 시작하지 않은 실행이 읽지도 고치지도 보관하지도 못해 멈춤이 그대로 남는다")
    void stopAllDocumentSurvives() throws Exception {
        Memory stop = memoryService.createDocument(currentDad(), "knowledge", "next-step-linked-record",
            "이어서 할 일: 예매나 구매가 바뀐 뒤 딸린 기록 맞추기", "상태: 멈춤");
        origin(true);
        assertUntouchable(stop);

        organizeAllAreas();
        assertUntouchable(stop);

        origin(false);
        assertThat(assembler.assemble(currentDad(), run.agentId(), null, false).instructions()).contains(stop.title());
    }


    @Test
    @DisplayName("사람이 시작한 일의 결과를 전하는 답은 묶음을 새로 쓰고 고치지만, 묶음을 보관하거나 옛 문서를 대신하지 못하고 다른 문서와 기억은 쓰지 못하며, 묶음만 쓸 수 있다고 알린다")
    void resultAnswerWritesOnlyLinkedRecords() throws Exception {
        deliverAskedWork();
        origin(false);
        Memory plain = memoryService.createDocument(currentDad(), "knowledge", "ledger", "장부 위치", "장부는 책상 위 파일이다");
        Memory hers = memoryService.createDocument(currentMom(), "knowledge", "linked-record-movie-mom", "딸린 기록: 엄마 영화", "엄마 장부 21,000원");

        assertThat(isError(write("linked-record-train"))).isFalse();
        assertThat(isError(rewrite(linked, "영화 별빛 항해 17시 15분"))).isFalse();
        assertThat(stored(linked).content()).isEqualTo("영화 별빛 항해 17시 15분");

        ObjectNode replacing = json.createObjectNode().put("document_key", "linked-record-movies").put("title", "딸린 기록: 모음").put("content", "영화 모음");
        replacing.putArray("replaces").add(plain.id());
        ObjectNode both = json.createObjectNode().put("memory_id", linked.id()).put("document_key", "linked-record-x").put("title", "제목").put("content", "본문");
        ObjectNode textId = json.createObjectNode().put("memory_id", String.valueOf(linked.id())).put("title", "제목").put("content", "본문");
        ObjectNode remember = json.createObjectNode().put("title", "딸린 기록: 기억").put("content", "영화 취향");
        for (JsonNode refused : List.of(archive(linked), call("knowledge_write", replacing), call("knowledge_write", both), call("knowledge_write", textId),
            write("train"), write("next-step-train"), rewrite(plain, "바꿔 쓴다"), rewrite(hers, "바꿔 쓴다"),
            call("memory_remember", remember), call("memory_forget", json.createObjectNode().put("memory_id", linked.id())))) {
            assertThat(isError(refused)).isTrue();
            assertThat(text(refused)).contains("딸린 기록 묶음만 knowledge_write 로 새로 쓰거나 고칠 수 있다").doesNotContain("예약 작업이나 아침 브리핑");
        }

        assertThat(ownedBy(dad)).extracting(Memory::documentKey).containsExactlyInAnyOrder(LINKED_KEY, "linked-record-train", "ledger");
        assertThat(stored(linked).retrieval()).isNotEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(stored(plain).content()).isEqualTo("장부는 책상 위 파일이다");
        assertThat(stored(hers).content()).isEqualTo("엄마 장부 21,000원");
    }


    @ParameterizedTest
    @ValueSource(strings = {"사람이 시작하지 않은 일의 결과 답", "질문을 올린 일 자체의 실행", "결과 답이 다시 맡긴 하위 실행"})
    @DisplayName("사람이 시작한 일의 결과 답이 아니면 묶음도 새로 쓰거나 고치지 못하고 기억을 읽기만 한다고 알린다")
    void otherReadOnlyRunsCannotWriteLinkedRecord(String kind) throws Exception {
        DelegatedSubtask work = deliverAskedWork();
        if (kind.startsWith("질문을 올린 일")) {
            nextRun();
            jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", work.id(), run.id());
        } else if (kind.startsWith("결과 답이 다시")) {
            AgentExecution parent = run;
            nextRun();
            jdbc.update("UPDATE agent_execution SET parent_execution_id = ?, root_execution_id = ? WHERE id = ?", parent.id(), parent.id(), run.id());
        }
        origin(kind.startsWith("사람이 시작하지 않은"));

        assertReadOnly(write("linked-record-train"));
        assertReadOnly(rewrite(linked, "영화 별빛 항해 17시 15분"));
        assertThat(ownedBy(dad)).extracting(Memory::documentKey).containsExactly(LINKED_KEY);
        assertThat(stored(linked).content()).isEqualTo(LINKED_BODY);
    }


    /** 질문을 올려 따로 돈 일의 결과를 지금 실행이 전하게 한다. */
    private DelegatedSubtask deliverAskedWork() {
        DelegatedSubtask work = subtasks.save(DelegatedSubtask.promoted(
            dad.id(), conversation.id(), run.agentId(), run.id(), "지출 넣기", "지출을 넣는다", "asked-session", clock.instant()));
        work.joinWork(work.id());
        subtasks.save(work);
        ResultDelivery delivery = deliveries.save(
            ResultDelivery.openedForWork(conversation.id(), List.of(), null, work.id(), clock.instant()));
        jdbc.update("UPDATE result_delivery SET last_attempt_execution_id = ? WHERE id = ?", run.id(), delivery.id());
        return work;
    }


    /** 같은 대화에 새 실행을 열어 뒤의 호출이 그 실행에서 나오게 한다. */
    private void nextRun() {
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
    }


    private static void assertReadOnly(JsonNode result) {
        assertThat(isError(result)).isTrue();
        assertThat(text(result)).contains("예약 작업이나 아침 브리핑에서 올라온 일은 기억을 읽기만 한다").doesNotContain("묶음만");
    }


    /** 도구를 차례로 부르고 그 문서의 글과 상태가 그대로인지 본다. */
    private void assertUntouchable(Memory target) throws Exception {
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ? AND document_key IN ('receipt', 'receipt-ledger')", dad.id());
        Memory source = memoryService.createDocument(currentDad(), "knowledge", "receipt", "영수증", "영수증은 서랍에 둔다");

        assertThat(text(search())).doesNotContain("\"id\":" + target.id() + ",");
        assertThat(isError(read(target))).isTrue();
        assertThat(isError(rewrite(target, "바꿔 쓴다"))).isTrue();
        assertThat(isError(archive(target))).isTrue();
        call("memory_forget", json.createObjectNode().put("memory_id", target.id()));
        ObjectNode merge = json.createObjectNode().put("document_key", "receipt-ledger").put("title", "영수증과 장부").put("content", "영수증은 서랍, 장부는 책상")
            .put("collection", "knowledge");
        merge.putArray("replaces").add(source.id()).add(target.id());
        assertThat(isError(call("knowledge_write", merge))).isFalse();

        Memory after = stored(target);
        assertThat(after.content()).isEqualTo(target.content());
        assertThat(after.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(after.retrieval()).isNotEqualTo(MemoryRetrieval.ARCHIVE);
    }


    /** 지금 실행을 개인 지식까지 보는 전체 하루 정리의 루트로 만든다. */
    private void organizeAllAreas() {
        origin(true);
        ProactiveCheck check = ProactiveCheck.started(
            dad.id(), run.agentId(), conversation.id(), CheckTrigger.MEMORY_ORGANIZE, false, clock.instant());
        check.recordTargetCollections(List.of("core", "knowledge"));
        check.attachRoot(run.id(), null);
        checks.save(check);
    }


    private List<Memory> ownedBy(AppUser owner) {
        return memories.findAll().stream().filter(memory -> owner.id().equals(memory.ownerUserId()) && memory.status() == MemoryStatus.ACCEPTED).toList();
    }


    private static List<String> refs(AssembledContext context, ContextSource source) {
        return context.bundle().items().stream().filter(item -> item.source() == source).map(ContextItem::ref).toList();
    }


    private static String ref(Memory memory) {
        return ContextItem.memoryRef(memory.id());
    }


    private void origin(boolean fromUnattendedWork) {
        jdbc.update("UPDATE agent_execution SET from_unattended_work = ? WHERE id = ?", fromUnattendedWork, run.id());
    }


    private Memory stored(Memory memory) {
        return memories.findById(memory.id()).orElseThrow();
    }


    private JsonNode search() throws Exception {
        return call("memory_search", json.createObjectNode().put("query", "영화 별빛 항해 장부"));
    }


    private JsonNode read(Memory memory) throws Exception {
        return call("memory_read", json.createObjectNode().put("id", memory.id()));
    }


    private JsonNode archive(Memory memory) throws Exception {
        return call("knowledge_archive", json.createObjectNode().put("memory_id", memory.id()));
    }


    private JsonNode rewrite(Memory memory, String content) throws Exception {
        return call("knowledge_write",
            json.createObjectNode().put("memory_id", memory.id()).put("title", "딸린 기록").put("content", content));
    }


    private JsonNode write(String key) throws Exception {
        return call("knowledge_write", json.createObjectNode().put("document_key", key).put("title", "기차 예매 묶음").put("content", "부산행 기차 9시")
            .put("collection", "knowledge"));
    }


    /** 같은 예매로 하나 더 생긴 묶음이다. */
    private Memory secondLinked() {
        return memoryService.createDocument(currentDad(), "knowledge", "linked-record-movie-calendar", "딸린 기록: 별빛 항해 일정", "달력에 15시 일정이 있다");
    }


    private JsonNode mergeLinked(String key, Memory... olds) throws Exception {
        ObjectNode merge = json.createObjectNode().put("document_key", key).put("title", "딸린 기록: 영화 별빛 항해").put("content", MERGED_BODY)
            .put("collection", "knowledge");
        for (Memory old : olds) {
            merge.withArray("replaces").add(old.id());
        }
        return call("knowledge_write", merge);
    }


    private static boolean isError(JsonNode result) {
        return result.path("isError").asBoolean();
    }


    private CurrentUser currentDad() {
        return new CurrentUser(dad.id(), dad.email(), "아빠", 1L, UserRole.MEMBER);
    }


    private CurrentUser currentMom() {
        return new CurrentUser(mom.id(), mom.email(), "엄마", 1L, UserRole.MEMBER);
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
}
