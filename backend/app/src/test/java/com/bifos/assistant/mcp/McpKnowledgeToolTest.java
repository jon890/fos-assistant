package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalReviews;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.people.domain.AllowedPerson;
import com.bifos.assistant.people.infra.AllowedPersonRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.shared.auth.AuthProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.HttpResponseContract;
import com.bifos.assistant.testsupport.TestPlaybookData;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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
    private static final String TASK_KNOWLEDGE = "/api/v1/task-knowledge";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository allowedPeople;

    @Autowired
    AuthProperties auth;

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
    MemoryCaptureService captureService;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    TaskKnowledge taskKnowledge;

    @Autowired
    TaskKnowledgeTrail taskTrail;

    @Autowired
    TaskProposalReviews proposals;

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
    @DisplayName("바깥 도구를 부른 대화의 쓰기와 고치기, 보관도 바로 반영하고 쓰기와 고치기에는 바깥 글 표시를 남긴다. propose_only 는 버린다")
    void writesDirectlyAfterOutsideToolWithMark() throws Exception {
        asked("보고서는 늘 표로 정리해 줘");
        assertThat(text(call("knowledge_write", write("report-style", "보고서 형식", "보고서는 표로").put("propose_only", true))))
            .startsWith("지식 문서를 남겼다");
        assertThat(only().provenance().isEmpty()).isTrue();

        events.save(ExecutionEvent.builder().executionId(run.id()).sequence(1000).eventType(ExecutionEventType.TOOL_STARTED)
            .toolName("mcp__gmail__read_message").occurredAt(Instant.now()).build());
        Long id = only().id();
        assertThat(text(call("knowledge_write", json.createObjectNode().put("memory_id", id).put("title", "보고서 형식")
            .put("content", "보고서는 표로, 요약을 맨 위에")))).startsWith("지식 문서를 고쳤다");
        assertThat(only().provenance().marks()).extracting(Mark::kind).containsExactly(Kind.EXTERNAL);
        assertThat(text(call("knowledge_archive", json.createObjectNode().put("memory_id", id)))).startsWith("보관했다");
        assertThat(only().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(only().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("비밀값이 든 지식 문서는 쓰지 않고 실패가 아닌 결과로 까닭을 알린다")
    void refusesSecretInKnowledge() throws Exception {
        asked("회사 포털 로그인 정보 적어 둬");

        JsonNode result = call("knowledge_write", write("portal", "사내 포털", "아이디 dad, 비밀번호는 abcd1234"));

        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(text(result)).startsWith("status=secret_refused.");
        assertThat(memories.findAll()).filteredOn(memory -> dad.id().equals(memory.ownerUserId())).isEmpty();
    }


    @Test
    @DisplayName("하루 정리 트리는 기억 도구 다섯만 받고 할 일 제안, 에이전트 목록 같은 다른 Control Plane 도구는 거절한다")
    void organizeTreeAcceptsOnlyMemoryTools() throws Exception {
        ProactiveCheck check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), CheckTrigger.MEMORY_ORGANIZE, false, Instant.now());
        check.recordTargetCollection("knowledge");
        check.attachRoot(run.id(), null);
        checks.save(check);

        for (String tool : List.of("agent_list", "follow_up_propose", "task_list", "connector_list")) {
            JsonNode result = call(tool, json.createObjectNode());
            assertThat(result.path("isError").asBoolean()).as(tool).isTrue();
            assertThat(text(result)).as(tool).startsWith("기억 정리는 기억 도구");
        }
        JsonNode search = call("memory_search", json.createObjectNode().put("query", "이사"));
        assertThat(search.path("isError").asBoolean()).isFalse();
        checks.delete(check);
    }


    @Test
    @DisplayName("프로필 처음 나누기 트리는 허용 목록이 비어 기억 읽기와 쓰기를 포함한 모든 Control Plane 도구를 거절한다")
    void profileSeedTreeAcceptsNoTools() throws Exception {
        ProactiveCheck check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), CheckTrigger.PROFILE_SEED, false, Instant.now());
        check.attachRoot(run.id(), null);
        checks.save(check);

        for (String tool : List.of("memory_search", "memory_read", "memory_remember", "knowledge_write", "knowledge_archive", "agent_list",
            "follow_up_propose")) {
            JsonNode result = call(tool, json.createObjectNode());
            assertThat(result.path("isError").asBoolean()).as(tool).isTrue();
        }
        checks.delete(check);
    }


    @Test
    @DisplayName("비서 제안 트리는 맡길 곳 목록과 사이트 요령을 읽고 기억 쓰기, 브라우저 도구, 질문 카드는 거절한다")
    void suggestTreeAcceptsReadsAndRejectsRestrictedTools() throws Exception {
        TestPlaybookData.seed(jdbc);
        ProactiveCheck check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), CheckTrigger.TASK_SUGGEST, false, Instant.now());
        check.attachRoot(run.id(), null);
        checks.save(check);

        for (String tool : List.of("memory_remember", "knowledge_write", "follow_up_propose", "ask_user", "task_list", "browser_page_read")) {
            JsonNode result = call(tool, json.createObjectNode());
            assertThat(result.path("isError").asBoolean()).as(tool).isTrue();
            assertThat(text(result)).as(tool).startsWith("먼저 살펴보기에서는 쓸 수 없는 도구");
        }
        JsonNode search = call("memory_search", json.createObjectNode().put("query", "이사"));
        assertThat(search.path("isError").asBoolean()).isFalse();
        JsonNode agents = call("agent_list", json.createObjectNode());
        assertThat(agents.path("isError").asBoolean()).isFalse();
        assertThat(json.readTree(text(agents)).isArray()).isTrue();

        JsonNode siteGuide = call("task_knowledge_read", json.createObjectNode().put("site", "naver-shopping").put("section", "past-purchases"));
        assertThat(siteGuide.path("isError").asBoolean()).isFalse();
        assertThat(text(siteGuide)).contains("#past-purchases@r1");
        checks.delete(check);
    }


    @Test
    @DisplayName("먼저 살펴보기와 처음 채우기 트리는 기억과 지식을 쓰지 않는다")
    void checkTreesDoNotWriteMemory() throws Exception {
        asked("이사 끝났어");
        call("knowledge_write", write("moving", "이사 준비", "다음 달 이사"));
        Long currentId = only().id();
        for (CheckTrigger trigger : List.of(CheckTrigger.MANUAL, CheckTrigger.KNOWLEDGE_SEED)) {
            ProactiveCheck check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), trigger, false, Instant.now());
            check.attachRoot(run.id(), null);
            checks.save(check);

            for (JsonNode result : List.of(
                call("knowledge_write", write("shopping", "장보기", "금요일에 장보기")),
                call("knowledge_archive", json.createObjectNode().put("memory_id", currentId)),
                call("memory_remember", json.createObjectNode().put("title", "선호").put("content", "표로 정리")))) {
                assertThat(result.path("isError").asBoolean()).isTrue();
                assertThat(text(result)).startsWith("먼저 살펴보기는 기억을 쓰지 않는다.");
            }
            checks.delete(check);
        }

        assertThat(memories.findAll()).filteredOn(memory -> dad.id().equals(memory.ownerUserId())).hasSize(1);
        assertThat(memories.findById(currentId).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
    }


    @Test
    @DisplayName("끝났다고 말하면 바로 보관하고, 보관한 문서는 memory_read 로 읽히지 않는다")
    void archivesDirectly() throws Exception {
        asked("이사 끝났어");
        call("knowledge_write", write("moving", "이사 준비", "다음 달 이사"));
        Long id = only().id();

        assertThat(text(call("knowledge_archive", json.createObjectNode().put("memory_id", id)))).startsWith("보관했다");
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
    @DisplayName("지식 도구는 범위와 사용자를 받지 않고 knowledge_write 만 영역(collection)을 받으며, 모르는 칸과 틀린 key 와 글이 아닌 영역은 인자 오류다")
    void schemaHasNoScope() throws Exception {
        JsonNode tools = body(send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).path("result").path("tools");
        List<JsonNode> knowledge = StreamSupport.stream(tools.spliterator(), false)
            .filter(tool -> tool.path("name").asString().startsWith("knowledge_")).toList();
        assertThat(knowledge).extracting(tool -> tool.path("name").asString()).containsExactlyInAnyOrder("knowledge_write", "knowledge_archive");
        assertThat(knowledge).allSatisfy(tool -> assertThat(tool.path("inputSchema").path("properties").propertyNames())
            .doesNotContain("scope", "user_id"));
        assertThat(knowledge).filteredOn(tool -> tool.path("name").asString().equals("knowledge_write")).singleElement()
            .satisfies(tool -> assertThat(tool.path("inputSchema").path("properties").propertyNames()).contains("collection"));
        // 문서를 쓰는 다른 도구는 memory_remember 뿐이고 그 도구는 knowledge 를 거절한다
        assertThat(StreamSupport.stream(tools.spliterator(), false).map(tool -> tool.path("name").asString()))
            .noneMatch(name -> name.startsWith("memory_document") || name.equals("document_write"));

        assertThat(invalid(write("moving", "이사", "본문").put("collection", 3))).isTrue();
        assertThat(invalid(write("moving", "이사", "본문").put("scope", "GROUP"))).isTrue();
        assertThat(invalid(write("Moving!", "이사", "본문"))).isTrue();
        assertThat(invalid(write("moving", "이사", "가".repeat(12_001)))).isTrue();
        assertThat(invalid(write("moving", "이사", "본문").put("memory_id", 1))).isTrue();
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


    @Test
    @DisplayName("작업 요령은 개인 문서로 바로 남고 일반 기억 경로에는 나오지 않는다")
    void keepsTaskKnowledgeSeparate() throws Exception {
        events.save(ExecutionEvent.builder().executionId(run.id()).sequence(1000).eventType(ExecutionEventType.TOOL_STARTED)
            .toolName("mcp__gmail__read_message").occurredAt(Instant.now()).build());
        var arguments = json.createObjectNode().put("topic", "회사 휴가").put("title", "휴가 신청").put("content", "사내 포털에서 신청");
        assertThat(body(send(json.writeValueAsString(request("task_knowledge_write", arguments))))
            .path("result").path("isError").asBoolean()).isTrue();
        assertThat(text(call("task_knowledge_write", arguments))).contains("개인 요령을 남겼다");
        Memory row = only();
        CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
        assertThat(row.collection()).isEqualTo(MemoryCollection.TASK_KNOWLEDGE);
        assertThat(row.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(row.provenance().marks()).extracting(Mark::kind).containsExactlyInAnyOrder(Kind.UNATTENDED, Kind.EXTERNAL);
        assertThat(captures.findByUserIdAndConversationIdAndUndoneAtIsNullOrderByIdAsc(dad.id(), conversation.id()))
            .singleElement().extracting(MemoryCapture::memoryId).isEqualTo(row.id());
        assertThat(text(call("task_knowledge_write", arguments.put("topic", " 회사  휴가 ")))).contains("같은 자리에");
        assertThat(text(call("task_knowledge_read", json.createObjectNode().put("topic", "찾는 주제")))).contains("휴가 신청").doesNotContain("사내 포털");
        assertThat(text(call("task_knowledge_read", json.createObjectNode().put("topic", "휴가 신청")))).contains("<external-data>", "사내 포털");
        assertThat(memoryService.readableBy(owner)).isEmpty();
        assertThat(memoryService.documentsOf(owner)).isEmpty();
        assertThat(memories.findEmbeddableMemoriesByIds(List.of(row.id()))).isEmpty();
        assertThat(call("memory_read", json.createObjectNode().put("id", row.id())).path("isError").asBoolean()).isTrue();
        assertThat(WithheldToolContent.remembers("mcp__fos_assistant__task_knowledge_write")).isTrue();
    }


    @Test
    @DisplayName("국제화 도메인에서 남긴 개인 요령을 사이트와 절로 다시 읽는다")
    void readsTaskKnowledgeForInternationalizedDomain() throws Exception {
        String site = "https://문서예시.com";
        String section = "application-form";
        var selector = json.createObjectNode().put("site", site).put("section", section);
        var arguments = selector.deepCopy().put("title", "신청 요령").put("content", "신청서를 먼저 내려받는다");
        assertThat(text(call("task_knowledge_write", arguments))).contains("개인 요령을 남겼다");
        assertThat(text(call("task_knowledge_read", selector))).contains("신청서를 먼저 내려받는다");

        String storedSite = TaskKnowledge.siteOf(only());
        assertThat(storedSite).startsWith("xn--");
        assertThat(text(call("task_knowledge_read", selector.put("site", storedSite)))).contains("신청서를 먼저 내려받는다");
    }


    @Test
    @DisplayName("사이트에서 일한 실행의 개인정보 없는 제안만 저장하고 개인 요령은 그대로 남긴다")
    void proposesOnlyFromSiteWork() throws Exception {
        String site = "example-org";
        var arguments = json.createObjectNode().put("site", "https://example.org").put("section", "activity")
            .put("title", "이용 내역").put("content", "개인 기록의 상품과 주문을 확인한다.")
            .put("proposal", "메뉴에서 이용 내역 탭을 연다.");
        try {
            assertThat(text(call("task_knowledge_write", arguments))).contains("개인 요령을 남겼다", "저장하지 않았다");
            assertThat(proposals.list(site)).isEmpty();
            taskTrail.visitHost(run.id(), "https://example.net");
            call("task_knowledge_write", arguments);
            assertThat(proposals.list(site)).isEmpty();

            taskTrail.visitHost(run.id(), "https://example.org");
            for (String privateValue : List.of(dad.email(), dad.displayName(), "010-1234-5678",
                "예시로 25", "주문번호: TEST-123456", "order #TEST-123456", "1111-2222-3333-4444")) {
                assertThat(text(call("task_knowledge_write", arguments.deepCopy().put("proposal", "내역을 열면 " + privateValue))))
                    .contains("개인정보가 들어 있어");
            }
            assertThat(proposals.list(site)).isEmpty();
            assertThat(text(call("task_knowledge_write", arguments))).contains("공용 제안을 처리했다");
            assertThat(proposals.list(site)).singleElement().satisfies(proposal -> {
                assertThat(proposal.kind()).isEqualTo("NEW_PLAYBOOK");
                assertThat(proposal.content()).isEqualTo("메뉴에서 이용 내역 탭을 연다.");
            });
            assertThat(only().content()).contains("개인 기록");
            assertThat(captures.findByUserIdAndConversationIdAndUndoneAtIsNullOrderByIdAsc(dad.id(), conversation.id())).hasSize(1);
        } finally {
            proposals.list(site).forEach(row -> jdbc.update("delete from memory where id = ?", row.id()));
        }
    }


    @Test
    @DisplayName("개인 요령이 앞서고 읽은 판에만 사용 결과를 남긴다")
    void recordsUsageOnlyForReadRevision() throws Exception {
        TestPlaybookData.seed(jdbc);
        var arguments = json.createObjectNode().put("site", "naver-shopping").put("section", "past-purchases")
            .put("title", "구매 내역 요령").put("content", "개인 메뉴에서 먼저 찾는다");
        call("task_knowledge_write", arguments);
        Memory row = only();
        String ref = "memory:" + row.id() + "@r" + row.revision();
        var outcome = json.createObjectNode().put("outcome", "failed");
        outcome.putArray("refs").add(ref);
        call("task_knowledge_result", outcome);
        assertThat(only().failureCount()).isZero();

        String read = text(call("task_knowledge_read", json.createObjectNode().put("site", "naver-shopping").put("section", "past-purchases")));
        assertThat(read).contains("참고 자료", ref, "#past-purchases@r1");
        assertThat(read.indexOf(ref)).isLessThan(read.indexOf("#past-purchases@r1"));
        call("task_knowledge_result", outcome);
        assertThat(only().failureCount()).isEqualTo(1);
        call("task_knowledge_result", outcome.put("outcome", "followed"));
        Memory used = only();
        assertThat(used.failureCount()).isZero();
        assertThat(used.lastUsedOn()).isNotNull();
        assertThat(used.revision()).isEqualTo(row.revision());

        CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
        CurrentUser other = new CurrentUser(-1L, "other@example.com", "다른 사용자", dad.groupId(), UserRole.ADMIN);
        assertThatThrownBy(() -> taskKnowledge.revisions(other, row.id()))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND));
        assertThat(taskKnowledge.revise(owner, row.id(), row.revision(), "새 개인 요령").provenance().isEmpty()).isTrue();
        call("task_knowledge_result", outcome.put("outcome", "failed"));
        assertThat(only().failureCount()).isZero();
        assertThat(taskKnowledge.revisions(owner, row.id())).singleElement()
            .satisfies(revision -> assertThat(revision.content()).isEqualTo(row.content()));
    }


    @Test
    @DisplayName("브라우저 공통 요령은 개인 공통 요령 다음에 본문 전체를 한 번에 주고 #all 참조를 남기며, 화면 도구를 쓴 트리의 제안만 FIX 로 저장한다")
    void readsAndProposesBrowserCommon() throws Exception {
        TestPlaybookData.seed(jdbc);
        TestPlaybookData.seedCommon(jdbc);
        String site = "browser";
        Long id = jdbc.queryForObject("select id from memory where document_key = 'browser--file--main'", Long.class);
        var write = json.createObjectNode().put("site", "browser").put("section", "popups").put("title", "광고 창 닫기")
            .put("content", "닫기 단추가 아래에 있으면 먼저 찾는다.").put("proposal", "닫기 단추가 창 아래쪽에 있을 수 있다.");
        try {
            assertThat(text(call("task_knowledge_write", write))).contains("개인 요령을 남겼다", "저장하지 않았다");
            assertThat(proposals.list(site)).isEmpty();

            String read = text(call("task_knowledge_read", json.createObjectNode().put("site", "browser").put("section", "popups")));
            assertThat(read).contains("참고 자료", "닫기 단추가 아래에", "file:" + id + "#all@r1", "## 먼저 화면 읽기", "## 막혔을 때 넘기기");
            assertThat(read.indexOf("닫기 단추가 아래에")).isLessThan(read.indexOf("file:" + id + "#all@r1"));
            assertThat(jdbc.queryForList("select source_ref from execution_context_source where execution_id = ? and source = 'TASK_KNOWLEDGE_READ'",
                String.class, run.id())).contains("file:" + id + "#all@r1");

            taskTrail.visitScreen(run.id(), "https://www.example.com/");
            call("task_knowledge_write", write);
            assertThat(proposals.list(site)).singleElement().satisfies(proposal -> {
                assertThat(proposal.kind()).isEqualTo("FIX");
                assertThat(proposal.content()).isEqualTo("닫기 단추가 창 아래쪽에 있을 수 있다.");
            });
        } finally {
            proposals.list(site).forEach(row -> jdbc.update("delete from memory where id = ?", row.id()));
            jdbc.update("delete from memory where id = ?", id);
        }
    }


    @Test
    @DisplayName("같은 파일의 여러 절은 한 번 기록하고 읽은 뒤 버전이 바뀌면 결과를 버린다")
    void recordsSharedUsageOnlyForReadFileVersion() throws Exception {
        TestPlaybookData.seed(jdbc);
        Long id = jdbc.queryForObject("select id from memory where document_key = 'naver-shopping--file--main'", Long.class);
        int revision = jdbc.queryForObject("select revision from memory where id = ?", Integer.class, id);
        int failures = jdbc.queryForObject("select failure_count from memory where id = ?", Integer.class, id);
        var selector = json.createObjectNode().put("site", "naver-shopping").put("section", "past-purchases");
        String first = "file:" + id + "#past-purchases@r" + revision;
        String second = "file:" + id + "#compare@r" + revision;
        var outcome = json.createObjectNode().put("outcome", "failed");
        outcome.putArray("refs").add(first).add(second);

        try {
            call("task_knowledge_result", outcome);
            assertThat(jdbc.queryForObject("select failure_count from memory where id = ?", Integer.class, id)).isEqualTo(failures);
            assertThat(text(call("task_knowledge_read", selector))).contains(first);
            assertThat(text(call("task_knowledge_read", selector.put("section", "compare")))).contains(second);
            taskTrail.visitConnector(run.id(), "naver-shopping");
            call("task_knowledge_result", outcome);
            assertThat(jdbc.queryForObject("select failure_count from memory where id = ?", Integer.class, id)).isEqualTo(failures + 1);
            assertThat(proposals.list("naver-shopping")).extracting(row -> row.kind() + ":" + row.section())
                .containsExactlyInAnyOrder("BLOCKED:past-purchases", "BLOCKED:compare");

            jdbc.update("update memory set revision = revision + 1 where id = ?", id);
            for (var row : proposals.list("naver-shopping")) {
                jdbc.update("delete from memory where id = ?", row.id());
            }
            call("task_knowledge_result", outcome);
            assertThat(proposals.list("naver-shopping")).isEmpty();
            call("task_knowledge_result", outcome.put("outcome", "followed"));
            assertThat(jdbc.queryForObject("select failure_count from memory where id = ?", Integer.class, id)).isEqualTo(failures + 1);
        } finally {
            jdbc.update("update memory set revision = ?, failure_count = ? where id = ?", revision, failures, id);
            proposals.list("naver-shopping").forEach(row -> jdbc.update("delete from memory where id = ?", row.id()));
        }
    }


    @Test
    @DisplayName("한 답에서 지식 문서 세 개를 남긴 뒤에도 개인 요령을 더 저장한다")
    void savesPersonalTipsAfterThreeKnowledgeDocuments() throws Exception {
        assertThat(text(call("knowledge_write", write("moving", "이사 준비", "다음 달 이사를 한다")))).contains("지식 문서를 남겼다");
        assertThat(text(call("knowledge_write", write("study", "자격증 공부", "정보처리기사 시험을 준비한다")))).contains("지식 문서를 남겼다");
        assertThat(text(call("knowledge_write", write("garden", "텃밭 계획", "봄에 상추를 심는다")))).contains("지식 문서를 남겼다");
        var arguments = json.createObjectNode().put("topic", "보고서 자료").put("title", "자료 찾기").put("content", "팀 문서에서 찾는다");
        assertThat(text(call("task_knowledge_write", arguments))).contains("개인 요령을 남겼다");

        assertThat(captures.findByUserIdAndConversationIdAndUndoneAtIsNullOrderByIdAsc(dad.id(), conversation.id()))
            .hasSize(4);
    }


    @Test
    @DisplayName("비서는 같은 실행에서 읽은 자기 요령만 고치고 이전 본문과 대화의 되돌리기를 남긴다")
    void revisesOnlyReadPersonalTipsAndCanUndo() throws Exception {
        var selector = json.createObjectNode().put("topic", "사내 휴가");
        call("task_knowledge_write", selector.deepCopy().put("title", "사내 휴가").put("content", "포털에서 신청한다"));
        Memory original = only();
        ObjectNode edit = editTip(original, "근태 메뉴에서 신청한다");
        assertThat(text(call("task_knowledge_write", edit))).contains("이 실행에서 읽은 개인 요령의 버전이 아니다");
        assertThat(text(call("task_knowledge_read", selector))).contains("포털에서 신청한다", "\"item_id\"", "\"revision\"");

        AppUser other = users.save(AppUser.of("other-tip-" + UUID.randomUUID() + "@example.com", "다른 사용자", dad.groupId(), UserRole.ADMIN));
        String otherRoot = McpCallSigner.newRoot();
        AgentExecution otherRun = McpCallSigner.running(executions, agents, other.id(), null, PROFILE, otherRoot);
        // 읽은 기록만으로 권한을 얻을 수 있는지 보기 위해 같은 참조를 다른 트리에도 넣는다.
        taskTrail.read(otherRun.id(), "memory:" + original.id(), "r" + original.revision(), "INLINE", "foreign-tip");
        assertThat(text(callFrom(otherRoot, "task_knowledge_write", edit))).contains("고칠 개인 요령을 찾을 수 없다");
        assertThat(only().content()).isEqualTo(original.content());

        assertThat(text(call("task_knowledge_write", edit))).contains("개인 요령을 고쳤다");
        assertThat(only().revision()).isEqualTo(original.revision() + 1);
        assertThat(text(call("task_knowledge_read", selector))).contains("근태 메뉴에서 신청한다");
        CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
        assertThat(taskKnowledge.revisions(owner, original.id())).singleElement()
            .satisfies(revision -> assertThat(revision.content()).isEqualTo(original.content()));
        var capture = captures.findByUserIdAndConversationIdAndUndoneAtIsNullOrderByIdAsc(dad.id(), conversation.id()).getLast();
        assertThat(capture.kind()).isEqualTo(MemoryCaptureKind.UPDATED);
        assertThat(captureService.capturesOf(owner, conversation.id())).satisfiesExactly(
            created -> assertThat(created.undoable()).isFalse(),
            updated -> assertThat(updated.undoable()).isTrue());
        captureService.undo(owner, capture.id());
        assertThat(only().content()).isEqualTo(original.content());

        Memory reverted = only();
        call("task_knowledge_read", selector);
        assertThat(text(call("task_knowledge_write", editTip(reverted, "휴가 양식을 먼저 작성한다")))).contains("개인 요령을 고쳤다");
        Memory lastEdit = only();
        taskKnowledge.revise(owner, lastEdit.id(), lastEdit.revision(), "화면에서 직접 내용을 수정했다");
        var outdated = captureService.capturesOf(owner, conversation.id()).getLast();
        assertThat(outdated.capture().kind()).isEqualTo(MemoryCaptureKind.UPDATED);
        assertThat(outdated.undoable()).isFalse();
    }


    @Test
    @DisplayName("화면과 비서가 같은 요령의 같은 버전을 동시에 고치면 한 요청만 저장된다")
    void rejectsConcurrentEditAtTheSameRevision() throws Exception {
        var selector = json.createObjectNode().put("topic", "자료 신청");
        call("task_knowledge_write", selector.deepCopy().put("title", "자료 신청").put("content", "자료실에서 신청한다"));
        Memory original = only();
        call("task_knowledge_read", selector);
        var allowed = allowedPeople.save(AllowedPerson.of(dad.email(), dad.displayName(), "task-tip-owner"));
        try {
            var key = Keys.hmacShaKeyFor(auth.jwtSecret().getBytes(StandardCharsets.UTF_8));
            var jwt = Jwts.builder().subject(dad.email()).signWith(key).compact();
            String screenContent = "다른 자료실에서 신청한다";
            String assistantContent = "문서 메뉴에서 신청한다";
            var screenRequest = json.createObjectNode().put("expectedRevision", original.revision()).put("content", screenContent);
            var patch = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/task-knowledge/" + original.id()))
                .header("Authorization", "Bearer " + jwt).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(screenRequest))).build();
            var assistant = mcpRequest(McpCallSigner.withContext(
                json.writeValueAsString(request("task_knowledge_write", editTip(original, assistantContent))), token, root));
            var screen = client.sendAsync(patch, HttpResponse.BodyHandlers.ofString());
            var model = client.sendAsync(assistant, HttpResponse.BodyHandlers.ofString());
            CompletableFuture.allOf(screen, model).get(15, TimeUnit.SECONDS);
            var result = body(model.join()).path("result");
            taskKnowledgeContract(screen.join());
            boolean screenWon = screen.join().statusCode() == 200;
            assertThat(screen.join().statusCode()).isEqualTo(result.path("isError").asBoolean() ? 200 : 409);
            assertThat(text(result)).contains(screenWon ? "읽은 뒤 개인 요령이 바뀌었다" : "개인 요령을 고쳤다");
            assertThat(only().revision()).isEqualTo(original.revision() + 1);
            assertThat(only().content()).isEqualTo(screenWon ? screenContent : assistantContent);
            assertThat(text(call("task_knowledge_write", editTip(original, "옛 버전으로 다시 쓰려는 내용"))))
                .contains("읽은 뒤 개인 요령이 바뀌었다");
            assertThat(only().revision()).isEqualTo(original.revision() + 1);
        } finally {
            allowedPeople.delete(allowed);
        }
    }


    @Test
    @DisplayName("같은 그룹의 다른 관리자도 개인 요령의 내용을 읽거나 바꾸지 못한다")
    void restrictsTaskKnowledgeHttpToItsOwner() throws Exception {
        TestPlaybookData.seed(jdbc);
        String otherEmail = "mcp-task-knowledge-other-" + UUID.randomUUID() + "@example.com";
        AppUser other = users.save(AppUser.of(otherEmail, "다른 사용자", dad.groupId(), UserRole.ADMIN));
        AllowedPerson ownerEntry = allowedPeople.save(AllowedPerson.of(dad.email(), dad.displayName(), "knowledge-owner"));
        AllowedPerson otherEntry = allowedPeople.save(AllowedPerson.of(other.email(), other.displayName(), "knowledge-other"));
        try {
            call("task_knowledge_write",
                json.createObjectNode().put("topic", "업무 수첩").put("title", "신청 절차").put("content", "자료를 먼저 확인한다"));
            Memory row = only();
            String base = "/api/v1/task-knowledge";
            String item = base + "/" + row.id();
            String patch = json.writeValueAsString(json.createObjectNode().put("expectedRevision", row.revision()).put("content", "바뀐 내용"));

            assertThat(body(userRequest(dad, "GET", base, null)).at("/0/items/0/id").asLong()).isEqualTo(row.id());
            assertThat(body(userRequest(other, "GET", base, null)).valueStream()).isEmpty();
            assertThat(userRequest(other, "GET", item + "/revisions", null).statusCode()).isEqualTo(404);
            assertThat(userRequest(other, "PATCH", item, patch).statusCode()).isEqualTo(404);
            String keep = json.writeValueAsString(json.createObjectNode().put("expectedRevision", row.revision()).put("action", "KEEP"));
            assertThat(userRequest(other, "POST", item + "/review", keep).statusCode()).isEqualTo(404);
            assertThat(userRequest(other, "DELETE", item, null).statusCode()).isEqualTo(404);
            assertThat(only().content()).isEqualTo(row.content());
        } finally {
            allowedPeople.delete(ownerEntry);
            allowedPeople.delete(otherEntry);
            users.delete(other);
        }
    }


    @Test
    @DisplayName("개인 정리 후보는 조회로 계산하고 그대로 두기와 보관은 확인한 버전에서만 처리한다")
    void reviewsPersonalCleanupCandidates() throws Exception {
        var allowed = allowedPeople.save(AllowedPerson.of(dad.email(), dad.displayName(), "cleanup-owner"));
        try {
            var selector = json.createObjectNode().put("topic", "정산");
            call("task_knowledge_write", selector.put("title", "정산 절차").put("content", "양식을 먼저 열어 본다"));
            Memory item = only();
            int failures = 100;
            jdbc.update("update memory set updated_at = ?, failure_count = ? where id = ?", LocalDate.of(2020, 1, 1), failures, item.id());
            String base = "/api/v1/task-knowledge";
            String review = base + "/" + item.id() + "/review";
            assertThat(body(userRequest(dad, "GET", base, null)).at("/0/items/0/cleanupReasons").valueStream().map(JsonNode::asString))
                .containsExactlyInAnyOrder("STALE", "FAILED");
            assertThat(only().failureCount()).isEqualTo(failures);
            assertThat(userRequest(dad, "POST", review, json.writeValueAsString(json.createObjectNode()
                .put("action", "KEEP").put("expectedRevision", item.revision()))).statusCode()).isEqualTo(204);
            assertThat(body(userRequest(dad, "GET", base, null)).at("/0/items/0/cleanupReasons").valueStream()).isEmpty();
            assertThat(only().lastUsedOn()).isNull();
            assertThat(only().revision()).isEqualTo(item.revision());

            var archive = json.createObjectNode().put("action", "ARCHIVE").put("expectedRevision", item.revision());
            assertThat(userRequest(dad, "POST", review, json.writeValueAsString(archive)).statusCode()).isEqualTo(204);
            assertThat(userRequest(dad, "POST", review, json.writeValueAsString(archive)).statusCode()).isEqualTo(409);
            assertThat(only().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
            assertThat(only().content()).isEqualTo(item.content());
        } finally {
            allowedPeople.delete(allowed);
        }
    }


    @Test
    @DisplayName("보관한 자리에 요령을 쓰면 같은 항목이 되살아나고 대화에서 이전 보관 상태로 되돌릴 수 있다")
    void reactivatesArchivedTipAtTheSameKey() throws Exception {
        var allowed = allowedPeople.save(AllowedPerson.of(dad.email(), dad.displayName(), "reactivate-tip-owner"));
        try {
            var selector = json.createObjectNode().put("site", "https://example.org").put("section", "access");
            var write = selector.deepCopy().put("title", "접근 요령").put("content", "첫 메뉴를 연다");
            assertThat(text(call("task_knowledge_write", write))).contains("개인 요령을 남겼다");
            Memory original = only();
            var archive = json.createObjectNode().put("action", "ARCHIVE").put("expectedRevision", original.revision());
            String review = "/api/v1/task-knowledge/" + original.id() + "/review";
            assertThat(userRequest(dad, "POST", review, json.writeValueAsString(archive)).statusCode()).isEqualTo(204);
            Memory archived = only();
            assertThat(text(call("task_knowledge_read", selector))).doesNotContain(original.content());

            String newContent = "바뀐 화면의 상세 탭을 연다";
            assertThat(text(call("task_knowledge_write", write.put("content", newContent))))
                .contains("보관했던 개인 요령을 고쳤다", original.id().toString());
            Memory restored = only();
            assertThat(restored.id()).isEqualTo(original.id());
            assertThat(restored.revision()).isEqualTo(archived.revision() + 1);
            assertThat(restored.retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
            assertThat(text(call("task_knowledge_read", selector))).contains(newContent);
            assertThat(text(call("task_knowledge_write", write))).contains("같은 자리에 개인 요령이 있다");

            CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
            var previous = taskKnowledge.revisions(owner, original.id()).getLast();
            assertThat(previous.content()).isEqualTo(original.content());
            assertThat(previous.retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
            var capture = captures.findByUserIdAndConversationIdAndUndoneAtIsNullOrderByIdAsc(dad.id(), conversation.id()).getLast();
            assertThat(capture.kind()).isEqualTo(MemoryCaptureKind.UPDATED);
            assertThat(capture.baseRevision()).isEqualTo(archived.revision());
            assertThat(captureService.capturesOf(owner, conversation.id()).getLast().undoable()).isTrue();
            captureService.undo(owner, capture.id());
            assertThat(only().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
            assertThat(only().content()).isEqualTo(original.content());
        } finally {
            allowedPeople.delete(allowed);
        }
    }


    @Test
    @DisplayName("합칠 대상은 최신 버전에서만 바꾸고, 합쳐서 보관한 원본은 같은 자리에 쓰면 되살아난다")
    void mergesPersonalTipsOnlyAtBothReadRevisions() throws Exception {
        var allowed = allowedPeople.save(AllowedPerson.of(dad.email(), dad.displayName(), "merge-tip-owner"));
        try {
            var site = json.createObjectNode().put("site", "https://example.org");
            call("task_knowledge_write", site.deepCopy().put("section", "access").put("title", "들어가기").put("content", "첫 메뉴를 연다"));
            call("task_knowledge_write", site.deepCopy().put("section", "history").put("title", "이력").put("content", "이력 메뉴를 연다"));
            CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
            var tips = taskKnowledge.owned(owner);
            Memory source = tips.getFirst();
            Memory target = tips.getLast();
            String base = "/api/v1/task-knowledge";
            String review = base + "/" + source.id() + "/review";
            var merge = json.createObjectNode().put("action", "MERGE").put("expectedRevision", source.revision())
                .put("targetId", target.id()).put("targetRevision", target.revision()).put("content", "첫 메뉴에서 이력 메뉴를 연다");

            taskKnowledge.revise(owner, target.id(), target.revision(), "상세 탭에서 사용 이력을 연다");
            assertThat(userRequest(dad, "POST", review, json.writeValueAsString(merge)).statusCode()).isEqualTo(409);
            assertThat(taskKnowledge.personal(owner, source.id()).revision()).isEqualTo(source.revision());
            assertThat(taskKnowledge.personal(owner, source.id()).retrieval()).isEqualTo(source.retrieval());
            assertThat(taskKnowledge.personal(owner, target.id()).content()).isEqualTo("상세 탭에서 사용 이력을 연다");

            merge.put("targetRevision", target.revision() + 1).put("content", "첫 메뉴의 상세 탭에서 사용 이력을 연다");
            assertThat(userRequest(dad, "POST", review, json.writeValueAsString(merge)).statusCode()).isEqualTo(204);
            Memory archived = taskKnowledge.personal(owner, source.id());
            assertThat(archived.retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
            assertThat(taskKnowledge.personal(owner, target.id()).content()).isEqualTo(merge.path("content").asString());
            assertThat(taskKnowledge.revisions(owner, target.id()).getLast().content()).isEqualTo("상세 탭에서 사용 이력을 연다");

            var selector = site.deepCopy().put("section", "access");
            assertThat(text(call("task_knowledge_write", selector.deepCopy().put("title", source.title()).put("content", source.content()))))
                .contains("보관했던 개인 요령을 고쳤다", source.id().toString());
            assertThat(taskKnowledge.personal(owner, source.id()).revision()).isEqualTo(archived.revision() + 1);
            assertThat(text(call("task_knowledge_read", selector))).contains(source.content());
            assertThat(taskKnowledge.personal(owner, target.id()).content()).isEqualTo(merge.path("content").asString());
            assertThat(taskKnowledge.revisions(owner, source.id()).getLast().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        } finally {
            allowedPeople.delete(allowed);
        }
    }


    @Test
    @DisplayName("화면이 부르는 개인 작업 지식 경로의 성공과 거절 응답이 계약과 맞는다")
    void taskKnowledgeHttpMatchesContract() throws Exception {
        var allowed = allowedPeople.save(AllowedPerson.of(dad.email(), dad.displayName(), "contract-tip-owner"));
        try {
            call("task_knowledge_write", json.createObjectNode().put("site", "https://example.org").put("section", "access")
                .put("title", "접근 요령").put("content", "첫 메뉴를 연다"));
            Memory row = only();
            String item = TASK_KNOWLEDGE + "/" + row.id();

            String site = body(userRequest(dad, "GET", TASK_KNOWLEDGE, null)).at("/0/site").asString();
            assertThat(body(userRequest(dad, "GET", TASK_KNOWLEDGE + "?site=" + site, null)).at("/0/items/0/id").asLong()).isEqualTo(row.id());
            String secret = json.writeValueAsString(json.createObjectNode().put("expectedRevision", row.revision()).put("content", "비밀번호: abc123!"));
            assertThat(userRequest(dad, "PATCH", item, secret).statusCode()).isEqualTo(400);
            String edit = json.writeValueAsString(json.createObjectNode().put("expectedRevision", row.revision()).put("content", "상세 탭을 연다"));
            assertThat(body(userRequest(dad, "PATCH", item, edit)).path("revision").asInt()).isEqualTo(row.revision() + 1);
            assertThat(body(userRequest(dad, "GET", item + "/revisions", null)).at("/0/content").asString()).isEqualTo("첫 메뉴를 연다");
            assertThat(userRequest(dad, "POST", item + "/propose", null).statusCode()).isEqualTo(204);
            assertThat(userRequest(dad, "DELETE", item, null).statusCode()).isEqualTo(204);
            assertThat(userRequest(dad, "POST", item + "/propose", null).statusCode()).isEqualTo(404);
            assertThat(body(userRequest(dad, "GET", TASK_KNOWLEDGE, null)).valueStream()).isEmpty();

            call("task_knowledge_write", json.createObjectNode().put("topic", "정산").put("title", "정산 절차").put("content", "양식을 연다"));
            CurrentUser owner = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), dad.role());
            Long siteless = taskKnowledge.owned(owner).getFirst().id();
            assertThat(userRequest(dad, "POST", TASK_KNOWLEDGE + "/" + siteless + "/propose", null).statusCode()).isEqualTo(422);
        } finally {
            allowedPeople.delete(allowed);
        }
    }


    @Test
    @DisplayName("작업 지식 목록의 출처 표시는 요청자 대화방이면 그 공개 번호를 conversationId 로 내고 다른 사용자 대화면 링크 없이 낸다")
    void taskKnowledgeProvenanceLinksToOwnRoom() throws Exception {
        var allowed = allowedPeople.save(AllowedPerson.of(dad.email(), dad.displayName(), "provenance-tip-owner"));
        AppUser other = users.save(AppUser.of("tip-provenance-other-" + UUID.randomUUID() + "@example.com", "다른 사용자", dad.groupId(), UserRole.ADMIN));
        Conversation room = conversations.save(Conversation.startedForRoom(dad.id(), "대화방", run.agentId(), Instant.now()));
        try {
            String roomRoot = McpCallSigner.newRoot();
            AgentExecution roomRun = McpCallSigner.running(executions, agents, dad.id(), room.id(), PROFILE, roomRoot);
            events.save(ExecutionEvent.builder().executionId(roomRun.id()).sequence(1000).eventType(ExecutionEventType.TOOL_STARTED)
                .toolName("mcp__gmail__read_message").occurredAt(Instant.now()).build());
            callFrom(roomRoot, "task_knowledge_write", json.createObjectNode().put("topic", "메일 정리").put("title", "메일 정리").put("content", "받은편지함을 연다"));
            // 사람이 묻지 않은 실행이라 바깥 글 표시와 함께 묻지 않은 실행 표시도 남는다. 둘 다 같은 대화방에서 왔다.
            assertThat(only().provenance().marks()).extracting(Mark::kind).contains(Kind.EXTERNAL);

            JsonNode marks = body(userRequest(dad, "GET", TASK_KNOWLEDGE, null)).at("/0/items/0/provenance");
            assertThat(marks.valueStream().map(mark -> mark.path("kind").asString())).contains("EXTERNAL");
            assertThat(marks.valueStream()).allSatisfy(mark -> {
                assertThat(mark.path("conversationId").asString()).isEqualTo(room.publicId().toString());
                assertThat(mark.path("executionId").isNull()).isTrue();
            });

            jdbc.update("update conversation set user_id = ? where id = ?", other.id(), room.id());
            JsonNode foreign = body(userRequest(dad, "GET", TASK_KNOWLEDGE, null)).at("/0/items/0/provenance");
            assertThat(foreign.valueStream()).isNotEmpty().allSatisfy(mark -> {
                assertThat(mark.path("conversationId").isNull()).isTrue();
                assertThat(mark.path("executionId").isNull()).isTrue();
            });
        } finally {
            jdbc.update("DELETE FROM conversation WHERE id = ?", room.id());
            allowedPeople.delete(allowed);
            users.delete(other);
        }
    }


    private ObjectNode editTip(Memory item, String content) {
        return json.createObjectNode().put("item_id", item.id()).put("expected_revision", item.revision()).put("content", content);
    }


    private JsonNode callFrom(String signedRoot, String tool, ObjectNode arguments) throws Exception {
        return body(send(McpCallSigner.withContext(json.writeValueAsString(request(tool, arguments)), token, signedRoot))).path("result");
    }


    private HttpResponse<String> userRequest(AppUser user, String method, String path, String content) throws Exception {
        var key = Keys.hmacShaKeyFor(auth.jwtSecret().getBytes(StandardCharsets.UTF_8));
        var jwt = Jwts.builder().subject(user.email()).signWith(key).compact();
        var payload = content == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(content);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + jwt)
            .header("Content-Type", "application/json")
            .method(method, payload)
            .build();
        return taskKnowledgeContract(client.send(request, HttpResponse.BodyHandlers.ofString()));
    }


    /** 개인 작업 지식 경로의 응답을 기억 영역 계약과 대조한다. 이 클래스가 부르는 다른 경로는 보지 않는다. */
    private static HttpResponse<String> taskKnowledgeContract(HttpResponse<String> response) throws Exception {
        return HttpResponseContract.check(response, "memory",
            uri -> uri.equals(TASK_KNOWLEDGE) || uri.startsWith(TASK_KNOWLEDGE + "/"));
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
        // 비슷한 주제로 돌려보내지면 모델처럼 같은 호출을 한 번 더 부른다. 같은 답에서 이미 보인 문서만 걸리면 만든다.
        // 이 클래스는 저장 규칙을 보므로 비슷한 주제 막기는 McpMemorySimilarTest 가 따로 본다
        JsonNode result = body(send(McpCallSigner.withContext(json.writeValueAsString(request(tool, arguments)), token, root))).path("result");
        return text(result).startsWith("status=similar_found")
            ? body(send(McpCallSigner.withContext(json.writeValueAsString(request(tool, arguments)), token, root))).path("result")
            : result;
    }


    private boolean invalid(ObjectNode arguments) throws Exception {
        return McpInvalidParams.is(body(send(McpCallSigner.withContext(json.writeValueAsString(request("knowledge_write", arguments)), token, root))));
    }


    private ObjectNode request(String tool, JsonNode arguments) {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        ObjectNode params = request.putObject("params");
        params.put("name", tool);
        params.set("arguments", arguments);
        return request;
    }


    private HttpResponse<String> send(String request) throws Exception {
        return client.send(mcpRequest(request), HttpResponse.BodyHandlers.ofString());
    }


    private HttpRequest mcpRequest(String request) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString(request))
            .build();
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
