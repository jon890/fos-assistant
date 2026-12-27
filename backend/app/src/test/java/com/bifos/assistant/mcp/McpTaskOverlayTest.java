package com.bifos.assistant.mcp;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.memory.taskknowledge.application.TaskOverlayRules;
import com.bifos.assistant.memory.taskknowledge.config.TaskOverlayProperties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.application.OwnTaskProposals;
import com.bifos.assistant.memory.taskknowledge.application.ServicePlaybookEdits;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalReviews;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalWriter;
import com.bifos.assistant.memory.taskknowledge.application.dto.ProposalRequest;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskProposalAcceptance;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskProposalView;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.shared.auth.AuthProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.HttpResponseContract;
import com.bifos.assistant.testsupport.McpInvalidParams;
import com.bifos.assistant.testsupport.TestPlaybookData;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

/** 사이트의 절에 덧대는 overlay 와 찾은 사람에게만 돌려주는 검토 전 제안을 실제 HTTP 경계에서 본다(docs/features/memory/task-knowledge/spec.md). */
@BackendIntegrationTest
class McpTaskOverlayTest {
    private static final String PROFILE = "mcp-task-overlay";
    private static final String TASK_KNOWLEDGE = "/api/v1/task-knowledge";
    private static final String SITE = "coupang";
    private static final String SECTION = "payment-history";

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
    ExecutionEventRepository events;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryCaptureService captures;

    @Autowired
    TaskKnowledge knowledge;

    @Autowired
    TaskKnowledgeTrail trail;

    @Autowired
    TaskProposalReviews proposals;

    @Autowired
    OwnTaskProposals ownProposals;

    @Autowired
    TaskProposalWriter writer;

    @Autowired
    ServicePlaybookEdits edits;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    McpToolRegistry registry;

    @Autowired
    TaskOverlayRules overlayRules;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser owner;
    private AppUser other;
    private AllowedPerson ownerEntry;
    private AllowedPerson otherEntry;
    private Agent agent;
    private String token;
    private Conversation conversation;
    private String root;
    private AgentExecution run;
    private int sequence;


    @BeforeEach
    void setUp() {
        TestPlaybookData.seed(jdbc);
        owner = users.save(AppUser.of("overlay-owner-" + UUID.randomUUID() + "@example.com", "검사사용자", 1L, UserRole.ADMIN));
        other = users.save(AppUser.of("overlay-other-" + UUID.randomUUID() + "@example.com", "다른사용자", 1L, UserRole.ADMIN));
        ownerEntry = allowedPeople.save(AllowedPerson.of(owner.email(), owner.displayName(), "overlay-owner"));
        otherEntry = allowedPeople.save(AllowedPerson.of(other.email(), other.displayName(), "overlay-other"));
        token = tokens.issue(PROFILE, "overlay").rawToken();
        agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedBy(owner.id(), "덧댄 요령 검사", agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, root);
    }


    @AfterEach
    void tearDown() {
        allowedPeople.delete(ownerEntry);
        allowedPeople.delete(otherEntry);
    }


    @Test
    @DisplayName("쓰기 도구의 스키마 파일이 알리는 overlay 한도는 저장이 보는 설정 값과 같다. 다르면 schemas/task_knowledge_write.json 을 설정에 맞춘다")
    void schemaStatesConfiguredOverlayLimits() {
        JsonNode overlay = json.valueToTree(registry.definitions().stream()
            .filter(tool -> tool.name() == McpToolName.TASK_KNOWLEDGE_WRITE).findFirst().orElseThrow().inputSchema()).path("properties").path("overlay");
        JsonNode line = overlay.path("items").path("properties");

        assertThat(new TaskOverlayProperties(overlay.path("maxItems").asInt(), line.path("about").path("maxLength").asInt(), line.path("text").path("maxLength").asInt()))
            .isEqualTo(overlayRules.limits());
    }


    @Test
    @DisplayName("사이트에는 자유 본문을 받지 않고 overlay 나 proposal 을 요구하며, 주제에는 두 칸을 받지 않는다")
    void separatesSiteAndTopicShapes() throws Exception {
        assertThat(invalid(site(SECTION).put("title", "결제").put("content", "메뉴를 연다"))).isTrue();
        assertThat(invalid(site(SECTION))).isTrue();
        assertThat(invalid(site(SECTION).put("proposal", "메뉴를 연다").put("expected_revision", 1))).isTrue();
        ObjectNode topic = json.createObjectNode().put("topic", "정산").put("title", "정산").put("content", "양식을 연다");
        topic.putArray("overlay");
        assertThat(invalid(topic)).isTrue();
    }


    @Test
    @DisplayName("절을 읽으면 공용 본문과 이 사용자의 overlay 가 한 번에 오고, 목록에는 표시만 있으며, 다른 사용자에게는 오지 않는다")
    void returnsOverlayWithSection() throws Exception {
        assertThat(write(overlay(SECTION, "배송 방법", "묶음 배송을 고른다"))).contains("overlay 를 남겼다");
        Memory row = only();
        assertThat(row.title()).isEqualTo("결제 내역");
        assertThat(row.content()).isEqualTo("- [늘 쓰는 옵션 · 대신함] 배송 방법: 묶음 배송을 고른다");

        assertThat(read(site(SECTION))).contains("결제일을 확인한다", "묶음 배송을 고른다", "memory:" + row.id() + "@r1", "#" + SECTION + "@r1");
        assertThat(read(json.createObjectNode().put("site", SITE))).contains("\"overlay\":true").doesNotContain("묶음 배송을 고른다");
        assertThat(read(site("returns"))).doesNotContain("묶음 배송을 고른다");
        assertThat(readAs(other, site(SECTION))).contains("결제일을 확인한다").doesNotContain("묶음 배송을 고른다", "\"overlay\"");
    }


    @Test
    @DisplayName("있는 overlay 는 읽은 버전을 줘야 바뀌고, 읽지 않고 쓰면 저장된 줄 없이 먼저 읽으라는 안내만 오며 절마다 하나만 남는다")
    void replacesOnlyReadRevision() throws Exception {
        write(overlay(SECTION, "배송 방법", "묶음 배송을 고른다"));
        ObjectNode next = overlay(SECTION, "배송 방법", "빠른 배송을 고른다");

        assertThat(write(next)).contains("task_knowledge_read").doesNotContain("묶음 배송");
        assertThat(write(next.put("expected_revision", 1))).as("버전만 맞히고 읽지 않았다").contains("task_knowledge_read").doesNotContain("묶음 배송");
        assertThat(only().content()).contains("묶음 배송");
        read(site(SECTION));
        assertThat(write(next.put("expected_revision", 1))).contains("overlay 를 고쳤다");
        assertThat(only().content()).contains("빠른 배송").doesNotContain("묶음 배송");
        assertThat(write(next.put("expected_revision", 1))).contains("이미 그대로다");
    }


    @Test
    @DisplayName("빈 배열은 그 절의 overlay 를 보관해 읽기에서 빼고, 대화에서 되돌리면 다시 온다")
    void archivesWithEmptyLinesAndRestores() throws Exception {
        write(overlay(SECTION, "배송 방법", "묶음 배송을 고른다"));
        read(site(SECTION));
        ObjectNode empty = site(SECTION).put("expected_revision", 1);
        empty.putArray("overlay");

        assertThat(write(empty)).contains("보관했다");
        assertThat(only().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(read(site(SECTION))).doesNotContain("묶음 배송");

        var capture = captures.capturesOf(user(owner), conversation.id()).getLast();
        assertThat(capture.capture().kind()).isEqualTo(MemoryCaptureKind.ARCHIVED);
        captures.undo(user(owner), capture.capture().id());
        assertThat(read(site(SECTION))).contains("묶음 배송");
    }


    @Test
    @DisplayName("없는 절, 웹 주소, 공용에 있는 줄, 줄 수 초과는 까닭을 알리고 한 줄도 저장하지 않으며, 비밀값은 되풀이하지 않는다")
    void refusesLinesWithReason() throws Exception {
        assertThat(write(overlay("no-such-section", "배송 방법", "묶음 배송을 고른다"))).contains("절이 아니다", SECTION + "(결제 내역)");
        assertThat(write(overlay(SECTION, "여는 곳", "https://example.org 를 연다"))).contains("웹 주소");
        assertThat(write(overlay(SECTION, "확인", "결제일을 확인한다."))).contains("공용 절에 이미 있는 줄");
        ObjectNode many = overlay(SECTION, "선택 0", "값 0");
        for (int index = 1; index <= 5; index++) {
            line(many, "선택 " + index, "값 " + index);
        }
        assertThat(write(many)).contains("5줄까지");
        ObjectNode mixed = overlay(SECTION, "배송 방법", "묶음 배송을 고른다");
        line(mixed, "기타", "비밀번호: abc123!");
        assertThat(write(mixed)).contains("2번째 줄", "비밀값").doesNotContain("abc123");
        assertThat(rows()).isEmpty();
    }


    @Test
    @DisplayName("붙을 공용 절이 없어진 overlay 는 목록에서 본문까지 오고 기억 화면에는 까닭이 붙은 정리 후보로 나온다")
    void keepsUnplacedOverlayVisible() throws Exception {
        write(overlay(SECTION, "배송 방법", "묶음 배송을 고른다"));
        jdbc.update("UPDATE memory SET document_key = ? WHERE id = ?", SITE + "--gone", only().id());

        assertThat(read(json.createObjectNode().put("site", SITE))).contains("\"unplaced\"", "묶음 배송을 고른다");
        JsonNode item = body(http(owner, "GET", TASK_KNOWLEDGE, null)).at("/0/items/0");
        assertThat(item.path("cleanupReasons").valueStream().map(JsonNode::asString)).containsExactly("UNPLACED");
        assertThat(item.at("/overlay/sectionExists").asBoolean()).isFalse();
    }


    @Test
    @DisplayName("사이트에서 일하지 않은 실행의 제안은 저장하지 않고, 일한 실행의 제안은 낸 사람에게만 검토 전 표시로 돌아온다")
    void returnsPendingOnlyToProposer() throws Exception {
        ObjectNode proposal = proposal(SECTION, "위쪽 메뉴에서 내역을 연다.");
        assertThat(write(proposal)).contains("저장하지 않았다");
        assertThat(open()).isEmpty();

        trail.visitHost(run.id(), "https://www.coupang.com");
        assertThat(write(proposal)).contains("공용 제안을 저장했다");
        TaskProposalView saved = open().getFirst();
        assertThat(read(site(SECTION))).contains("\"pending\"", "위쪽 메뉴에서 내역을 연다", "proposal:" + saved.id() + "@r", "결제일을 확인한다");
        assertThat(readAs(other, site(SECTION))).doesNotContain("위쪽 메뉴에서", "\"pending\"");
        assertThat(rows()).as("제안의 개인 사본을 두지 않는다").isEmpty();
    }


    @Test
    @DisplayName("개인정보가 든 제안은 거절하고 같은 호출의 overlay 는 남긴다")
    void savesPartsSeparately() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        for (String value : List.of(owner.email(), owner.displayName(), "010-1234-5678", "주문번호: TEST-123456")) {
            assertThat(write(proposal("returns", "내역을 열면 " + value))).contains("개인정보가 들어 있어");
        }
        ObjectNode both = overlay(SECTION, "배송 방법", "묶음 배송을 고른다").put("proposal", "내역을 열면 010-1234-5678 이 보인다.")
            .put("includes_unverified", false);
        assertThat(write(both)).contains("overlay 를 남겼다", "개인정보가 들어 있어");
        assertThat(only().content()).contains("묶음 배송");
        assertThat(open()).isEmpty();
    }


    @Test
    @DisplayName("같은 절의 새 제안은 옛 제안을 읽은 뒤에만 대신하고 열린 제안은 절마다 하나다")
    void replacesOwnProposalAfterRead() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));

        ObjectNode next = proposal(SECTION, "아래쪽 메뉴에서 내역을 연다.");
        assertThat(write(next)).contains("검토 전 제안이 있다", "task_knowledge_read").doesNotContain("위쪽 메뉴");
        assertThat(write(next)).as("안내를 받은 것은 읽은 것이 아니다").contains("검토 전 제안이 있다");
        read(site(SECTION));
        assertThat(open()).singleElement().satisfies(row -> assertThat(row.content()).contains("위쪽 메뉴"));
        assertThat(write(next)).contains("공용 제안을 저장했다");
        assertThat(open()).singleElement().satisfies(row -> assertThat(row.content()).contains("아래쪽 메뉴"));
    }


    @Test
    @DisplayName("승인이나 카드를 마친 뒤 이어 간 실행은 앞 실행이 읽은 제안을 다시 읽지 않고 고친다. 빠지면 로그인을 마친 비서의 첫 저장이 거절된다")
    void continuedRunKeepsReadsOfPreviousRun() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        read(site(SECTION));

        continueRun(true);

        assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).contains("공용 제안을 저장했다");
        assertThat(open()).singleElement().satisfies(row -> assertThat(row.content()).contains("아래쪽 메뉴"));
    }


    @Test
    @DisplayName("사용자가 부탁한 일은 카드를 마친 뒤의 실행이 같은 질문을 이으므로 앞에서 읽은 제안을 고친다. 다른 질문의 답은 다시 읽는다")
    void sameQuestionKeepsReadsOfPreviousRun() throws Exception {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "내역을 확인해 줘", Instant.now()));
        ChatMessage another = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), "다른 일도 해 줘", Instant.now()));
        questions.link(run.id(), question.id());
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        read(site(SECTION));

        continueRun(false);
        questions.link(run.id(), another.id());
        assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).as("다른 질문").contains("검토 전 제안이 있다");

        continueRun(false);
        questions.link(run.id(), question.id());
        assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).as("같은 질문").contains("공용 제안을 저장했다");
    }


    @Test
    @DisplayName("이어 간 실행이라도 앞 실행이 읽은 뒤 제안이 바뀌었으면 다시 읽게 한다. 빠지면 그 사이 바뀐 내용이 사라진다")
    void continuedRunRereadsChangedProposal() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        read(site(SECTION));
        jdbc.update("UPDATE memory SET revision = revision + 1 WHERE id = ?", open().getFirst().id());

        continueRun(true);

        assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).contains("검토 전 제안이 있다");
        assertThat(open()).singleElement().satisfies(row -> assertThat(row.content()).contains("위쪽 메뉴"));
    }


    @Test
    @DisplayName("이어 간 실행이 아닌 다음 답은 같은 session 이어도 앞 답이 읽은 것으로 고치지 못하고 다시 읽는다")
    void ordinaryNextRunDoesNotKeepReads() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        read(site(SECTION));

        continueRun(false);

        assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).contains("검토 전 제안이 있다");
    }


    @Test
    @DisplayName("관리자가 그 절을 고치면 검토 전 제안은 더 오지 않고 양쪽 목록에 대상 절이 바뀌었다고 나오며, 다른 절을 고친 것은 상관없다")
    void dropsPendingWhenSectionChanges() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        String key = SITE + "--file--main";
        String original = jdbc.queryForObject("SELECT content FROM memory WHERE document_key = ?", String.class, key);
        try {
            jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", original.replace("반품 방법을", "반품 기한을"), key);
            assertThat(read(site(SECTION))).contains("위쪽 메뉴에서");
            jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", original.replace("결제일을 확인한다", "결제일과 금액을 본다"), key);
            assertThat(read(site(SECTION))).doesNotContain("위쪽 메뉴에서");
            assertThat(open()).singleElement().satisfies(row -> assertThat(row.sectionChanged()).isTrue());
            assertThat(ownProposals.list(user(owner))).singleElement().satisfies(row -> assertThat(row.sectionChanged()).isTrue());
        } finally {
            jdbc.update("UPDATE memory SET content = ? WHERE document_key = ?", original, key);
        }
    }


    @Test
    @DisplayName("제안대로 하다 막히면 그 사람만 제안에서 빠지고, 남은 제안자가 없으면 원문을 비우고 닫는다")
    void failedPendingLeavesProposal() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        Long id = open().getFirst().id();
        read(site(SECTION));

        assertThat(result("failed", null, "proposal:" + id + "@r1")).contains("1개");
        assertThat(memories.findById(id)).hasValueSatisfying(row -> {
            assertThat(row.status()).isEqualTo(MemoryStatus.REJECTED);
            assertThat(row.content()).isEmpty();
        });
        assertThat(read(site(SECTION))).doesNotContain("위쪽 메뉴에서");
    }


    @Test
    @DisplayName("사람이 말해 준 사이트의 사실은 그 사이트에 가지 않아도 제안으로 저장하고, 웹을 읽은 대화와 browser 는 저장하지 않는다")
    void storesSpokenFact() throws Exception {
        asked("내역은 위쪽 메뉴에 있어. 기억해 줘");
        assertThat(write(proposal("popups", "닫기 단추가 아래에 있다.").put("site", "browser"))).contains("저장하지 않았다");
        read(site(SECTION));
        assertThat(write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."))).contains("공용 제안을 저장했다");
        assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).contains("검토 전 제안이 있다");
        read(site(SECTION));
        assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).as("말로 들은 자기 제안을 읽은 대화다").contains("공용 제안을 저장했다");

        toolStarted("web_search", null);
        assertThat(write(proposal("returns", "아래쪽에서 반품을 연다."))).contains("저장하지 않았다");
    }


    @Test
    @DisplayName("같은 글을 다시 내면 이번 실행이 지금 절을 읽었을 때만 대상 절이 바뀜 표시가 풀리고 다시 온다")
    void rebasesOnlyAfterReadingCurrentSection() throws Exception {
        ObjectNode proposal = proposal(SECTION, "위쪽 메뉴에서 내역을 연다.");
        trail.visitHost(run.id(), "https://www.coupang.com");
        read(site(SECTION));
        write(proposal);
        withEditedSection(() -> {
            assertThat(write(proposal)).contains("공용 제안을 저장했다");
            assertThat(open()).as("고치기 전 절을 읽은 실행이 늦게 냈다").singleElement().satisfies(row -> assertThat(row.sectionChanged()).isTrue());

            nextRun();
            trail.visitHost(run.id(), "https://www.coupang.com");
            assertThat(write(proposal)).contains("공용 제안을 저장했다");
            assertThat(open()).as("앞 답에서만 읽었다").singleElement().satisfies(row -> assertThat(row.sectionChanged()).isTrue());

            assertThat(read(site(SECTION))).doesNotContain("위쪽 메뉴에서");
            assertThat(write(proposal)).contains("공용 제안을 저장했다");
            assertThat(open()).singleElement().satisfies(row -> assertThat(row.sectionChanged()).isFalse());
            assertThat(read(site(SECTION))).contains("위쪽 메뉴에서");
        });
    }


    @Test
    @DisplayName("받아들인 제안과 같은 글은 이번 실행이 지금 절을 읽었을 때만 다시 열고, 목록에서 없는 것을 본 절도 읽은 것으로 본다")
    void reopensAcceptedOnlyAfterReadingCurrentSection() throws Exception {
        for (String section : List.of(SECTION, "new-section")) {
            nextRun();
            trail.visitHost(run.id(), "https://www.coupang.com");
            ObjectNode proposal = proposal(section, "위쪽 메뉴에서 내역을 연다.");
            write(proposal);
            jdbc.update("UPDATE memory SET status = 'ACCEPTED', content = '' WHERE id = ?", open().getFirst().id());

            assertThat(write(proposal)).contains("이미 처리됐다");
            assertThat(open()).isEmpty();
            read(SECTION.equals(section) ? site(section) : json.createObjectNode().put("site", SITE));
            assertThat(write(proposal)).contains("공용 제안을 저장했다");
            assertThat(open()).singleElement().satisfies(row -> assertThat(row.content()).contains("위쪽 메뉴에서"));
            jdbc.update("DELETE FROM memory WHERE id = ?", open().getFirst().id());
        }
    }


    @Test
    @DisplayName("같은 글을 사이트에서 일한 실행과 사용자의 말로 섞어 내면 순서와 상관없이 말로 들은 제안이 아니다")
    void mixedProposalIsNotHeard() throws Exception {
        for (boolean spokenFirst : List.of(true, false)) {
            ObjectNode proposal = proposal(SECTION, "위쪽 메뉴에서 내역을 연다. " + spokenFirst);
            submit(proposal, spokenFirst);
            assertThat(heard()).isEqualTo(spokenFirst);
            assertThat(open().getFirst().includesHeard()).isEqualTo(spokenFirst);
            submit(proposal, !spokenFirst);
            assertThat(heard()).isFalse();
            assertThat(open().getFirst().includesHeard()).as("관리자에게 보일 표시는 남는다").isTrue();
            submit(proposal, true);
            assertThat(heard()).as("사용자가 같은 말을 또 해도 돌아가지 않는다").isFalse();
            jdbc.update("DELETE FROM memory WHERE id = ?", open().getFirst().id());
        }
    }


    @Test
    @DisplayName("들은 사실로 낸 제안을 사이트에서 일한 실행이 새 글이나 닫혔던 글로 대신해도 화면 미확인 표시가 남고, 사이트에서만 찾은 길에는 없다")
    void keepsHeardMarkWhenReplaced() throws Exception {
        ObjectNode found = proposal(SECTION, "아래쪽 메뉴에서 내역을 연다.");
        submit(found, false);
        assertThat(open().getFirst().includesHeard()).isFalse();
        ownProposals.withdraw(user(owner), open().getFirst().id());

        for (ObjectNode next : List.of(found, proposal(SECTION, "가운데 메뉴에서 내역을 연다."))) {
            submit(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."), true);
            assertThat(open().getFirst().includesHeard()).isTrue();
            nextRun();
            read(site(SECTION));
            trail.visitHost(run.id(), "https://www.coupang.com");
            assertThat(write(next)).contains("공용 제안을 저장했다");
            assertThat(open()).singleElement().satisfies(row -> {
                assertThat(row.content()).isEqualTo(next.path("proposal").asString());
                assertThat(row.includesHeard()).isTrue();
            });
            assertThat(heard()).as("섞인 글을 사용자의 말로만 보지 않는다").isFalse();
            ownProposals.withdraw(user(owner), open().getFirst().id());
            conversation = conversations.save(Conversation.startedBy(owner.id(), "다음 대화", agent.id(), Instant.now()));
        }
    }


    @Test
    @DisplayName("들은 제안대로 하다 막혔다고 먼저 적고 새 제안을 내도 같은 답과 다음 답, 중지되거나 실패한 답의 다음 답 모두 표시가 남고, 다른 절이나 다른 대화의 새 제안에는 붙지 않는다")
    void keepsHeardMarkAfterFailure() throws Exception {
        for (String before : List.of("같은 답", "RUNNING", "CANCELLED", "FAILED")) {
            submit(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."), true);
            Long id = open().getFirst().id();
            nextRun();
            trail.visitHost(run.id(), "https://www.coupang.com");
            read(site(SECTION));
            assertThat(result("failed", null, "proposal:" + id + "@r" + memories.findById(id).orElseThrow().revision())).contains("1개");
            assertThat(open()).isEmpty();
            if (!"같은 답".equals(before)) {
                jdbc.update("UPDATE agent_execution SET status = ? WHERE id = ?", before, run.id());
                nextRun();
                trail.visitHost(run.id(), "https://www.coupang.com");
            }

            assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).contains("공용 제안을 저장했다");
            assertThat(open()).singleElement().satisfies(row -> assertThat(row.includesHeard()).as("막힘을 적은 답: " + before).isTrue());
            assertThat(write(proposal("returns", "아래쪽에서 반품을 연다."))).contains("공용 제안을 저장했다");
            assertThat(open()).filteredOn(row -> "returns".equals(row.section())).singleElement()
                .satisfies(row -> assertThat(row.includesHeard()).isFalse());

            jdbc.update("DELETE FROM memory WHERE scope = 'SERVICE' AND task_proposal IS NOT NULL");
            conversation = conversations.save(Conversation.startedBy(owner.id(), "다음 대화", agent.id(), Instant.now()));
            submit(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."), false);
            assertThat(open().getFirst().includesHeard()).isFalse();
            jdbc.update("DELETE FROM memory WHERE scope = 'SERVICE' AND task_proposal IS NOT NULL");
        }
    }


    @Test
    @DisplayName("기본 대화에서 읽은 들은 제안의 표시는 요약이 붙는 바로 다음 session 의 새 제안까지 남고, 그다음 session 에서 확인한 제안에는 붙지 않는다")
    void carriesHeardMarkOnlyToNextSession() throws Exception {
        Conversation talk = conversation;
        Conversation room = conversations.save(Conversation.startedForRoom(owner.id(), "기본 대화", agent.id(), Instant.now()));
        int day = 0;
        for (int later : List.of(1, 2)) {
            conversation = talk;
            submit(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."), true);
            Long id = open().getFirst().id();
            conversation = room;
            nextSession(++day);
            read(site(SECTION));
            assertThat(result("failed", null, "proposal:" + id + "@r" + memories.findById(id).orElseThrow().revision())).contains("1개");
            for (int session = 0; session < later; session++) {
                nextSession(++day);
            }
            trail.visitHost(run.id(), "https://www.coupang.com");

            assertThat(write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."))).contains("이 사용자에게만 돌아온다");
            assertThat(open()).singleElement().satisfies(row -> assertThat(row.includesHeard()).as("읽은 뒤 " + later + "번째 session").isEqualTo(later == 1));
            jdbc.update("DELETE FROM memory WHERE scope = 'SERVICE' AND task_proposal IS NOT NULL");
        }
    }


    @Test
    @DisplayName("사이트에서 일한 실행도 확인하지 않은 내용이 있다고 알리면 표시가 붙고, 사이트에 가지 않은 실행은 확인했다고 알려도 표시가 붙는다")
    void marksUnverifiedProposal() throws Exception {
        submit(proposal(SECTION, "위쪽 메뉴에서 내역을 연다.").put("includes_unverified", true), false);
        assertThat(open().getFirst().includesHeard()).isTrue();
        assertThat(heard()).as("사이트에서 읽은 글이 섞였을 수 있다").isFalse();
        ownProposals.withdraw(user(owner), open().getFirst().id());

        submit(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."), true);
        assertThat(open().getFirst().includesHeard()).as("비서의 거짓보다 서버 기록이 앞선다").isTrue();
        assertThat(heard()).isTrue();
    }


    @Test
    @DisplayName("확인 여부가 빠진 제안은 저장하지 않고 값을 넣어 다시 내라고 알리며, 참거짓이 아니거나 제안 없이 온 값은 인자 오류다")
    void requiresUnverifiedFlag() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        ObjectNode missing = overlay(SECTION, "배송 방법", "묶음 배송을 고른다").put("proposal", "위쪽 메뉴에서 내역을 연다.");
        assertThat(write(missing)).contains("overlay 를 남겼다", "includes_unverified 가 없다");
        assertThat(open()).isEmpty();
        assertThat(invalid(site(SECTION).put("proposal", "위쪽 메뉴에서 내역을 연다.").put("includes_unverified", "false"))).isTrue();
        assertThat(invalid(overlay(SECTION, "배송 방법", "묶음 배송을 고른다").put("includes_unverified", true))).isTrue();
    }


    @Test
    @DisplayName("관리자가 확인한 막힘은 같은 까닭이면 닫힌 채 두고, 다른 까닭이 오면 그 까닭으로 다시 연다")
    void reopensConfirmedBlockWithNewReason() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        read(site(SECTION));
        int failures = failures();
        String first = "내역 화면에 기간 단추가 없고 연도 목록만 있다.";
        String second = "내역 메뉴를 누르면 빈 화면만 나온다.";
        try {
            result("failed", first, shared());
            TaskProposalView block = open().getFirst();
            proposals.accept(owner.id(), block.id(), new TaskProposalAcceptance(block.revision(), null, null, null, null));

            result("failed", " " + first.replace("없고 ", "없고  "), shared());
            assertThat(open()).as("빈칸만 다른 같은 까닭").isEmpty();
            result("failed", second, shared());
            result("failed", first, shared());
            assertThat(open()).singleElement().satisfies(row -> {
                assertThat(row.id()).isEqualTo(block.id());
                assertThat(row.content()).as("열린 줄은 다시 열 때의 까닭을 둔다").isEqualTo(second);
            });
        } finally {
            jdbc.update("UPDATE memory SET failure_count = ? WHERE id = ?", failures, main());
        }
    }


    @Test
    @DisplayName("뒤에 생긴 칸이 없는 옛 제안도 읽어 표시 없이 목록에 내고 막힘을 적을 수 있다")
    void readsProposalWithoutNewFields() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        Long id = open().getFirst().id();
        ObjectNode saved = (ObjectNode)json.readTree(jdbc.queryForObject("SELECT task_proposal FROM memory WHERE id = ?", String.class, id));
        assertThat(saved.has("includesHeard")).isTrue();
        saved.remove(List.of("heard", "includesHeard", "failedProposers", "blockReason"));
        jdbc.update("UPDATE memory SET task_proposal = ? FORMAT JSON WHERE id = ?", json.writeValueAsString(saved), id);

        assertThat(open()).singleElement().satisfies(row -> assertThat(row.includesHeard()).isFalse());
        assertThat(read(site(SECTION))).contains("위쪽 메뉴에서");
        assertThat(result("failed", null, "proposal:" + id + "@r1")).contains("1개");
        assertThat(open()).isEmpty();
    }


    @Test
    @DisplayName("막혔다고 적은 제안을 같은 글로 다시 내 줄이 열려 있어도 결과를 빠뜨렸다고 다시 알리지 않는다")
    void doesNotRemindFailedPending() throws Exception {
        ObjectNode proposal = proposal(SECTION, "위쪽 메뉴에서 내역을 연다.");
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal);
        writer.submitFromExecution(user(other), new ProposalRequest(-1L, null, null, Set.of(), SITE, SECTION, "위쪽 메뉴에서 내역을 연다.", true, true));
        String pending = "proposal:" + open().getFirst().id() + "@r1";
        read(site(SECTION));
        assertThat(result("failed", null, pending)).contains("1개");
        write(proposal);
        assertThat(open()).singleElement().satisfies(row -> {
            assertThat(row.proposerCount()).isEqualTo(2);
            assertThat(row.revision()).as("읽은 참조와 같은 버전이다").isEqualTo(1);
        });

        assertThat(result("followed", null, shared())).contains("1개").doesNotContain(pending);
    }


    @Test
    @DisplayName("막혔다고 적은 제안은 같은 글을 다시 내도 그 사람에게 오지 않고, 같은 제안을 낸 다른 사람에게는 그대로 온다")
    void failedTextNeverReturnsToProposer() throws Exception {
        ObjectNode proposal = proposal(SECTION, "위쪽 메뉴에서 내역을 연다.");
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal);
        writer.submitFromExecution(user(other), new ProposalRequest(-1L, null, null, Set.of(), SITE, SECTION, "위쪽 메뉴에서 내역을 연다.", true, true));
        Long id = open().getFirst().id();
        read(site(SECTION));

        assertThat(result("failed", null, "proposal:" + id + "@r1")).contains("1개");
        assertThat(open()).singleElement().satisfies(row -> assertThat(row.proposerCount()).isEqualTo(1));
        assertThat(write(proposal)).contains("공용 제안을 저장했다", "이 사용자에게도 돌아오지 않는다").doesNotContain("이 사용자에게만");
        assertThat(open()).singleElement().satisfies(row -> assertThat(row.proposerCount()).isEqualTo(2));
        assertThat(read(site(SECTION))).doesNotContain("위쪽 메뉴에서");
        assertThat(readAs(other, site(SECTION))).contains("위쪽 메뉴에서");
    }


    @Test
    @DisplayName("앞 답에서 읽은 제안, 새 제안이 먼저 대신한 제안, 읽은 뒤 다시 열린 제안도 막힘을 적고 읽지 않은 제안은 적지 않는다")
    void recordsFailureInAnyOrder() throws Exception {
        ObjectNode first = proposal(SECTION, "위쪽 메뉴에서 내역을 연다.");
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(first);
        String ref = "proposal:" + open().getFirst().id() + "@r1";
        assertThat(result("failed", null, ref)).contains("0개", "읽은 기록이 없어", ref);
        read(site(SECTION));

        nextRun();
        trail.visitHost(run.id(), "https://www.coupang.com");
        read(site(SECTION));
        write(proposal(SECTION, "아래쪽 메뉴에서 내역을 연다."));
        assertThat(result("failed", null, ref)).as("새 제안이 먼저 대신했다").contains("1개");
        assertThat(result("failed", null, ref)).as("이미 적었다").contains("0개");
        ownProposals.withdraw(user(owner), open().getFirst().id());
        write(first);
        assertThat(read(site(SECTION))).doesNotContain("위쪽 메뉴에서");
        ownProposals.withdraw(user(owner), open().getFirst().id());

        ObjectNode again = proposal("returns", "아래쪽에서 반품을 연다.");
        write(again);
        Long id = open().getFirst().id();
        read(site("returns"));
        ownProposals.withdraw(user(owner), id);
        write(again);
        assertThat(memories.findById(id).orElseThrow().revision()).isGreaterThan(1);
        nextRun();
        assertThat(result("failed", null, "proposal:" + id + "@r1")).as("앞 답에서 읽었고 그 뒤 다시 열렸다").contains("1개");
        assertThat(open()).isEmpty();
    }


    @Test
    @DisplayName("공용 절로 끝냈다고만 적으면 읽은 검토 전 제안의 결과를 빠뜨렸다고 본문 없이 알린다")
    void remindsUnreportedPending() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        String pending = "proposal:" + open().getFirst().id() + "@r1";
        read(site(SECTION));

        assertThat(result("followed", null, shared())).contains("1개", pending, "failed").doesNotContain("위쪽 메뉴");
        assertThat(open()).as("써 보았는지는 비서만 안다").hasSize(1);
        assertThat(result("failed", null, pending)).contains("1개").doesNotContain(pending);
        assertThat(result("followed", null, shared())).doesNotContain(pending);
    }


    @Test
    @DisplayName("공용 절의 막힘은 막힌 화면과 까닭을 받아야 적고 개인정보가 든 까닭은 거절하며, 자기 제안의 막힘은 까닭이 없어도 적는다")
    void requiresReasonForSharedBlock() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        String pending = "proposal:" + open().getFirst().id() + "@r1";
        read(site(SECTION));
        int failures = failures();

        assertThat(result("failed", null, shared(), pending)).contains("reason 이 없다", "검토 전 제안의 막힘은 적었다");
        assertThat(open()).isEmpty();
        for (String value : List.of(owner.email(), owner.displayName(), "010-1234-5678", "주문번호: TEST-123456")) {
            assertThat(result("failed", "내역 화면에 " + value + " 만 보인다.", shared())).contains("개인정보가 들어 있어").doesNotContain(value);
        }
        assertThat(open()).isEmpty();
        assertThat(failures()).as("다시 부를 때 한 번만 센다").isEqualTo(failures);

        String reason = "내역 화면에 절이 말한 기간 단추가 없고 연도 목록만 있다.";
        assertThat(result("failed", reason, shared())).contains("1개");
        assertThat(result("failed", "연도만 고를 수 있어 기간을 정하지 못한다.", shared())).contains("1개");
        assertThat(failures()).isEqualTo(failures + 2);
        assertThat(open()).as("같은 버전의 같은 절은 하나로 묶는다").singleElement().satisfies(row -> {
            assertThat(row.kind()).isEqualTo("BLOCKED");
            assertThat(row.content()).isEqualTo(reason);
        });
        jdbc.update("UPDATE memory SET failure_count = ? WHERE id = ?", failures, main());
    }


    private Long main() {
        return jdbc.queryForObject("SELECT id FROM memory WHERE document_key = ?", Long.class, SITE + "--file--main");
    }


    private int failures() {
        return jdbc.queryForObject("SELECT failure_count FROM memory WHERE id = ?", Integer.class, main());
    }


    /** 지금 버전의 공용 절 참조다. */
    private String shared() {
        return "file:" + main() + "#" + SECTION + "@r" + memories.findById(main()).orElseThrow().revision();
    }


    private String result(String outcome, String reason, String... refs) throws Exception {
        ObjectNode arguments = json.createObjectNode().put("outcome", outcome);
        if (reason != null) {
            arguments.put("reason", reason);
        }
        List.of(refs).forEach(arguments.putArray("refs")::add);
        return text(call(root, "task_knowledge_result", arguments));
    }


    private void submit(ObjectNode proposal, boolean spoken) throws Exception {
        nextRun();
        asked("내역은 위쪽 메뉴에 있어");
        if (!spoken) {
            trail.visitHost(run.id(), "https://www.coupang.com");
        }
        assertThat(write(proposal)).contains("공용 제안을 저장했다");
    }


    @Test
    @DisplayName("출처 표시가 있는 overlay 를 읽은 대화는 주인이 뒤에 고쳐도 말로 들은 사실을 받지 않고, 고친 뒤 새로 읽은 대화는 받는다")
    void countsMarkedOverlayAsOfReading() throws Exception {
        asked("묶음 배송으로 해 줘");
        read(site(SECTION));
        write(overlay(SECTION, "배송 방법", "묶음 배송을 고른다"));
        assertThat(only().provenance().isEmpty()).as("공용 절만 읽고 남긴 overlay").isTrue();
        read(site(SECTION));
        assertThat(write(proposal("returns", "아래쪽에서 반품을 연다."))).contains("공용 제안을 저장했다");

        toolStarted("web_search", null);
        assertThat(write(overlay(SECTION, "배송 방법", "빠른 배송을 고른다").put("expected_revision", 1))).contains("overlay 를 고쳤다");
        assertThat(only().provenance().isEmpty()).isFalse();

        nextConversation();
        read(site(SECTION));
        assertThat(write(proposal("returns", "가운데에서 반품을 연다."))).contains("저장하지 않았다");
        String lines = "{\"expectedRevision\":2,\"lines\":[{\"kind\":\"DO_NOT\",\"mode\":\"ADD\",\"about\":\"추가 구매\",\"text\":\"담지 않는다\"}]}";
        body(http(owner, "PATCH", TASK_KNOWLEDGE + "/" + only().id(), lines));
        assertThat(only().provenance().isEmpty()).isTrue();
        assertThat(write(proposal("returns", "가운데에서 반품을 연다."))).as("이미 바깥 글을 받은 대화다").contains("저장하지 않았다");

        nextConversation();
        read(site(SECTION));
        assertThat(write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."))).contains("공용 제안을 저장했다");
    }


    @Test
    @DisplayName("사이트에서 읽어 만든 제안이나 주제 요령을 읽은 대화에서는 말로 들은 사실을 받지 않는다")
    void countsUnheardProposalAndTopic() throws Exception {
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal(SECTION, "위쪽 메뉴에서 내역을 연다."));
        write(json.createObjectNode().put("topic", "정산").put("title", "정산").put("content", "양식을 연다"));

        for (ObjectNode seen : List.of(site(SECTION), json.createObjectNode().put("topic", "정산"), json.createObjectNode().put("topic", "휴가"))) {
            nextConversation();
            read(json.createObjectNode().put("site", SITE));
            read(seen);
            assertThat(write(proposal("returns", "아래쪽에서 반품을 연다."))).contains("저장하지 않았다");
        }
    }


    @Test
    @DisplayName("읽기의 출처 줄이 없거나 같은 실행의 겹친 호출 id 가운데 하나가 빠지면 다른 실행의 줄로 채우지 않고 바깥 글로 본다")
    void pairsOriginWithExecutionAndCall() throws Exception {
        ObjectNode fact = proposal("returns", "아래쪽에서 반품을 연다.");
        asked("반품은 아래쪽에 있어");
        toolStarted(TaskKnowledgeTrail.READ_TOOL, "call_lost");
        assertThat(write(fact)).as("기록이 없다").contains("저장하지 않았다");

        nextConversation();
        read(site(SECTION), "call_same");
        toolStarted(TaskKnowledgeTrail.READ_TOOL, "call_same");
        AgentExecution first = run;
        nextRun();
        asked("반품은 아래쪽에 있어");
        trail.origin(run.id(), false, "call_same");
        assertThat(write(fact)).as("같은 id 두 건 가운데 한 건만 남았다").contains("저장하지 않았다");
        trail.origin(first.id(), false, "call_same");
        assertThat(write(fact)).contains("공용 제안을 저장했다");
    }


    @Test
    @DisplayName("도구 사건을 다 받지 못한 실행이 있는 대화에서는 말로 들은 사실을 받지 않고, 다 받은 실행과 받는 중인 실행은 막지 않는다")
    void countsMissedEventsAsOutside() throws Exception {
        ObjectNode fact = proposal("returns", "아래쪽에서 반품을 연다.");
        observed(false);
        nextRun();
        asked("반품은 아래쪽에 있어");
        assertThat(write(fact)).contains("저장하지 않았다");
        assertThat(open()).isEmpty();

        nextConversation();
        observed(true);
        nextRun();
        asked("반품은 아래쪽에 있어");
        run.beginEventObservation();
        run = executions.save(run);
        assertThat(write(fact)).contains("공용 제안을 저장했다");
    }


    @Test
    @DisplayName("브라우저 절이 있는 사이트에서 이 실행에 보이지 않는 공용 절로 낸 제안은 저장하지 않고 보이는 절 목록을 알리며, 보이는 절과 새 절은 저장해 돌려준다")
    void refusesProposalToHiddenSection() throws Exception {
        var main = edits.read(SITE, PlaybookFormat.MAIN).file();
        jdbc.update("UPDATE memory SET content = ? WHERE id = ?", main.content() + "\n## 주문 열기 {#browser-orders}\n주문 목록을 연다.\n", main.id());
        try {
            trail.visitHost(run.id(), "https://www.coupang.com");
            for (String text : List.of("오른쪽 위 메뉴에서 결제 내역을 연다.", "왼쪽 아래 메뉴에서 결제 내역을 연다.")) {
                assertThat(write(proposal(SECTION, text))).contains("보이는 절이 아니다", "browser-orders(주문 열기)")
                    .doesNotContain(SECTION + "(", "검토 전 제안이 있다");
            }
            assertThat(open()).isEmpty();

            for (String section : List.of("browser-orders", "gift-card")) {
                String text = section + " 화면은 왼쪽 메뉴에서 연다.";
                assertThat(write(proposal(section, text))).contains("공용 제안을 저장했다");
                assertThat(read(site(section))).contains("\"pending\"", text);
            }
            assertThat(open()).hasSize(2);
        } finally {
            jdbc.update("UPDATE memory SET content = ? WHERE id = ?", main.content(), main.id());
        }
    }


    @Test
    @DisplayName("관리자가 지운 사이트는 다음 실행의 목록과 절 읽기에서 모두 사라진다")
    void hidesDeletedSiteFromNextRun() throws Exception {
        Map<String, Integer> revisions = new LinkedHashMap<>();
        List<Long> ids = new ArrayList<>();
        PlaybookFormat.FILES.forEach(path -> {
            var file = edits.read(SITE, path).file();
            revisions.put(path, file.revision());
            ids.add(file.id());
        });
        // 풀 수 없는 이름을 주면 사이트 목록이 온다
        ObjectNode siteList = json.createObjectNode().put("site", "모르는 가게");
        assertThat(read(siteList)).contains("\"" + SITE + "\"");
        assertThat(read(site(SECTION))).contains("결제일을 확인한다");
        try {
            edits.delete(owner.id(), SITE, revisions);
            nextRun();

            assertThat(read(siteList)).contains("\"oliveyoung\"").doesNotContain("\"" + SITE + "\"");
            assertThat(read(site(SECTION))).doesNotContain("결제일을 확인한다");
        } finally {
            ids.forEach(id -> jdbc.update("DELETE FROM memory_revision WHERE memory_id = ? AND change_type = 'DELETED'", id));
            TestPlaybookData.seed(jdbc);
        }
    }


    @Test
    @DisplayName("공용 원문이 없는 사이트는 낸 사람의 제안과 overlay 만으로 다음 읽기를 답하고 다른 사용자에게는 없다")
    void readsUnregisteredSite() throws Exception {
        trail.visitHost(run.id(), "https://문서예시.com");
        ObjectNode write = proposal("application-form", "신청서를 먼저 내려받는다.").put("site", "https://문서예시.com");
        assertThat(write(write)).contains("공용 제안을 저장했다");
        assertThat(open()).singleElement().satisfies(row -> assertThat(row.kind()).isEqualTo("NEW_PLAYBOOK"));

        ObjectNode index = json.createObjectNode().put("site", "https://문서예시.com");
        assertThat(read(index)).contains("\"unregistered\"", "application-form").doesNotContain("신청서를 먼저");
        assertThat(read(index.deepCopy().put("section", "application-form"))).contains("신청서를 먼저 내려받는다");
        assertThat(readAs(other, index)).doesNotContain("application-form");
    }


    @Test
    @DisplayName("브라우저 공통은 본문 전체와 덧댄 줄을 함께 주고, 화면 도구를 쓴 트리의 제안만 저장한다")
    void readsBrowserCommon() throws Exception {
        TestPlaybookData.seedCommon(jdbc);
        Long id = jdbc.queryForObject("SELECT id FROM memory WHERE document_key = 'browser--file--main'", Long.class);
        assertThat(write(overlay("popups", "광고 창", "다시 보지 않기를 고른다").put("site", "browser"))).contains("overlay 를 남겼다");
        assertThat(read(json.createObjectNode().put("site", "browser")))
            .contains("## 먼저 화면 읽기", "\"overlays\"", "다시 보지 않기를 고른다", "file:" + id + "#all@r1");
        trail.visitScreen(run.id(), "https://www.example.com/");
        assertThat(write(proposal("popups", "닫기 단추가 아래에 있을 수 있다.").put("site", "browser"))).contains("공용 제안을 저장했다");
        assertThat(read(json.createObjectNode().put("site", "browser"))).contains("\"pendings\"", "닫기 단추가 아래에");
    }


    @Test
    @DisplayName("공용 playbook 이 있는 사이트의 이름을 주제로 주면 저장하지 않고 사이트로 다시 부르게 한다")
    void refusesSiteAsTopic() throws Exception {
        assertThat(write(json.createObjectNode().put("topic", "쿠팡").put("title", "쿠팡").put("content", "내역 메뉴를 연다")))
            .contains("site 에 coupang");
        assertThat(rows()).isEmpty();
    }


    @Test
    @DisplayName("한 절에서 받는 개인 글은 정한 상한 안이라 줄과 제안을 가득 채워도 그 크기를 넘지 않는다")
    void overlayStaysSmall() throws Exception {
        String before = read(site(SECTION));
        ObjectNode full = overlay(SECTION, "가".repeat(30), "나".repeat(120));
        for (int index = 1; index < 5; index++) {
            line(full, "가".repeat(29) + index, "나".repeat(120));
        }
        assertThat(write(full)).contains("overlay 를 남겼다");
        assertThat(read(site(SECTION)).length() - before.length()).isLessThan(1200);
    }


    @Test
    @DisplayName("기억 화면은 overlay 줄을 나눠 고치고 본인의 검토 전 제안만 거두며 응답이 계약과 맞는다")
    void screenEditsLinesAndWithdraws() throws Exception {
        write(overlay(SECTION, "배송 방법", "묶음 배송을 고른다"));
        trail.visitHost(run.id(), "https://www.coupang.com");
        write(proposal("returns", "아래쪽에서 반품을 연다."));
        JsonNode group = body(http(owner, "GET", TASK_KNOWLEDGE, null)).path(0);
        assertThat(group.at("/items/0/overlay/lines/0/text").asString()).isEqualTo("묶음 배송을 고른다");
        String item = TASK_KNOWLEDGE + "/" + group.at("/items/0/id").asLong();
        String proposal = TASK_KNOWLEDGE + "/proposals/" + group.at("/proposals/0/id").asLong();
        assertThat(group.toString()).doesNotContain("proposers", "ownerUserId");

        assertThat(http(owner, "PATCH", item, "{\"expectedRevision\":1,\"content\":\"자유 본문\"}").statusCode()).isEqualTo(400);
        String lines = "{\"expectedRevision\":1,\"lines\":[{\"kind\":\"DO_NOT\",\"mode\":\"ADD\",\"about\":\"추가 구매\",\"text\":\"%s\"}]}";
        assertThat(http(owner, "PATCH", item, lines.formatted("https://example.org 를 연다")).statusCode()).isEqualTo(400);
        JsonNode revised = body(http(owner, "PATCH", item, lines.formatted("담지 않는다")));
        assertThat(revised.at("/overlay/lines/0/kind").asString()).isEqualTo("DO_NOT");
        assertThat(only().content()).isEqualTo("- [하지 않기 · 덧붙임] 추가 구매: 담지 않는다");

        assertThat(http(other, "DELETE", proposal, null).statusCode()).isEqualTo(404);
        assertThat(open()).hasSize(1);
        assertThat(http(owner, "DELETE", proposal, null).statusCode()).isEqualTo(204);
        assertThat(open()).isEmpty();
        assertThat(http(owner, "DELETE", proposal, null).statusCode()).isEqualTo(404);
    }


    @Test
    @DisplayName("다른 사용자의 overlay 는 번호를 알아도 고칠 수 없다")
    void hidesOverlayFromOthers() throws Exception {
        write(overlay(SECTION, "배송 방법", "묶음 배송을 고른다"));
        Memory row = only();
        assertThatThrownBy(() -> knowledge.personal(user(other), row.id())).isInstanceOf(ApiException.class);
        assertThat(http(other, "PATCH", TASK_KNOWLEDGE + "/" + row.id(),
            "{\"expectedRevision\":1,\"lines\":[{\"kind\":\"DO_NOT\",\"mode\":\"ADD\",\"about\":\"가\",\"text\":\"나\"}]}").statusCode()).isEqualTo(404);
    }


    private List<TaskProposalView> open() {
        return jdbc.queryForList("SELECT DISTINCT id FROM memory WHERE task_proposal IS NOT NULL AND status = 'PROPOSED'", Long.class).stream()
            .map(id -> memories.findById(id).orElseThrow().taskProposal().site()).distinct().flatMap(site -> proposals.list(site).stream()).toList();
    }


    private ObjectNode site(String section) {
        return json.createObjectNode().put("site", SITE).put("section", section);
    }


    private ObjectNode proposal(String section, String content) {
        return site(section).put("proposal", content).put("includes_unverified", false);
    }


    private ObjectNode overlay(String section, String about, String text) {
        ObjectNode arguments = site(section);
        arguments.putArray("overlay");
        return line(arguments, about, text);
    }


    private static ObjectNode line(ObjectNode arguments, String about, String text) {
        arguments.withArray("overlay").addObject().put("kind", "USUAL_OPTION").put("mode", "REPLACE").put("about", about).put("text", text);
        return arguments;
    }


    private void asked(String text) {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), text, Instant.now()));
        questions.link(run.id(), question.id());
    }


    /** 지금 실행의 사건을 끝까지 받았는지를 남긴다. */
    private void observed(boolean complete) {
        run.beginEventObservation();
        run.finishEventObservation(complete);
        run = executions.save(run);
    }


    private void toolStarted(String tool, String callId) {
        events.save(ExecutionEvent.builder().executionId(run.id()).sequence(++sequence).eventType(ExecutionEventType.TOOL_STARTED)
            .toolName(tool).toolCallId(callId).occurredAt(Instant.now()).build());
    }


    /** 같은 대화의 다음 답이다. 앞 답이 읽은 것은 이 실행 트리의 기록이 아니다. */
    private void nextRun() {
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, root);
    }


    /** 같은 session 의 다음 실행이다. {@code linked} 면 카드를 마친 뒤 앞 실행을 이어 간 실행으로 적는다. */
    private void continueRun(boolean linked) {
        Long before = run.id();
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', finished_at = started_at WHERE id = ?", before);
        run = McpCallSigner.running(executions, agents, owner.id(), conversation.id(), PROFILE, root);
        trail.visitHost(run.id(), "https://www.coupang.com");
        if (linked) {
            questions.continueFrom(run.id(), before);
        }
    }


    /** 기본 대화가 그날 새 Hermes session 으로 바뀐 뒤의 첫 답이다. */
    private void nextSession(int day) {
        nextRun();
        jdbc.update("UPDATE agent_execution SET started_at = TIMESTAMPADD(DAY, ?, started_at) WHERE id = ?", day, run.id());
        jdbc.update("UPDATE conversation SET hermes_root_session_id = ? WHERE id = ?", root, conversation.id());
    }


    private void nextConversation() {
        conversation = conversations.save(Conversation.startedBy(owner.id(), "다음 대화", agent.id(), Instant.now()));
        nextRun();
        asked("알려 줄 게 있어");
    }


    private boolean heard() {
        return memories.findById(open().getFirst().id()).orElseThrow().taskProposal().heard();
    }


    /** 관리자가 대상 절을 고친 동안 돌린다. */
    private void withEditedSection(Check check) throws Exception {
        var main = edits.read(SITE, PlaybookFormat.MAIN).file();
        try {
            assertThat(edits.save(other.id(), SITE, PlaybookFormat.MAIN, main.revision(),
                main.content().replace("결제일을 확인한다", "결제일과 금액을 본다")).conflict()).isFalse();
            check.run();
        } finally {
            jdbc.update("DELETE FROM memory_revision WHERE memory_id = ? AND revision >= ?", main.id(), main.revision());
            jdbc.update("UPDATE memory SET content = ?, revision = ? WHERE id = ?", main.content(), main.revision(), main.id());
        }
    }


    private interface Check {
        void run() throws Exception;
    }


    private String write(ObjectNode arguments) throws Exception {
        return text(call(root, "task_knowledge_write", arguments));
    }


    private String read(ObjectNode arguments) throws Exception {
        return read(arguments, "call_" + UUID.randomUUID());
    }


    /** Hermes 처럼 도구 시작 사건을 남기고 같은 호출 id 로 부른다. */
    private String read(ObjectNode arguments, String callId) throws Exception {
        toolStarted(TaskKnowledgeTrail.READ_TOOL, callId);
        ObjectNode signed = arguments.deepCopy();
        signed.set("_fos_ctx", McpCallSigner.context(token, "task_knowledge_read", root, root, callId));
        return text(call(root, "task_knowledge_read", signed));
    }


    private String readAs(AppUser user, ObjectNode arguments) throws Exception {
        String signed = McpCallSigner.newRoot();
        McpCallSigner.running(executions, agents, user.id(), null, PROFILE, signed);
        return text(call(signed, "task_knowledge_read", arguments));
    }


    private boolean invalid(ObjectNode arguments) throws Exception {
        return McpInvalidParams.is(send(root, "task_knowledge_write", arguments));
    }


    private JsonNode call(String signedRoot, String tool, ObjectNode arguments) throws Exception {
        return send(signedRoot, tool, arguments).path("result");
    }


    private JsonNode send(String signedRoot, String tool, ObjectNode arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        return body(client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
            .header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
            .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(json.writeValueAsString(request), token, signedRoot))).build(),
            HttpResponse.BodyHandlers.ofString()));
    }


    private HttpResponse<String> http(AppUser user, String method, String path, String content) throws Exception {
        String jwt = Jwts.builder().subject(user.email()).signWith(Keys.hmacShaKeyFor(auth.jwtSecret().getBytes(StandardCharsets.UTF_8))).compact();
        var response = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + jwt).header("Content-Type", "application/json")
            .method(method, content == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(content)).build(),
            HttpResponse.BodyHandlers.ofString());
        return HttpResponseContract.check(response, "memory", uri -> uri.equals(TASK_KNOWLEDGE) || uri.startsWith(TASK_KNOWLEDGE + "/"));
    }


    private JsonNode body(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("본문: %s", response.body()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private static String text(JsonNode result) {
        return result.path("content").path(0).path("text").asString();
    }


    private List<Memory> rows() {
        return memories.findAll().stream().filter(row -> owner.id().equals(row.ownerUserId())).toList();
    }


    private Memory only() {
        assertThat(rows()).hasSize(1);
        return rows().getFirst();
    }


    private static CurrentUser user(AppUser account) {
        return new CurrentUser(account.id(), account.email(), account.displayName(), account.groupId(), account.role());
    }

}
