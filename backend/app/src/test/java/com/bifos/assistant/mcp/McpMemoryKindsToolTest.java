package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentMemoryCollection;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryKindsCursor;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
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
 * 실제 HTTP 경계에서 커리어 문서의 종류를 붙이고 바꾸고 종류로 찾는다(docs/features/memory/career-doc-types/spec.md 의 REQ1~REQ5).
 */
@BackendIntegrationTest
class McpMemoryKindsToolTest {
    private static final String PROFILE = "mcp-memory-kinds";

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
    MemoryArchiving archiving;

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
        dad = users.save(AppUser.of("mcp-memory-kinds-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.ADMIN));
        token = tokens.issue(PROFILE, "kinds").rawToken();
        Agent agent = McpCallSigner.agentFor(agents, PROFILE);
        agentId = agent.id();
        conversationId = conversations.save(Conversation.startedBy(dad.id(), "종류 검사", agent.id(), Instant.now())).id();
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
    @DisplayName("저장하며 준 종류는 정해진 순서로 붙고 첫 줄에 나오며, 주지 않거나 null 이면 종류가 없다")
    void savesWithKinds(String tool) throws Exception {
        String saved = text(call(tool, kinds(fresh(tool, "백엔드 이력", "결제 서버를 만들었다"), "resume", "career")));
        Memory row = only();

        assertThat(first(saved)).isEqualTo("saved=true status=created memory_id=" + row.id() + " kinds=career,resume");
        assertThat(keys(row.id())).containsExactly("career", "resume");

        newTurn();
        ObjectNode without = fresh(tool, "커피 습관", "아침마다 라떼를 마신다").putNull("kinds");
        if ("knowledge_write".equals(tool)) {
            without.put("document_key", "coffee");
        }
        String plain = text(call(tool, without));
        assertThat(first(plain)).startsWith("saved=true status=created memory_id=").doesNotContain("kinds=");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM memory WHERE owner_user_id = ? AND kinds IS NULL", Integer.class, dad.id())).isEqualTo(1);
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("여섯 밖의 key 하나, 겹친 값, 배열이 아닌 값, 빈 배열은 비슷한 주제를 보기 전에 거절하고 아무것도 만들거나 바꾸지 않는다")
    void refusesInvalidKinds(String tool) throws Exception {
        call(tool, kinds(fresh(tool, "이직 준비 기준", "결제 백엔드 이직 준비"), "career"));
        Memory before = only();
        newTurn();
        List<ObjectNode> bad = new ArrayList<>();
        for (List<String> keys : List.of(List.of("career", "hobby"), List.of("career", "career"), List.of("Career"), List.<String>of())) {
            bad.add(kinds(fresh(tool, "이직 준비 기준 정리", "결제 백엔드 이직 준비"), keys.toArray(String[]::new)));
            bad.add(kinds(fix(before.id(), "이직 준비 기준", "바꾼 본문"), keys.toArray(String[]::new)));
        }
        bad.add(fresh(tool, "이직 준비 기준 정리", "결제 백엔드 이직 준비").put("kinds", "career"));

        for (ObjectNode arguments : bad) {
            JsonNode refused = json.readTree(text(call(tool, arguments)));
            assertThat(refused.path("saved").asBoolean(true)).as(arguments.toString()).isFalse();
            assertThat(refused.path("status").asString()).isEqualTo("invalid_arguments");
        }

        Memory after = only();
        assertThat(after.revision()).isEqualTo(before.revision());
        assertThat(after.content()).isEqualTo(before.content());
        assertThat(keys(after.id())).containsExactly("career");
        // 거절한 호출이 비슷한 주제를 이미 보였다고 적지 않았으므로 이번에 처음 돌려보낸다
        assertThat(first(text(call(tool, kinds(fresh(tool, "이직 준비 기준 정리", "결제 백엔드 이직 준비"), "career")))))
            .isEqualTo("saved=false status=similar_found");
    }


    @Test
    @DisplayName("그룹 기억, 작업 지식, 남의 번호, 받지 않는 영역, 없는 번호에는 종류가 붙지 않는다. 그룹 기억만 까닭을 알리고 나머지는 같은 답이다")
    void refusesTargetsWithoutKinds() throws Exception {
        AppUser mom = users.save(AppUser.of("mcp-memory-kinds-mom-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.MEMBER));
        CurrentUser other = new CurrentUser(mom.id(), mom.email(), "엄마", 1L, UserRole.MEMBER);
        Memory group = memoryService.create(current(), MemoryScope.GROUP, "가족 규칙", "토요일에 장을 본다", false);
        Memory task = memoryService.createDocument(current(), "core", "task-doc", "작업 요령", "요령");
        jdbc.update("UPDATE memory SET collection = 'task-knowledge' WHERE id = ?", task.id());
        Memory others = memoryService.createDocument(other, "core", "mom-career", "엄마 경력", "교사");
        Memory hidden = memoryService.createDocument(current(), "health", "knee", "무릎", "아프다");
        try {
            assertThat(first(set(group.id(), "career"))).isEqualTo("saved=false status=kind_not_allowed");
            List<String> answers = new ArrayList<>();
            for (Long id : List.of(task.id(), others.id(), hidden.id(), 987_654_321L)) {
                answers.add(set(id, "career"));
            }
            assertThat(answers).allSatisfy(answer -> assertThat(first(answer)).isEqualTo("saved=false status=target_not_found"));
            assertThat(answers.stream().distinct()).hasSize(1);
            for (Memory memory : List.of(group, task, others, hidden)) {
                assertThat(keys(memory.id())).isEmpty();
            }
        } finally {
            jdbc.update("DELETE FROM memory WHERE owner_user_id = ? OR id = ?", mom.id(), group.id());
        }
    }


    @Test
    @DisplayName("종류가 여럿인 문서는 어느 종류로 찾아도 나오고, 함께 찾거나 쪽을 나눠 읽어도 한 번만 나온다. 항목은 네 칸이다")
    void findsEachDocumentOnce() throws Exception {
        Long both = document("both", "이력서 겸 경력", "본문 표지", "career", "resume");
        Long career = document("career-only", "경력", "본문", "career");
        Long resume = document("resume-only", "이력서", "본문", "resume");
        document("study-only", "공부", "본문", "study");
        document("none", "취미", "본문");

        assertThat(ids(find(10, null, "career"))).containsExactly(career, both);
        assertThat(ids(find(10, null, "resume"))).containsExactly(resume, both);
        JsonNode together = find(10, null, "resume", "career");
        assertThat(ids(together)).containsExactly(resume, career, both);
        assertThat(together.path("nextCursor").isNull()).isTrue();
        assertThat(together.propertyNames()).containsExactlyInAnyOrder("items", "nextCursor");
        JsonNode item = together.path("items").get(2);
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("id", "title", "kinds", "updatedAt");
        assertThat(item.path("kinds").toString()).isEqualTo("[\"career\",\"resume\"]");
        assertThat(item.path("updatedAt").asString()).as("고친 시각은 UTC 가 아니라 서비스 시간대다").endsWith("+09:00");

        List<Long> paged = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = find(1, cursor, "career", "resume");
            paged.addAll(ids(page));
            cursor = page.path("nextCursor").isNull() ? null : page.path("nextCursor").asString();
        } while (cursor != null);
        assertThat(paged).containsExactly(resume, career, both);
    }


    @Test
    @DisplayName("찾기는 query 와 kinds 가운데 정확히 하나만 받고, 다른 종류의 커서나 깨진 커서면 처음부터 다시 찾으라고 답한다")
    void searchTakesExactlyOneCondition() throws Exception {
        document("a", "경력 하나", "본문", "career");
        document("b", "경력 둘", "본문", "career");
        String cursor = find(1, null, "career").path("nextCursor").asString();

        for (ObjectNode bad : List.of(
            json.createObjectNode(),
            json.createObjectNode().putNull("query").putNull("kinds"),
            kinds(json.createObjectNode().put("query", "경력"), "career"),
            kinds(json.createObjectNode()),
            kinds(json.createObjectNode(), "hobby"),
            kinds(json.createObjectNode(), "career").put("limit", 51))) {
            assertThat(text(call("memory_search", bad))).as(bad.toString()).contains("invalid_params").doesNotContain("search_restart");
        }
        for (ObjectNode stale : List.of(
            kinds(json.createObjectNode(), "resume").put("cursor", cursor), kinds(json.createObjectNode(), "career").put("cursor", "broken"))) {
            assertThat(text(call("memory_search", stale))).contains("cursor 없이 다시 검색한다");
        }
        String byText = text(call("memory_search", json.createObjectNode().put("query", "경력").putNull("kinds")));
        assertThat(byText).as("글로 찾은 결과에도 종류가 있다").contains("\"kinds\":[\"career\"]");
    }


    @Test
    @DisplayName("종류만 바꾸면 본문, 요약, 판 번호, 고친 때, 이전 판, 저장 기록이 그대로이고, 앞선 고치기도 되돌릴 수 있다")
    void changesOnlyKinds() throws Exception {
        call("memory_remember", kinds(remember("면접 연습", "예상 질문 다섯 개"), "application").put("summary", "면접 연습 중"));
        Long id = only().id();
        call("memory_remember", fix(id, "면접 연습", "예상 질문 열 개"));
        assertThat(keys(id)).as("고치며 종류를 주지 않으면 남는다").containsExactly("application");
        Memory before = only();
        int captured = ownCaptures().size();

        String answer = set(id, "interview");

        assertThat(first(answer)).isEqualTo("saved=true status=kinds_updated memory_id=" + id + " kinds=interview");
        assertThat(answer).contains("내용을 저장했다고 하지 않는다");
        Memory after = only();
        assertThat(keys(id)).containsExactly("interview");
        assertThat(after.content()).isEqualTo(before.content());
        assertThat(after.summary()).isEqualTo(before.summary());
        assertThat(after.revision()).isEqualTo(before.revision());
        assertThat(after.updatedAt()).isEqualTo(before.updatedAt());
        assertThat(ownCaptures()).hasSize(captured);
        assertThat(first(set(id, "interview"))).as("이미 그 종류여도 같다").isEqualTo("saved=true status=kinds_updated memory_id=" + id + " kinds=interview");

        captureService.undo(current(), ownCaptures().getLast().id());
        assertThat(only().content()).isEqualTo("예상 질문 다섯 개");
        assertThat(keys(id)).as("저장을 되돌려도 종류는 남는다").containsExactly("interview");

        assertThat(first(set(id))).isEqualTo("saved=true status=kinds_updated memory_id=" + id);
        assertThat(keys(id)).isEmpty();
        assertThat(ids(find(10, null, "interview"))).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("같은 본문으로 고치며 종류만 다르면 새 판 없이 종류를 바꾸고, 같은 글을 새로 저장하면 준 종류를 그 줄에 더하기만 한다")
    void sameTextChangesOnlyKinds(String tool) throws Exception {
        call(tool, kinds(fresh(tool, "백엔드 이력", "결제 서버를 만들었다"), "career", "study"));
        Memory before = only();

        assertThat(first(text(call(tool, kinds(fix(before.id(), "백엔드 이력", "결제 서버를 만들었다"), "career")))))
            .isEqualTo("saved=true status=kinds_updated memory_id=" + before.id() + " kinds=career");
        assertThat(first(text(call(tool, kinds(fix(before.id(), "백엔드 이력", "결제 서버를 만들었다"), "career")))))
            .isEqualTo("saved=true status=already_saved memory_id=" + before.id() + " kinds=career");
        newTurn();
        assertThat(first(text(call(tool, kinds(fresh(tool, "백엔드 이력", "결제 서버를 만들었다"), "resume")))))
            .isEqualTo("saved=true status=already_saved memory_id=" + before.id() + " kinds=career,resume");

        assertThat(only().revision()).isEqualTo(before.revision());
        assertThat(keys(before.id())).containsExactly("career", "resume");

        assertThat(first(text(call(tool, kinds(fix(before.id(), "백엔드 이력", "정산 서버도 만들었다"), "resume")))))
            .isEqualTo("saved=true status=updated memory_id=" + before.id() + " kinds=resume");
        assertThat(only().content()).isEqualTo("정산 서버도 만들었다");
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("제목과 영역이 다른 문서로 합쳐도 준 종류와 대신한 옛 문서의 종류를 모두 갖고, 종류를 바꾼 뒤 되돌려도 옛 문서가 자기 종류로 돌아온다")
    void mergeInheritsKinds(String tool) throws Exception {
        grants.save(AgentMemoryCollection.of(agentId, "health"));
        Long career = document("old-career", "경력", "결제 서버", "career");
        Long study = document("old-study", "공부 기록", "분산 시스템", "study");
        set(study, "study", "interview");

        String merged = text(call(tool, merging(kinds(fresh(tool, "전혀 다른 제목", "하나로 정리했다"), "resume").put("collection", "health"),
            career, study, 987_654_321L)));

        Long created = own().stream().filter(row -> "전혀 다른 제목".equals(row.title())).findFirst().orElseThrow().id();
        assertThat(first(merged)).isEqualTo("saved=true status=created memory_id=" + created + " kinds=career,resume,study,interview not_replaced=987654321");
        assertThat(ids(find(10, null, "career", "study"))).containsExactly(created);

        set(created, "application");
        MemoryCapture capture = ownCaptures().stream().filter(row -> row.memoryId().equals(created)).findFirst().orElseThrow();
        captureService.undo(current(), capture.id());
        assertThat(ids(find(10, null, "career"))).containsExactly(career);
        assertThat(ids(find(10, null, "study"))).containsExactly(study);
        assertThat(keys(study)).containsExactly("study", "interview");
        assertThat(ids(find(10, null, "application", "resume"))).isEmpty();
    }


    @Test
    @DisplayName("대신하지 못한 번호의 종류는 새 문서로 옮기지 않는다")
    void mergeLeavesUnreplacedKinds() throws Exception {
        Long career = document("old-career", "경력", "결제 서버", "career");
        Long elsewhere = document("old-interview", "면접", "예상 질문", "interview");
        jdbc.update("UPDATE memory SET collection = 'health' WHERE id = ?", elsewhere);

        String merged = text(call("knowledge_write", merging(write("merged", "합친 글", "하나로 정리했다"), career, elsewhere)));

        assertThat(first(merged)).endsWith(" kinds=career not_replaced=" + elsewhere);
        assertThat(keys(elsewhere)).containsExactly("interview");
    }


    @Test
    @DisplayName("먼저 읽어 둔 엔티티를 뒤에 저장해도 그 사이 바뀐 종류가 남는다")
    void staleEntityKeepsKinds() throws Exception {
        Long id = document("career", "경력", "결제 서버", "career");
        Memory stale = memories.findById(id).orElseThrow();
        set(id, "resume");

        stale.changeStatus(MemoryStatus.ACCEPTED, Instant.now());
        memories.saveAndFlush(stale);

        assertThat(keys(id)).containsExactly("resume");
    }


    @Test
    @DisplayName("늘 넣는 기억도 종류로 찾아 본문을 읽고, 보관하면 찾기에서 빠지며 종류를 바꾸지 못하고, 되살리면 자기 종류로 다시 나온다")
    void findsAlwaysInjectedAndRestored() throws Exception {
        Memory always = memoryService.create(current(), MemoryScope.USER, "역할 선호", "결제 백엔드 표지", true);
        assertThat(first(set(always.id(), "role-preference"))).startsWith("saved=true");

        assertThat(ids(find(10, null, "role-preference"))).containsExactly(always.id());
        assertThat(text(call("memory_read", json.createObjectNode().put("id", always.id())))).contains("결제 백엔드 표지");

        archiving.archive(current(), always.id());
        assertThat(ids(find(10, null, "role-preference"))).isEmpty();
        assertThat(first(set(always.id(), "career"))).isEqualTo("saved=false status=archived_copy memory_id=" + always.id());
        archiving.restore(current(), always.id());
        assertThat(ids(find(10, null, "role-preference"))).containsExactly(always.id());
    }


    @Test
    @DisplayName("늘 넣는 그룹 기억은 지금처럼 memory_read 로 읽히지 않는다")
    void alwaysInjectedGroupStaysUnreadable() throws Exception {
        Memory group = memoryService.create(current(), MemoryScope.GROUP, "가족 규칙", "토요일에 장을 본다", true);
        try {
            assertThat(call("memory_read", json.createObjectNode().put("id", group.id())).path("isError").asBoolean()).isTrue();
        } finally {
            jdbc.update("DELETE FROM memory WHERE id = ?", group.id());
        }
    }


    @Test
    @DisplayName("남의 문서와 받지 않는 영역의 문서만 있으면 0건과 같은 답이고, 남의 커서를 써도 자기 문서만 나온다")
    void hidesUnreachableDocuments() throws Exception {
        String empty = text(call("memory_search", kinds(json.createObjectNode(), "career")));
        Long mine = document("mine", "내 경력", "결제 서버", "career");
        Long hidden = document("hidden", "숨은 경력", "본문", "career");
        jdbc.update("UPDATE memory SET collection = 'health' WHERE id = ?", hidden);
        AppUser mom = users.save(AppUser.of("mcp-memory-kinds-mom-" + UUID.randomUUID() + "@example.com", "엄마", 1L, UserRole.MEMBER));
        CurrentUser other = new CurrentUser(mom.id(), mom.email(), "엄마", 1L, UserRole.MEMBER);
        Long others = memoryService.createDocument(other, "core", "mom-career", "엄마 경력", "교사").id();
        memoryService.createDocument(other, "core", "mom-career-2", "엄마 경력 둘", "교사");
        jdbc.update("UPDATE memory SET kinds = (SELECT m.kinds FROM memory m WHERE m.id = ?) WHERE owner_user_id = ?", mine, mom.id());
        try {
            assertThat(ids(find(1, null, "career"))).containsExactly(mine);
            assertThat(find(1, null, "career").path("nextCursor").isNull()).as("숨은 문서가 더 있다고 알리지 않는다").isTrue();
            String foreign = memoryService.findByKinds(other, MemoryAccess.of(Set.of("core")), new MemoryKinds(List.of(MemoryKind.CAREER)), 1,
                MemoryKindsCursor.first(new MemoryKinds(List.of(MemoryKind.CAREER)))).nextCursor();
            assertThat(ids(find(10, foreign, "career"))).doesNotContain(others).isSubsetOf(mine);

            jdbc.update("UPDATE memory SET collection = 'health' WHERE id = ?", mine);
            assertThat(text(call("memory_search", kinds(json.createObjectNode(), "career")))).isEqualTo(empty);
        } finally {
            jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", mom.id());
        }
    }


    @Test
    @DisplayName("첫 쪽을 읽은 뒤 영역을 떼면 다음 쪽과 본문 읽기에서 그 영역의 문서가 나오지 않는다")
    void appliesAccessOfEachPage() throws Exception {
        grants.save(AgentMemoryCollection.of(agentId, "health"));
        Long older = document("older", "옛 경력", "본문", "career");
        jdbc.update("UPDATE memory SET collection = 'health' WHERE id = ?", older);
        Long newer = document("newer", "새 경력", "본문", "career");
        JsonNode page = find(1, null, "career");
        assertThat(ids(page)).containsExactly(newer);

        grants.deleteAll(grants.findByIdAgentId(agentId).stream().filter(row -> "health".equals(row.collection())).toList());

        assertThat(ids(find(1, page.path("nextCursor").asString(), "career"))).isEmpty();
        assertThat(call("memory_read", json.createObjectNode().put("id", older)).path("isError").asBoolean()).isTrue();
    }


    @ParameterizedTest
    @ValueSource(strings = {"memory_remember", "knowledge_write"})
    @DisplayName("받지 않는 영역에 같은 글이 있으면 그 줄의 종류를 바꾸지 않고 번호와 종류를 알리지 않는다")
    void hidesKindsOfUnreceivedSameText(String tool) throws Exception {
        Long hidden = document("knee", "경력", "결제 서버", "career");
        jdbc.update("UPDATE memory SET collection = 'health' WHERE id = ?", hidden);
        newTurn();

        String answer = text(call(tool, kinds(fresh(tool, "경력", "결제 서버"), "resume")));

        assertThat(first(answer)).isEqualTo("saved=false status=not_allowed");
        assertThat(answer).doesNotContain(hidden.toString(), "career", "resume");
        assertThat(keys(hidden)).containsExactly("career");
    }


    @Test
    @DisplayName("memory_read 는 종류가 있는 문서면 본문 뒤에 지금 종류를 알리고, 종류를 주지 않고 내용만 고치면 고쳐 둔 종류가 그대로다")
    void readTellsKindsAndEditKeepsThem() throws Exception {
        Long id = document("practice", "면접 연습 기록", "1회차", "application");
        Long plain = document("coffee", "커피 습관", "라떼");
        set(id, "interview");

        assertThat(text(call("memory_read", json.createObjectNode().put("id", id)))).isEqualTo("1회차\n\n[지금 종류(kinds): interview. 이 줄은 본문이 아니다]");
        assertThat(text(call("memory_read", json.createObjectNode().put("id", plain)))).isEqualTo("라떼");

        newTurn();
        String edited = text(call("knowledge_write", fix(id, "면접 연습 기록", "1회차, 2회차")));

        assertThat(first(edited)).isEqualTo("saved=true status=updated memory_id=" + id + " kinds=interview");
        assertThat(keys(id)).containsExactly("interview");
    }


    /** 개인 문서를 만들고 종류를 붙인다. */
    private Long document(String key, String title, String content, String... kinds) throws Exception {
        Long id = memoryService.createDocument(current(), "core", key, title, content).id();
        if (kinds.length > 0) {
            assertThat(first(set(id, kinds))).startsWith("saved=true status=kinds_updated");
        }
        return id;
    }


    private String set(Long id, String... kinds) throws Exception {
        return text(call("memory_set_kinds", kinds(json.createObjectNode().put("memory_id", id), kinds)));
    }


    private JsonNode find(int limit, String cursor, String... kinds) throws Exception {
        ObjectNode arguments = kinds(json.createObjectNode(), kinds).put("limit", limit);
        if (cursor != null) {
            arguments.put("cursor", cursor);
        }
        String text = text(call("memory_search", arguments));
        assertThat(text).contains("<external-data>");
        return json.readTree(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1));
    }


    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.path("items").forEach(item -> ids.add(item.path("id").asLong()));
        return ids;
    }


    private static ObjectNode kinds(ObjectNode arguments, String... keys) {
        ArrayNode array = arguments.putArray("kinds");
        List.of(keys).forEach(array::add);
        return arguments;
    }


    private List<String> keys(Long id) {
        return memories.findById(id).orElseThrow().kinds().keys();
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
