package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.memory.application.MemoryCaptureLimit;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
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
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 하루 정리 트리의 기억 도구가 그 실행의 collection 하나의 개인 기억만 읽고 쓰며, 출처 없는 쓰기를 거절하고, 남은 제안을 옮기며, 하루 상한을 세는지 실제 HTTP
 * 경계에서 확인한다(docs/features/memory/memory-capture-rules/design.md 의 「하루 정리(PR2)」, 「하루 정리 실행」, 스펙 REQ8).
 */
@BackendIntegrationTest
class McpMemoryOrganizeWriteTest {
    private static final String PROFILE = "mcp-memory-organize";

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
    MemoryRepository memories;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Clock clock;

    @Autowired
    ProactiveCheckGuard checkGuard;

    @Autowired
    MemoryArchiving archiving;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;
    private ProactiveCheck check;


    @BeforeEach
    void setUp() {
        clear();
        dad = users.save(AppUser.of("mcp-organize-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.ADMIN));
        token = tokens.issue(PROFILE, "organize").rawToken();
        Agent agent = McpCallSigner.agentFor(agents, PROFILE);
        conversation = conversations.save(Conversation.startedForCheckRun(dad.id(), "하루 정리", agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), CheckTrigger.MEMORY_ORGANIZE, false, clock.instant());
        check.recordTargetCollection("core");
        check.attachRoot(run.id(), null);
        check = checks.save(check);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", dad.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", dad.id());
        // 제목은 암호문으로 저장돼 글자로 찾을 수 없다. 남으면 같은 그룹의 다른 검사가 읽는다
        jdbc.update("DELETE FROM memory_revision WHERE memory_id IN (SELECT id FROM memory WHERE scope = 'GROUP' AND group_id = 1)");
        jdbc.update("DELETE FROM memory WHERE scope = 'GROUP' AND group_id = 1");
        jdbc.update("DELETE FROM conversation WHERE user_id = ?", dad.id());
        clear();
    }


    @Test
    @DisplayName("하루 정리 트리는 그 collection 의 개인 기억만 찾고 읽으며, 다른 collection 과 지식 문서, 그룹 기억은 읽지 못하고 조립에도 없다")
    void readsOnlyTargetCollection() throws Exception {
        Memory core = fact("고양이 기억", "고양이 둘을 키운다");
        Memory health = fact("고양이 병원 기억", "고양이가 아파 병원에 다닌다");
        jdbc.update("UPDATE memory SET collection = 'health' WHERE id = ?", health.id());
        Memory group = memoryService.create(currentDad(), MemoryScope.GROUP, "정리 그룹 기억", "가족 고양이 사료는 토요일에 산다", false);
        Memory doc = memoryService.createDocument(currentDad(), "knowledge", "cat-care", "고양이 돌봄", "고양이 사료 주기");

        JsonNode found = call("memory_search", json.createObjectNode().put("query", "고양이"));

        assertThat(text(found)).contains("\"id\":" + core.id()).doesNotContain("\"id\":" + health.id(), "\"id\":" + group.id(), "\"id\":" + doc.id());
        assertThat(call("memory_read", json.createObjectNode().put("id", health.id())).path("isError").asBoolean()).isTrue();
        assertThat(call("memory_read", json.createObjectNode().put("id", group.id())).path("isError").asBoolean()).isTrue();
        String context = Objects.toString(assembler.assembleIn(currentDad(), MemoryAccess.organize(Set.of("core")), null).instructions(), "");
        assertThat(context).contains("고양이 기억").doesNotContain("고양이 병원 기억", "정리 그룹 기억", "고양이 돌봄");
    }


    @Test
    @DisplayName("출처 없는 새 쓰기와 제안 없는 고치기는 거절하고, 영역을 비운 정리의 knowledge_write 는 거절한다")
    void refusesWritesWithoutSource() throws Exception {
        Memory old = fact("운동 기억", "수영을 한다");

        assertThat(text(call("memory_remember", remember("새 기억", "새로 알게 된 것")))).contains("정리에서는 새 기억을 만들지 않는다");
        assertThat(text(call("memory_remember", remember("운동 기억", "수영과 요가를 한다").put("memory_id", old.id()))))
            .contains("정리에서는 새 기억을 만들지 않는다");
        JsonNode knowledge = call("knowledge_write", json.createObjectNode().put("document_key", "sport").put("title", "운동").put("content", "수영")
            .set("replaces", json.createArrayNode().add(old.id())));
        assertThat(knowledge.path("isError").asBoolean()).isTrue();
        assertThat(mine()).extracting(Memory::id).containsExactly(old.id());
    }


    @Test
    @DisplayName("이미 옮긴 제안, 이미 합쳐 지우기 대기인 옛 기억, 없는 번호만 replaces 로 주면 출처 없는 쓰기로 거절하고 새 기억을 만들지 않는다")
    void refusesWritesWhoseSourcesAreGone() throws Exception {
        Long proposal = proposal("면접 날짜", "면접은 12월 10일", true);
        Memory first = fact("아침 커피", "아침에는 라떼");
        Memory second = fact("오후 차", "오후에는 녹차");
        assertThat(call("memory_remember", remember("면접 일정", "면접은 12월 10일 오후").set("replaces", ids(proposal))).path("isError").asBoolean())
            .isFalse();
        assertThat(call("memory_remember", remember("음료 취향", "라떼와 녹차").set("replaces", ids(first.id(), second.id()))).path("isError")
            .asBoolean()).isFalse();
        List<Long> before = mine().stream().map(Memory::id).toList();

        for (ArrayNode gone : List.of(ids(proposal), ids(first.id()), ids(Long.MAX_VALUE))) {
            assertThat(text(call("memory_remember", remember("다시 쓴 기억", "옮길 것이 없다").set("replaces", gone))))
                .contains("정리에서는 새 기억을 만들지 않는다");
        }
        assertThat(mine()).extracting(Memory::id).containsExactlyInAnyOrderElementsOf(before);
    }


    @Test
    @DisplayName("옛 기억을 합친 문서에는 CLEANUP 과 옛 문서의 표시만 붙고, 사람 질문이 없는 정리 실행 때문에 UNATTENDED 가 새로 붙지 않는다")
    void mergeKeepsOnlyInheritedMarks() throws Exception {
        Memory first = fact("아침 커피", "아침에는 라떼");
        Memory second = fact("오후 차", "오후에는 녹차");

        JsonNode result = call("memory_remember", remember("음료 취향", "아침에는 라떼, 오후에는 녹차").set("replaces", ids(first.id(), second.id())));

        assertThat(result.path("isError").asBoolean()).as(text(result)).isFalse();
        Memory merged = newest();
        assertThat(merged.provenance().marks()).extracting(Mark::kind).containsExactly(Kind.CLEANUP);
        assertThat(status(first.id())).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("새 문서 제안을 옮기면 제안 줄이 지워지고 제안의 바깥 글 표시를 이어받으며, 제안과 같은 글이면 받아들이는 분기로 가 그 줄이 남는다")
    void movesNewProposals() throws Exception {
        Long outside = proposal("면접 날짜", "면접은 12월 10일", true);
        Long same = proposal("이사 날짜", "이사는 1월 15일", false);
        Long dropped = proposal("버릴 제안", "이건 남기지 않는다", false);

        JsonNode moved = call("memory_remember", remember("면접 일정", "면접은 12월 10일 오후 2시").set("replaces", ids(outside)));
        JsonNode accepted = call("memory_remember", remember("이사 날짜", "이사는 1월 15일").set("replaces", ids(same, dropped)));

        assertThat(moved.path("isError").asBoolean()).as(text(moved)).isFalse();
        assertThat(memories.findById(outside)).isEmpty();
        assertThat(newestTitled("면접 일정").provenance().marks()).extracting(Mark::kind).contains(Kind.CLEANUP, Kind.EXTERNAL, Kind.UNATTENDED);
        assertThat(accepted.path("isError").asBoolean()).as(text(accepted)).isFalse();
        assertThat(status(same)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memories.findById(dropped)).isEmpty();
    }


    @Test
    @DisplayName("고치기 제안은 고칠 대상을 memory_id 로, 제안 번호를 replaces 로 함께 주어 옮기고 제안 줄이 지워진다. 그 기록은 제안을 옮긴 것으로 적힌다")
    void movesUpdateProposal() throws Exception {
        Memory target = fact("사는 곳", "서울에 산다");
        Long update = proposal("사는 곳 바뀜", "부산으로 이사했다", false);

        JsonNode result = call("memory_remember", remember("사는 곳", "부산에 산다").put("memory_id", target.id()).set("replaces", ids(update)));

        assertThat(text(result)).startsWith("saved=true status=updated memory_id=");
        assertThat(memories.findById(target.id()).orElseThrow().content()).isEqualTo("부산에 산다");
        assertThat(memories.findById(update)).isEmpty();
        MemoryCapture capture = captures.findByMemoryIdAndKindAndUndoneAtIsNull(target.id(), MemoryCaptureKind.UPDATED).getFirst();
        assertThat(capture.previousStatus()).isEqualTo(MemoryStatus.PROPOSED);
    }


    @Test
    @DisplayName("그날 합치기와 보관이 10개면 11번째 합치기는 상한 문구로 거절되고, 제안만 옮기는 쓰기는 상한에 세지 않아 받는다")
    void dailyLimit() throws Exception {
        for (int i = 0; i < MemoryCaptureLimit.ORGANIZE_DAILY_MAX; i++) {
            Memory archived = fact("보관한 " + i, "보관 본문 " + i);
            captures.save(MemoryCapture.of(archived.id(), dad.id(), conversation.id(), run.id(), MemoryCaptureKind.ARCHIVED, 1, null, false));
        }
        Memory first = fact("남은 하나", "남은 본문 하나");
        Memory second = fact("남은 둘", "남은 본문 둘");
        Long left = proposal("남은 제안", "제안 본문", false);

        JsonNode limited = call("memory_remember", remember("합친 것", "남은 본문 하나와 둘").set("replaces", ids(first.id(), second.id())));
        JsonNode proposalOnly = call("memory_remember", remember("옮긴 제안", "제안 본문을 고쳐 남긴다").set("replaces", ids(left)));

        assertThat(text(limited)).contains("오늘 정리의 상한에 닿았다");
        assertThat(status(first.id())).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(proposalOnly.path("isError").asBoolean()).as(text(proposalOnly)).isFalse();
        assertThat(memories.findById(left)).isEmpty();
    }


    @Test
    @DisplayName("어제 시작해 자정을 넘겨 도는 정리도 자정 뒤 남긴 합치기와 보관을 하루 상한에 센다")
    void dailyLimitCountsRunCrossingMidnight() throws Exception {
        jdbc.update("UPDATE proactive_check SET started_at = ? WHERE root_execution_id = ?",
            Timestamp.from(checkGuard.organizeDayStart().minusSeconds(60)), run.id());
        for (int i = 0; i < MemoryCaptureLimit.ORGANIZE_DAILY_MAX; i++) {
            Memory archived = fact("자정 뒤 보관 " + i, "보관 본문 " + i);
            captures.save(MemoryCapture.of(archived.id(), dad.id(), conversation.id(), run.id(), MemoryCaptureKind.ARCHIVED, 1, null, false));
        }
        Memory first = fact("남은 하나", "남은 본문 하나");
        Memory second = fact("남은 둘", "남은 본문 둘");

        JsonNode limited = call("memory_remember", remember("합친 것", "남은 본문 하나와 둘").set("replaces", ids(first.id(), second.id())));

        assertThat(text(limited)).contains("오늘 정리의 상한에 닿았다");
        assertThat(status(first.id())).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("사람이 되살리거나 보관 직후 되돌린 그대로인 문서는 하루 정리의 knowledge_archive 가 보관하지 않고, 되살린 적 없는 문서는 보관한다")
    void keepsRestoredDocument() throws Exception {
        Memory restored = fact("되살린 이사 일정", "이사는 지난달 15일이었다");
        archiving.archive(currentDad(), restored.id());
        archiving.restore(currentDad(), restored.id());
        Memory undone = fact("되돌린 여행 준비", "여행은 지난주에 다녀왔다");
        int base = undone.revision();
        archiving.archive(currentDad(), undone.id());
        MemoryCapture archiveCapture = captures.save(
            MemoryCapture.of(undone.id(), dad.id(), conversation.id(), run.id(), MemoryCaptureKind.ARCHIVED, base, null, false));
        captureService.undo(currentDad(), archiveCapture.id());
        Memory finished = fact("끝난 이직 지원", "이직 지원은 끝났다");

        JsonNode kept = call("knowledge_archive", json.createObjectNode().put("memory_id", restored.id()));
        JsonNode keptUndone = call("knowledge_archive", json.createObjectNode().put("memory_id", undone.id()));
        JsonNode archived = call("knowledge_archive", json.createObjectNode().put("memory_id", finished.id()));

        assertThat(text(kept)).contains("되살린 문서라 보관하지 않았다");
        assertThat(memories.findById(restored.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(text(keptUndone)).contains("되살린 문서라 보관하지 않았다");
        assertThat(memories.findById(undone.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(archived.path("isError").asBoolean()).as(text(archived)).isFalse();
        assertThat(memories.findById(finished.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("되살린 뒤 본문을 고쳐 새 마감이 생긴 문서는 하루 정리의 knowledge_archive 가 다시 보관한다")
    void archivesDocumentEditedAfterRestore() throws Exception {
        Memory edited = fact("되살린 뒤 고친 과제", "과제 마감은 지난주였다");
        archiving.archive(currentDad(), edited.id());
        archiving.restore(currentDad(), edited.id());
        memoryService.update(currentDad(), edited.id(), "과제 마감이 다음 주 금요일로 미뤄졌다", false, 3);

        JsonNode archived = call("knowledge_archive", json.createObjectNode().put("memory_id", edited.id()));

        assertThat(archived.path("isError").asBoolean()).as(text(archived)).isFalse();
        assertThat(text(archived)).doesNotContain("되살린 문서라 보관하지 않았다");
        assertThat(memories.findById(edited.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("되살린 그대로인데 보관 버전의 값이 지우기로 빈 글로 확정된 문서는 바뀌었는지 알 수 없어 하루 정리의 knowledge_archive 가 보관하지 않는다")
    void keepsRestoredDocumentWithBlankedArchiveRevision() throws Exception {
        Memory restored = fact("요약만 치운 되살린 문서", "이 문서의 본문은 그대로다");
        archiving.archive(currentDad(), restored.id());
        archiving.restore(currentDad(), restored.id());
        jdbc.update(
            "UPDATE memory_revision SET erased_at = ?, title = '', content = '', summary = NULL, data_key_id = NULL WHERE memory_id = ?",
            Timestamp.from(clock.instant()), restored.id());

        JsonNode kept = call("knowledge_archive", json.createObjectNode().put("memory_id", restored.id()));

        assertThat(text(kept)).contains("되살린 문서라 보관하지 않았다");
        assertThat(memories.findById(restored.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
    }


    @Test
    @DisplayName("주인만 쓰는 기본 비서의 하루 정리는 영역 집합 전체를 읽고, 두 영역에 걸친 같은 이슈를 고른 영역 하나로 합치며, 영역을 비우거나 집합 밖 영역을 고른 새 문서는 거절한다")
    void mergesAcrossAreasOfOneRun() throws Exception {
        organizeAreas(List.of("core", "health"));
        Memory core = memoryService.createDocument(currentDad(), "core", "ankle", "발목 접질림", "지난주 계단에서 왼쪽 발목을 접질렸다");
        Memory health = memoryService.createDocument(currentDad(), "health", "ankle-rehab", "발목 재활", "발목 재활 운동을 하루 두 번 한다");

        JsonNode found = call("memory_search", json.createObjectNode().put("query", "발목"));
        JsonNode noArea = call("knowledge_write", json.createObjectNode().put("document_key", "ankle-all").put("title", "발목").put("content", "발목")
            .set("replaces", ids(core.id(), health.id())));
        JsonNode outside = call("knowledge_write", json.createObjectNode().put("document_key", "ankle-all").put("title", "발목").put("content", "발목")
            .put("collection", "finance").set("replaces", ids(core.id(), health.id())));
        JsonNode merged = call("knowledge_write", json.createObjectNode().put("document_key", "ankle-rehab").put("title", "발목 부상과 재활")
            .put("content", "왼쪽 발목을 접질려 재활 운동을 하루 두 번 한다").put("collection", "health").set("replaces", ids(core.id(), health.id())));

        assertThat(text(found)).contains("\"id\":" + core.id(), "\"id\":" + health.id());
        assertThat(text(noArea)).contains("지시문의 받는 기억 영역 가운데 골라");
        assertThat(outside.path("isError").asBoolean()).as(text(outside)).isTrue();
        assertThat(merged.path("isError").asBoolean()).as(text(merged)).isFalse();
        Memory result = newestTitled("발목 부상과 재활");
        assertThat(result.collection()).isEqualTo("health");
        assertThat(result.documentKey()).isEqualTo("ankle-rehab");
        assertThat(status(core.id())).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(status(health.id())).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("영역 칸이 모두 빈 하루 정리 실행은 어느 영역에도 쓰지 못한다")
    void emptyScopeRefusesWrites() throws Exception {
        organizeAreas(null);
        Memory first = fact("아침 커피", "아침에는 라떼");
        Memory second = fact("오후 차", "오후에는 녹차");

        JsonNode result = call("memory_remember", remember("음료 취향", "라떼와 녹차").set("replaces", ids(first.id(), second.id())));

        assertThat(result.path("isError").asBoolean()).as(text(result)).isTrue();
        assertThat(status(first.id())).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("깨진 연결이 있는 문서는 출처 없이 memory_id 로 고쳐지고 하루 상한에 세며, 깨진 연결이 없는 문서의 고치기는 출처 없는 쓰기로 거절한다. 정리의 memory_read 는 그 문서를 가리킬 [[key]] 를 알린다")
    void fixesBrokenLinkWithinLimit() throws Exception {
        organizeAreas(List.of("core", "health"));
        memoryService.createDocument(currentDad(), "health", "ankle-rehab", "발목 재활", "재활 운동을 한다");
        Memory broken = memoryService.createDocument(currentDad(), "core", "ankle", "발목 접질림", "재활은 [[ankle-rehab-plan]] 을 본다");
        Memory brokenToo = memoryService.createDocument(currentDad(), "core", "knee", "무릎", "무릎은 [[knee-plan]] 을 본다");
        Memory sound = memoryService.createDocument(currentDad(), "core", "wrist", "손목", "손목은 [[ankle-rehab]] 처럼 쉰다");
        for (int i = 0; i < MemoryCaptureLimit.ORGANIZE_DAILY_MAX - 1; i++) {
            Memory archived = fact("보관한 " + i, "보관 본문 " + i);
            captures.save(MemoryCapture.of(archived.id(), dad.id(), conversation.id(), run.id(), MemoryCaptureKind.ARCHIVED, 1, null, false));
        }

        JsonNode refused = call("knowledge_write", json.createObjectNode().put("memory_id", sound.id()).put("title", "손목").put("content", "손목은 쉰다"));
        JsonNode fixed = call("knowledge_write", json.createObjectNode().put("memory_id", broken.id()).put("title", "발목 접질림")
            .put("content", "재활은 [[ankle-rehab]] 을 본다"));
        JsonNode limited = call("knowledge_write", json.createObjectNode().put("memory_id", brokenToo.id()).put("title", "무릎")
            .put("content", "무릎은 쉰다"));

        assertThat(text(call("memory_read", json.createObjectNode().put("id", sound.id())))).as("정리의 읽기는 이 문서를 가리킬 연결을 알린다")
            .contains("이 문서를 가리키는 연결: [[wrist]]");
        assertThat(text(refused)).contains("정리에서는 새 지식 문서를 만들지 않는다");
        assertThat(fixed.path("isError").asBoolean()).as(text(fixed)).isFalse();
        assertThat(memories.findById(broken.id()).orElseThrow().content()).isEqualTo("재활은 [[ankle-rehab]] 을 본다");
        assertThat(text(limited)).contains("오늘 정리의 상한에 닿았다");
        assertThat(memories.findById(brokenToo.id()).orElseThrow().content()).isEqualTo("무릎은 [[knee-plan]] 을 본다");
    }


    private Memory fact(String title, String content) {
        return memoryService.create(currentDad(), MemoryScope.USER, title, content, false);
    }


    /** 이 기능 전에 에이전트가 남긴 제안과 그 기록을 만든다. 사람 질문이 없는 실행이 남긴 것이다. */
    private Long proposal(String title, String content, boolean externalRead) {
        Memory proposed = memoryService.proposeUser(currentDad(), title, content, 990_301L);
        captures.save(MemoryCapture.of(proposed.id(), dad.id(), conversation.id(), 990_301L, MemoryCaptureKind.PROPOSED, null, null, externalRead));
        return proposed.id();
    }


    /** 이 실행을 주인만 쓰는 기본 비서의 정리로 바꾼다. {@code areas} 가 null 이면 두 영역 칸이 모두 빈 실행이다. */
    private void organizeAreas(List<String> areas) {
        check.recordTargetCollection(null);
        if (areas != null) {
            check.recordTargetCollections(areas);
        }
        check = checks.save(check);
    }


    private ArrayNode ids(Long... values) {
        ArrayNode array = json.createArrayNode();
        for (Long value : values) {
            array.add(value);
        }
        return array;
    }


    @Test
    @DisplayName("하루 정리는 묶음을 새로 쓰거나 고치거나 합치지 못한다. 남은 제안을 함께 주어도, 깨진 연결이 있어도 같고 제안도 그대로 남으며, 읽고 보관만 할 수 있다고 알린다")
    void neverWritesLinkedRecords() throws Exception {
        String body = "영화 15시, [[missing-ledger]] 에 19,000원";
        Memory linked = memoryService.createDocument(currentDad(), "core", "linked-record-movie", "딸린 기록: 영화", body);
        Memory other = memoryService.createDocument(currentDad(), "core", "linked-record-movie-2", "딸린 기록: 영화", "영화 19시");
        Long proposal = proposal("영화 제안", "영화 17시", false);

        ObjectNode revise = json.createObjectNode().put("memory_id", linked.id()).put("title", "딸린 기록: 영화").put("content", "영화 17시");
        ObjectNode create = json.createObjectNode().put("document_key", "linked-record-new").put("title", "딸린 기록: 새").put("content", "영화 17시")
            .put("collection", "core");
        ObjectNode merge = create.deepCopy().put("document_key", "movies");
        List<JsonNode> refused = List.of(
            call("knowledge_write", revise),
            call("knowledge_write", revise.deepCopy().set("replaces", ids(proposal))),
            call("knowledge_write", create.deepCopy().set("replaces", ids(proposal))),
            call("memory_remember", remember("딸린 기록: 영화", "영화 17시").put("memory_id", linked.id()).set("replaces", ids(proposal))),
            call("knowledge_write", merge.set("replaces", ids(linked.id(), other.id()))),
            call("memory_remember", remember("영화 모음", "영화 둘").set("replaces", ids(linked.id(), other.id()))));

        assertThat(refused).allSatisfy(result -> assertThat(text(result))
            .startsWith("saved=false status=linked_record\n").contains("읽고 보관만 할 수 있다", "다시 하지 않는다"));
        assertThat(mine()).extracting(Memory::id).containsExactlyInAnyOrder(linked.id(), other.id(), proposal);
        assertThat(memories.findById(linked.id()).orElseThrow().content()).isEqualTo(body);
        assertThat(status(linked.id())).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(status(proposal)).isEqualTo(MemoryStatus.PROPOSED);
    }


    @Test
    @DisplayName("하루 정리가 묶음과 똑같은 글을 일반 문서로 합치면 묶음을 저장된 것으로 답하지 않고 새 문서를 만들며, 묶음은 그대로 둔다")
    void sameTextAsLinkedRecordIsNotTheLinkedRecord() throws Exception {
        for (String tool : List.of("knowledge_write", "memory_remember")) {
            Memory linked = memoryService.createDocument(currentDad(), "core", "linked-record-" + tool.replace('_', '-'), "영화 " + tool, "영화 15시 " + tool);
            Memory old = memoryService.createDocument(currentDad(), "core", "old-" + tool.replace('_', '-'), "옛 영화 " + tool, "영화 메모 " + tool);
            ObjectNode merge = remember(linked.title(), linked.content());
            if ("knowledge_write".equals(tool)) {
                merge.put("document_key", "movies");
            }

            String result = text(call(tool, merge.set("replaces", ids(old.id()))));

            assertThat(result).as(tool).startsWith("saved=true status=created").doesNotContain("memory_id=" + linked.id());
            assertThat(status(old.id())).as(tool).isEqualTo(MemoryStatus.FORGOTTEN);
            Memory kept = memories.findById(linked.id()).orElseThrow();
            assertThat(kept.status()).isEqualTo(MemoryStatus.ACCEPTED);
            assertThat(kept.revision()).isEqualTo(linked.revision());
        }
    }


    @Test
    @DisplayName("보관한 묶음을 하루 정리가 번호로 고치려 해도 되살리라고 안내하지 않고 읽고 보관만 할 수 있다고 거절한다")
    void archivedLinkedRecordIsRefusedTheSameWay() throws Exception {
        Memory linked = memoryService.createDocument(currentDad(), "core", "linked-record-movie", "딸린 기록: 영화", "상태: 끝남");
        call("knowledge_archive", json.createObjectNode().put("memory_id", linked.id()));
        Long proposal = proposal("영화 제안", "영화 17시", false);
        ObjectNode revise = json.createObjectNode().put("memory_id", linked.id()).put("title", "딸린 기록: 영화").put("content", "영화 17시");

        for (ObjectNode arguments : List.of(revise.deepCopy(), revise.deepCopy().<ObjectNode>set("replaces", ids(proposal)))) {
            assertThat(text(call("knowledge_write", arguments))).startsWith("saved=false status=linked_record\n").doesNotContain("되살릴 수 있다");
        }
        assertThat(memories.findById(linked.id()).orElseThrow().content()).isEqualTo("상태: 끝남");
        assertThat(status(proposal)).isEqualTo(MemoryStatus.PROPOSED);
    }


    @Test
    @DisplayName("하루 정리는 묶음을 읽고 보관한다. 사용자가 되살린 그대로인 묶음은 다시 보관하지 않는다")
    void readsAndArchivesLinkedRecord() throws Exception {
        Memory linked = memoryService.createDocument(currentDad(), "core", "linked-record-movie", "딸린 기록: 영화", "상태: 끝남");
        ObjectNode target = json.createObjectNode().put("memory_id", linked.id());

        assertThat(text(call("memory_read", json.createObjectNode().put("id", linked.id())))).contains("상태: 끝남");
        assertThat(call("knowledge_archive", target).path("isError").asBoolean()).isFalse();
        assertThat(memories.findById(linked.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);

        archiving.restore(currentDad(), linked.id());
        call("knowledge_archive", target);
        assertThat(memories.findById(linked.id()).orElseThrow().retrieval()).isNotEqualTo(MemoryRetrieval.ARCHIVE);
    }


    private ObjectNode remember(String title, String content) {
        return json.createObjectNode().put("title", title).put("content", content).put("collection", "core");
    }


    private MemoryStatus status(Long id) {
        return memories.findById(id).map(Memory::status).orElse(null);
    }


    private List<Memory> mine() {
        return memories.findAll().stream().filter(memory -> dad.id().equals(memory.ownerUserId())).toList();
    }


    private Memory newest() {
        return mine().stream().max((left, right) -> Long.compare(left.id(), right.id())).orElseThrow();
    }


    private Memory newestTitled(String title) {
        return mine().stream().filter(memory -> title.equals(memory.title())).findFirst().orElseThrow();
    }


    private CurrentUser currentDad() {
        return new CurrentUser(dad.id(), dad.email(), "아빠", 1L, UserRole.ADMIN);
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


    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("하루 정리는 영역 하나든 전체든 종류를 주거나 바꾸지 못하고, 합치면 옛 기억의 종류를 이어받기만 한다")
    void organizeOnlyInheritsKinds(boolean allAreas) throws Exception {
        if (allAreas) {
            organizeAreas(List.of("core"));
        }
        Memory first = fact("옛 경력", "결제 서버를 만들었다");
        Memory second = fact("옛 공부", "분산 시스템을 배운다");
        MemoryAccess core = MemoryAccess.of(Set.of("core"));
        captureService.setKinds(currentDad(), core, first.id(), new MemoryKinds(List.of(MemoryKind.CAREER)));
        captureService.setKinds(currentDad(), core, second.id(), new MemoryKinds(List.of(MemoryKind.STUDY)));

        ObjectNode merge = remember("커리어 정리", "결제 서버를 만들었고 분산 시스템을 배운다").set("replaces", ids(first.id(), second.id()));
        ObjectNode given = merge.deepCopy();
        given.putArray("kinds").add("resume");
        ObjectNode set = json.createObjectNode().put("memory_id", first.id());
        set.putArray("kinds");
        assertThat(text(call("memory_remember", given))).startsWith("saved=false status=not_allowed\n")
            .contains("kinds 없이 같은 호출을 다시 부른다").doesNotContain("사용자에게 바로 알린다");
        assertThat(text(call("memory_set_kinds", set))).startsWith("saved=false status=not_allowed\n")
            .contains("다시 부르지 않고 남은 정리를 이어 간다").doesNotContain("사용자에게 바로 알린다");
        assertThat(memories.findById(first.id()).orElseThrow().kinds().keys()).containsExactly("career");

        assertThat(text(call("memory_remember", merge))).startsWith("saved=true status=created").contains(" kinds=career,study\n");
        assertThat(newest().kinds().keys()).containsExactly("career", "study");
    }
}
