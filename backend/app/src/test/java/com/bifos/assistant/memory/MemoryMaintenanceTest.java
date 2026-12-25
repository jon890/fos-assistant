package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.FeedbackEvent;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.feedback.infra.FeedbackEventRepository;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.infra.MemoryRevisionRepository;
import com.bifos.assistant.memory.maintenance.application.MemoryMaintenanceJob;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionContextSource;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionContextSourceRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 기억 정비 작업의 바로 보관을 확인한다(ADR-20261015 / memory-maintenance 의 2026-12-04 개정). 규칙에 걸린 개인 맥락 주제 문서는 보관되고
 * {@code MAINTENANCE_APPLIED} 사건이 남는다. 계약은 {@code docs/features/memory/memory/flow.md} 의 「정비 루프」 가 갖는다.
 */
@BackendIntegrationTest
class MemoryMaintenanceTest {

    @Autowired
    MemoryMaintenanceJob job;

    @Autowired
    MemoryArchiving archiving;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryRepository memories;

    @Autowired
    FeedbackEventRepository events;

    @Autowired
    DecisionFeedbackRecorder recorder;

    @Autowired
    ExecutionContextSourceRepository contextSources;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentRepository agents;

    @Autowired
    JdbcTemplate jdbc;

    private CurrentUser dad;
    private CurrentUser mom;
    private CurrentUser kid;
    private final Instant now = Instant.now();


    @BeforeEach
    void setUp() {
        dad = admin("dad");
        mom = admin("mom");
        AppUser kidRow = users.save(AppUser.of("kid-" + UUID.randomUUID() + "@example.com", "아이", 1L, UserRole.MEMBER));
        kid = new CurrentUser(kidRow.id(), kidRow.email(), "아이", 1L, UserRole.MEMBER);
    }


    @AfterEach
    void tearDown() {
        List<Long> ids = List.of(dad.id(), mom.id(), kid.id());
        for (Long id : ids) {
            jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", id);
            jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", id);
            jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", id);
            jdbc.update("DELETE FROM app_user WHERE id = ?", id);
        }
        // 제목은 암호문으로 저장돼 글자로 찾을 수 없다. 남으면 같은 그룹의 다른 검사가 읽는다
        jdbc.update("DELETE FROM memory_revision WHERE memory_id IN (SELECT id FROM memory WHERE scope = 'GROUP' AND group_id = 1)");
        jdbc.update("DELETE FROM memory WHERE scope = 'GROUP' AND group_id = 1");
    }


    @Test
    @DisplayName("오래 실리지 않고 부정 단추가 눌린 개인 기억은 바로 보관되고, 보관 전 버전과 근거를 담은 MAINTENANCE_APPLIED 사건이 남는다")
    void archivesStaleMemoryAndRecordsEvent() {
        Memory stale = oldMemory(dad, "정비 테스트 오래된 상태", "이번 달 출장 중이다", 100);
        marked(dad, stale, FeedbackEventType.MARKED_WRONG);

        job.runFor(now, owners());

        Memory after = memories.findById(stale.id()).orElseThrow();
        assertThat(after.retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(after).extracting(Memory::title, Memory::content).containsExactly(stale.title(), stale.content());
        assertThat(revisions.findByIdMemoryIdOrderByIdRevisionAsc(stale.id()))
            .extracting(MemoryRevision::reason)
            .as("보관 전 값을 남긴 버전에 규칙의 까닭이 적힌다")
            .contains("maintenance:archive");
        List<FeedbackEvent> applied = appliedOf(dad, stale);
        assertThat(applied).hasSize(1);
        FeedbackEvent event = applied.get(0);
        assertThat(event.reasonCode()).isEqualTo("ARCHIVE");
        assertThat(event.actor()).isEqualTo(FeedbackActor.SYSTEM);
        assertThat(event.subjectVersion()).isEqualTo("1");
        assertThat(event.detail().mode()).isEqualTo("APPLY");
        assertThat(event.detail().ruleVersion()).isEqualTo(4);
        assertThat(event.detail().evidence().path("idleDays").intValue()).isEqualTo(90);
        assertThat(event.detail().evidence().path("unwantedMarks").intValue()).isEqualTo(1);
        assertThat(event.detail().evidence().has("archivable")).isFalse();
        assertThat(events.findByUserIdAndEventTypeOrderByOccurredAtAscIdAsc(dad.id(), FeedbackEventType.MAINTENANCE_PROPOSED))
            .as("후보 사건은 더 만들지 않는다")
            .isEmpty();
    }


    @Test
    @DisplayName("최근에 만들었거나 기간 안에 실렸거나 부정 단추가 없는 기억은 보관하지 않는다")
    void skipsMemoriesThatDoNotMeetTheRule() {
        Memory fresh = oldMemory(dad, "정비 테스트 최근", "최근 항목", 10);
        marked(dad, fresh, FeedbackEventType.MARKED_IRRELEVANT);
        Memory loaded = oldMemory(dad, "정비 테스트 실린 항목", "실린 항목", 100);
        marked(dad, loaded, FeedbackEventType.MARKED_IRRELEVANT);
        Conversation conversation = conversations.save(Conversation.startedBy(dad.id(), "정비 테스트 대화", null, Instant.now()));
        AgentExecution run = McpCallSigner.running(
            executions, agents, dad.id(), conversation.id(), "memory-maintenance", "fos-" + UUID.randomUUID());
        contextSources.save(ExecutionContextSource.of(run.id(), 0, "MEMORY_INDEX", "memory:" + loaded.id(), "TITLE", "FRESH"));
        Memory quiet = oldMemory(dad, "정비 테스트 단추 없음", "단추가 없는 항목", 100);

        job.runFor(now, owners());

        for (Memory memory : List.of(fresh, loaded, quiet)) {
            assertThat(memories.findById(memory.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
            assertThat(appliedOf(dad, memory)).isEmpty();
        }
        jdbc.update("DELETE FROM execution_context_source WHERE execution_id = ?", run.id());
        jdbc.update("DELETE FROM agent_execution WHERE id = ?", run.id());
        jdbc.update("DELETE FROM conversation WHERE id = ?", conversation.id());
    }


    @Test
    @DisplayName("같은 제목과 본문의 기억이 둘이면 오래된 쪽을 남기고 새 쪽만 DEDUP 으로 보관한다")
    void archivesNewerDuplicate() {
        Memory older = oldMemory(dad, "정비 테스트 중복", "딸은 땅콩을 먹지 않는다", 5);
        Memory newer = oldMemory(dad, "정비 테스트 중복", "딸은 땅콩을 먹지 않는다", 2);
        Memory other = oldMemory(dad, "정비 테스트 중복", "다른 글", 1);

        job.runFor(now, owners());

        assertThat(memories.findById(older.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(memories.findById(other.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(memories.findById(newer.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        List<FeedbackEvent> applied = appliedOf(dad, newer);
        assertThat(applied).hasSize(1);
        assertThat(applied.get(0).reasonCode()).isEqualTo("DEDUP");
        assertThat(applied.get(0).detail().evidence().path("keepMemoryId").longValue()).isEqualTo(older.id());
    }


    @Test
    @DisplayName("같은 글의 오래된 쪽이 오래 안 쓰여 보관되면 새 쪽은 같은 글로 보관하지 않고 남긴다")
    void keepsDuplicateWhenOlderIsArchivedAsStale() {
        Memory older = oldMemory(dad, "정비 테스트 보관된 원본", "아들은 수영을 배운다", 100);
        marked(dad, older, FeedbackEventType.MARKED_WRONG);
        Memory newer = oldMemory(dad, "정비 테스트 보관된 원본", "아들은 수영을 배운다", 2);

        job.runFor(now, owners());

        assertThat(memories.findById(older.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(appliedOf(dad, older)).extracting(FeedbackEvent::reasonCode).containsExactly("ARCHIVE");
        assertThat(memories.findById(newer.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(appliedOf(dad, newer)).isEmpty();
    }


    @Test
    @DisplayName("그룹 기억은 같은 규칙에 걸려도 보관하지 않고 관리자에게 사건도 남기지 않는다")
    void skipsGroupMemory() {
        Memory shared = memoryService.create(
            dad, MemoryScope.GROUP, "정비 테스트 그룹", "오래된 그룹 상태", "core", MemoryRetrieval.SEARCH);
        jdbc.update("UPDATE memory SET created_at = ? WHERE id = ?", Timestamp.from(now.minus(Duration.ofDays(100))), shared.id());
        marked(dad, shared, FeedbackEventType.MARKED_WRONG);

        job.runFor(now, owners());

        assertThat(memories.findById(shared.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(appliedOf(dad, shared)).isEmpty();
        assertThat(appliedOf(mom, shared)).isEmpty();
    }


    @Test
    @DisplayName("한 번 보관한 문서를 사람이 되살린 그대로 두면 다음 날 같은 규칙이 다시 보관하지 않는다")
    void restoredMemoryIsNotArchivedAgain() {
        Memory stale = oldMemory(dad, "정비 테스트 되살림", "오래된 상태", 100);
        marked(dad, stale, FeedbackEventType.MARKED_WRONG);
        job.runFor(now, owners());
        archiving.restore(dad, stale.id());

        job.runFor(now.plus(Duration.ofDays(1)), owners());

        assertThat(memories.findById(stale.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(appliedOf(dad, stale)).hasSize(1);
    }


    @Test
    @DisplayName("되살린 뒤 본문을 고친 문서는 다음 날 같은 규칙이 다시 보관한다")
    void restoredThenEditedMemoryIsArchivedAgain() {
        Memory stale = oldMemory(dad, "정비 테스트 되살린 뒤 고침", "오래된 상태", 100);
        marked(dad, stale, FeedbackEventType.MARKED_WRONG);
        job.runFor(now, owners());
        archiving.restore(dad, stale.id());
        memoryService.update(dad, stale.id(), "새 마감은 다음 달 20일이다", false, 3);

        job.runFor(now.plus(Duration.ofDays(1)), owners());

        assertThat(memories.findById(stale.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(appliedOf(dad, stale)).hasSize(2);
    }


    @Test
    @DisplayName("기억을 제안한 대화를 지워도 같은 열쇠의 정비 사건은 남는다")
    void forgettingConversationKeepsMaintenanceEvents() {
        Memory stale = oldMemory(dad, "정비 테스트 대화 삭제", "오래된 상태", 100);
        marked(dad, stale, FeedbackEventType.MARKED_WRONG);
        job.runFor(now, owners());
        Conversation conversation = conversations.save(Conversation.startedBy(dad.id(), "정비 테스트 제안 대화", null, Instant.now()));
        recorder.record(FeedbackEntry.of(
            dad.id(), FeedbackSubjectType.MEMORY, stale.id(), FeedbackEventType.ACCEPTED, FeedbackActor.USER, now)
            .conversation(conversation.id()));

        recorder.forgetConversation(dad.id(), conversation.id());

        assertThat(events.findByUserIdAndSubjectKeyInOrderByOccurredAtAscIdAsc(dad.id(), List.of("memory:" + stale.id())))
            .extracting(FeedbackEvent::eventType)
            .as("제안 사건은 지우고 정비 사건은 남긴다")
            .contains(FeedbackEventType.MAINTENANCE_APPLIED)
            .doesNotContain(FeedbackEventType.ACCEPTED);
        jdbc.update("DELETE FROM conversation WHERE id = ?", conversation.id());
    }


    @Test
    @DisplayName("next-step- 습관 문서는 오래 안 쓰이고 부정 단추가 눌려도 보관하지 않는다. 같은 조건의 일반 문서는 보관한다")
    void skipsStaleHabitDocument() {
        Memory habit = oldDocument(dad, "next-step-purchase-accountbook", "정비 테스트 습관", "구매 뒤 가계부 등록", 100);
        Memory ordinary = oldDocument(dad, "accountbook", "정비 테스트 일반", "가계부 분류 기준", 100);
        marked(dad, habit, FeedbackEventType.MARKED_WRONG);
        marked(dad, ordinary, FeedbackEventType.MARKED_WRONG);

        job.runFor(now, owners());

        assertThat(memories.findById(habit.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(appliedOf(dad, habit)).isEmpty();
        assertThat(memories.findById(ordinary.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("제목과 본문이 같은 next-step- 습관 문서 둘은 같은 글로 보관하지 않는다. 일반 문서는 새 쪽을 보관한다")
    void skipsDuplicateHabitDocuments() {
        Memory older = oldDocument(dad, "next-step-a", "정비 테스트 습관 사본", "구매 뒤 가계부 등록", 5);
        Memory newer = oldDocument(dad, "next-step-b", "정비 테스트 습관 사본", "구매 뒤 가계부 등록", 2);
        oldDocument(dad, "ordinary-a", "정비 테스트 일반 사본", "가계부 분류 기준", 5);
        Memory ordinaryNewer = oldDocument(dad, "ordinary-b", "정비 테스트 일반 사본", "가계부 분류 기준", 2);

        job.runFor(now, owners());

        assertThat(memories.findById(older.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(memories.findById(newer.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(memories.findById(ordinaryNewer.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    @Test
    @DisplayName("묶음은 오래 안 쓰이고 부정 단추가 눌려도, 제목과 본문이 같은 묶음이 둘이어도 정비 규칙이 보관하지 않는다")
    void skipsLinkedRecords() {
        Memory older = oldDocument(dad, "linked-record-a", "정비 테스트 묶음", "영화 15시, 지출 19,000원", 100);
        Memory newer = oldDocument(dad, "linked-record-b", "정비 테스트 묶음", "영화 15시, 지출 19,000원", 99);
        Memory ordinary = oldDocument(dad, "movie", "정비 테스트 일반", "영화 취향", 100);
        for (Memory memory : List.of(older, newer, ordinary)) {
            marked(dad, memory, FeedbackEventType.MARKED_WRONG);
        }

        job.runFor(now, owners());

        assertThat(memories.findById(older.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(memories.findById(newer.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(memories.findById(ordinary.id()).orElseThrow().retrieval()).as("대조").isEqualTo(MemoryRetrieval.ARCHIVE);
    }


    private Memory oldDocument(CurrentUser owner, String key, String title, String content, int ageDays) {
        Memory document = memories.save(Memory.document(owner.id(), "knowledge", key, title, content, now));
        jdbc.update("UPDATE memory SET created_at = ? WHERE id = ?", Timestamp.from(now.minus(Duration.ofDays(ageDays))), document.id());
        return document;
    }


    private CurrentUser admin(String name) {
        AppUser row = users.save(AppUser.of(name + "-" + UUID.randomUUID() + "@example.com", name, 1L, UserRole.ADMIN));
        return new CurrentUser(row.id(), row.email(), name, 1L, UserRole.ADMIN);
    }


    private Memory oldMemory(CurrentUser owner, String title, String content, int ageDays) {
        Memory memory = memoryService.create(
            owner, MemoryScope.USER, title, content, "core", MemoryRetrieval.SEARCH);
        jdbc.update("UPDATE memory SET created_at = ? WHERE id = ?", Timestamp.from(now.minus(Duration.ofDays(ageDays))), memory.id());
        return memory;
    }


    private void marked(CurrentUser user, Memory memory, FeedbackEventType type) {
        recorder.record(FeedbackEntry.of(user.id(), FeedbackSubjectType.MEMORY, memory.id(), type, FeedbackActor.USER, now));
    }


    private List<Long> owners() {
        return List.of(dad.id(), mom.id(), kid.id());
    }


    private List<FeedbackEvent> appliedOf(CurrentUser user, Memory memory) {
        return events.findByUserIdAndEventTypeOrderByOccurredAtAscIdAsc(user.id(), FeedbackEventType.MAINTENANCE_APPLIED).stream()
            .filter(event -> event.subjectKey().equals("memory:" + memory.id()))
            .toList();
    }
}
