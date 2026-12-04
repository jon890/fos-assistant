package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.KnowledgeProposal;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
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
 * 실제 HTTP 경계에서 {@code knowledge_write}, {@code knowledge_archive} 의 계약을 확인한다(docs/features/proactive/personal-knowledge/design.md 의
 * 「모델이 지식 문서를 쓰는 길」, 스펙 REQ2, REQ3, REQ5, REQ6).
 */
@BackendIntegrationTest
class McpKnowledgeToolTest {
    private static final String PROFILE = "mcp-knowledge-tool";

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
    ExecutionQuestions questions;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    MemoryService memoryService;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        clear();
        dad = users.save(AppUser.of("mcp-knowledge-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.ADMIN));
        token = tokens.issue(PROFILE, "knowledge").rawToken();
        Agent agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(dad.id(), "지식 검사 대화", agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE user_id = ?)", dad.id());
        jdbc.update("DELETE FROM conversation WHERE user_id = ?", dad.id());
        clear();
    }


    @Test
    @DisplayName("바깥 글을 읽지 않은 사람 turn 에서 말한 지식은 USER 범위 knowledge 문서로 바로 남고 기록이 생긴다")
    void writesDirectlyFromHumanTurn() throws Exception {
        asked("다음 달 15일까지 이사 준비해야 해");

        JsonNode result = call("knowledge_write", write("moving", "이사 준비", "다음 달 15일까지 이사 준비"));

        assertThat(text(result)).startsWith("지식 문서를 남겼다");
        Memory memory = only();
        assertThat(memory.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memory.scope()).isEqualTo(MemoryScope.USER);
        assertThat(memory.collection()).isEqualTo(MemoryCollection.KNOWLEDGE.key());
        assertThat(memory.documentKey()).isEqualTo("moving");
        MemoryCapture capture = captures.findAll().stream().filter(row -> dad.id().equals(row.userId())).findFirst().orElseThrow();
        assertThat(capture.kind()).isEqualTo(MemoryCaptureKind.CREATED);
        assertThat(capture.conversationId()).isEqualTo(conversation.id());
    }


    @Test
    @DisplayName("바깥 도구를 부른 대화와 propose_only 는 제안이다")
    void proposesAfterOutsideToolOrWhenAsked() throws Exception {
        asked("보고서는 늘 표로 정리해 줘");
        assertThat(text(call("knowledge_write", write("report-style", "보고서 형식", "보고서는 표로").put("propose_only", true))))
            .startsWith("제안으로 남겼다");

        events.save(ExecutionEvent.builder().executionId(run.id()).sequence(1000).eventType(ExecutionEventType.TOOL_STARTED)
            .toolName("mcp__gmail__read_message").occurredAt(Instant.now()).build());
        assertThat(text(call("knowledge_write", write("moving", "이사 업체 견적", "견적이 왔다")))).startsWith("제안으로 남겼다");
        assertThat(memories.findAll()).filteredOn(memory -> dad.id().equals(memory.ownerUserId()))
            .allMatch(memory -> memory.status() == MemoryStatus.PROPOSED);
    }


    @Test
    @DisplayName("먼저 살펴보기는 바로 바꾸지 않고 새 지식과 보관 제안을 남긴다")
    void checkTreeLeavesKnowledgeProposals() throws Exception {
        asked("이사 끝났어");
        call("knowledge_write", write("moving", "이사 준비", "다음 달 이사"));
        Long currentId = only().id();
        ProactiveCheck check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), CheckTrigger.MANUAL, false, Instant.now());
        check.attachRoot(run.id(), null);
        checks.save(check);

        assertThat(text(call("knowledge_write", write("shopping", "장보기", "금요일에 장보기")))).startsWith("제안으로 남겼다");
        assertThat(text(call("knowledge_archive", json.createObjectNode().put("memory_id", currentId)))).startsWith("제안으로 남겼다");

        CurrentUser owner = new CurrentUser(dad.id(), dad.email(), "아빠", 1L, UserRole.ADMIN);
        assertThat(memoryService.readableBy(owner))
            .hasSize(2)
            .allMatch(memory -> memory.status() == MemoryStatus.PROPOSED)
            .filteredOn(memory -> memory.retrieval() == MemoryRetrieval.ARCHIVE)
            .extracting(knowledge::proposalOf)
            .containsExactly(new KnowledgeProposal(KnowledgeProposal.Kind.ARCHIVE, currentId));
        assertThat(memoryService.proposalsOf(owner)).isEmpty();
        assertThat(memories.findById(currentId).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
    }


    @Test
    @DisplayName("처음 채우기 트리에서는 지식 문서를 제안으로만 받고 다섯 개 뒤에는 거절한다. 기억 쓰기는 받지 않는다")
    void knowledgeSeedTreeProposesUpToFive() throws Exception {
        ProactiveCheck check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), CheckTrigger.KNOWLEDGE_SEED, false, Instant.now());
        check.attachRoot(run.id(), null);
        checks.save(check);

        for (int i = 1; i <= 5; i++) {
            assertThat(text(call("knowledge_write", write("seed-" + i, "초안 " + i, "초안 본문 " + i).put("propose_only", true))))
                .startsWith("제안으로 남겼다");
        }
        JsonNode sixth = call("knowledge_write", write("seed-6", "초안 6", "초안 본문 6").put("propose_only", true));

        assertThat(sixth.path("isError").asBoolean()).isTrue();
        assertThat(text(sixth)).startsWith("이번 실행에서 남길 수 있는 만큼 이미 남겼다");
        assertThat(memories.findAll()).filteredOn(memory -> dad.id().equals(memory.ownerUserId()))
            .hasSize(5)
            .allMatch(memory -> memory.status() == MemoryStatus.PROPOSED);
        assertThat(call("memory_remember", json.createObjectNode().put("title", "선호").put("content", "표로 정리"))
            .path("isError").asBoolean()).isTrue();
    }


    @Test
    @DisplayName("끝났다고 말하면 바로 보관하고, 보관한 문서는 memory_read 로 읽히지 않는다")
    void archivesDirectly() throws Exception {
        asked("이사 끝났어");
        call("knowledge_write", write("moving", "이사 준비", "다음 달 이사"));
        Long id = only().id();

        assertThat(text(call("knowledge_archive", json.createObjectNode().put("memory_id", id)))).startsWith("지식 문서를 보관했다");
        assertThat(only().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        JsonNode read = call("memory_read", json.createObjectNode().put("id", id));
        assertThat(read.path("isError").asBoolean()).isTrue();
    }


    @Test
    @DisplayName("memory_read 는 지식 문서의 [[key]] 를 그 사용자의 문서 번호로 풀고 남의 같은 key 는 풀지 않는다")
    void memoryReadResolvesLinks() throws Exception {
        AppUser kid = users.save(AppUser.of("mcp-knowledge-kid-" + UUID.randomUUID() + "@example.com", "아이", 1L, UserRole.MEMBER));
        CurrentUser dadUser = new CurrentUser(dad.id(), dad.email(), "아빠", 1L, UserRole.ADMIN);
        CurrentUser kidUser = new CurrentUser(kid.id(), kid.email(), "아이", 1L, UserRole.MEMBER);
        Memory budget = memoryService.createDocument(dadUser, "knowledge", "budget-2027-01", "1월 예산", "100만 원");
        memoryService.createDocument(kidUser, "knowledge", "school", "학교", "개학");
        Memory moving = memoryService.createDocument(dadUser, "knowledge", "moving", "이사 준비", "[[budget-2027-01]] 안에서 [[school]] 근처로");

        String text = text(call("memory_read", json.createObjectNode().put("id", moving.id())));

        assertThat(text).contains("가리키는 문서:", "- [[budget-2027-01]] 번호 " + budget.id() + ": 1월 예산", "- [[school]] 없음");
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", kid.id());
    }


    @Test
    @DisplayName("도구 목록에 collection 이나 범위를 받는 지식 도구가 없고, 모르는 칸과 틀린 key 는 인자 오류다")
    void schemaHasNoCollectionOrScope() throws Exception {
        JsonNode tools = body(send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).path("result").path("tools");
        List<JsonNode> knowledge = StreamSupport.stream(tools.spliterator(), false)
            .filter(tool -> tool.path("name").asString().startsWith("knowledge_")).toList();
        assertThat(knowledge).extracting(tool -> tool.path("name").asString()).containsExactlyInAnyOrder("knowledge_write", "knowledge_archive");
        assertThat(knowledge).allSatisfy(tool -> assertThat(tool.path("inputSchema").path("properties").propertyNames())
            .doesNotContain("collection", "scope", "user_id"));
        // 문서를 쓰는 다른 도구는 memory_remember 뿐이고 그 도구는 knowledge 를 거절한다
        assertThat(StreamSupport.stream(tools.spliterator(), false).map(tool -> tool.path("name").asString()))
            .noneMatch(name -> name.startsWith("memory_document") || name.equals("document_write"));

        assertThat(error(write("moving", "이사", "본문").put("collection", "core"))).isEqualTo(-32602);
        assertThat(error(write("Moving!", "이사", "본문"))).isEqualTo(-32602);
        assertThat(error(write("moving", "이사", "가".repeat(12_001)))).isEqualTo(-32602);
        assertThat(error(write("moving", "이사", "본문").put("memory_id", 1))).isEqualTo(-32602);
    }


    @Test
    @DisplayName("memory_remember 는 knowledge collection 을 거절한다")
    void memoryRememberRejectsKnowledge() throws Exception {
        asked("보고서는 늘 표로 정리해 줘");

        JsonNode result = call("memory_remember",
            json.createObjectNode().put("title", "보고서 형식").put("content", "보고서는 표로").put("collection", "knowledge"));

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(text(result)).contains("knowledge_write");
        assertThat(memories.findAll()).noneMatch(memory -> dad.id().equals(memory.ownerUserId()));
    }


    @Test
    @DisplayName("지식 도구의 인자와 결과는 실행 사건에 남기지 않는다")
    void withholdsKnowledgeToolContent() {
        assertThat(WithheldToolContent.remembers("mcp__fos_assistant__knowledge_write")).isTrue();
        assertThat(WithheldToolContent.remembers("knowledge_archive")).isTrue();
        assertThat(WithheldToolContent.withholdsErrorText("mcp__fos_assistant__knowledge_write")).isTrue();
        assertThat(WithheldToolContent.remembers("mcp__fos_assistant__knowledge_list")).isFalse();
    }


    private void asked(String text) {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), text, Instant.now()));
        questions.link(run.id(), question.id());
    }


    private ObjectNode write(String key, String title, String content) {
        return json.createObjectNode().put("document_key", key).put("title", title).put("content", content);
    }


    private Memory only() {
        List<Memory> rows = memories.findAll().stream().filter(memory -> dad.id().equals(memory.ownerUserId())).toList();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private JsonNode call(String tool, ObjectNode arguments) throws Exception {
        return body(send(McpCallSigner.withContext(json.writeValueAsString(request(tool, arguments)), token, root))).path("result");
    }


    private int error(ObjectNode arguments) throws Exception {
        return body(send(McpCallSigner.withContext(json.writeValueAsString(request("knowledge_write", arguments)), token, root)))
            .path("error").path("code").asInt();
    }


    private ObjectNode request(String tool, JsonNode arguments) {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        ObjectNode params = request.putObject("params");
        params.put("name", tool);
        params.set("arguments", arguments);
        return request;
    }


    private HttpResponse<String> send(String request) throws Exception {
        return client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(request))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    }


    private JsonNode body(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("본문: %s", response.body()).isEqualTo(200);
        return json.readTree(response.body());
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
