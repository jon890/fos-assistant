package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 출처별 한꺼번에 지우기가 그 표시가 있는 주제 문서만 지우기 대기로 바꾸고, 대화 메시지와 상관없이 24시간 안에 되돌리며, 대화에서 지운 줄은 이 길로 되돌리지
 * 않는지 확인한다(docs/features/memory/memory-capture-rules/spec.md 의 REQ5).
 */
@BackendIntegrationTest
class MemoryProvenanceForgetTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser MOM = new CurrentUser(2L, "mom@example.com", "mom", 1L, UserRole.MEMBER);
    private static final String AGENT_CODE = "memory-provenance-forget-test";
    private static final Instant NOW = Instant.parse("2026-12-06T03:00:00Z");
    private static final MemoryAccess ACCESS = MemoryAccess.of(Set.of("core", MemoryCollection.KNOWLEDGE.key()));
    private static final AtomicLong EXECUTIONS = new AtomicLong(970_000L);

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    TaskKnowledge taskKnowledge;

    @Autowired
    MemoryArchiving archiving;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    MemoryRepository memories;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentRepository agents;

    @Autowired
    TestClock clock;

    private Long conversationId;


    @BeforeEach
    void setUp() {
        captures.deleteAll();
        revisions.deleteAll();
        memories.deleteAll();
        clock.set(NOW);
        Long agentId = agents.findByCode(AGENT_CODE).orElseGet(() -> agents.save(Agent.of(
            AGENT_CODE, "출처별 지우기 검사", AGENT_CODE, "http://runtime.test/p/" + AGENT_CODE,
            CostMode.API, CredentialScope.DEDICATED, null))).id();
        conversationId = conversations.save(Conversation.startedBy(DAD.id(), "출처별 지우기", agentId, NOW.minusSeconds(600))).id();
    }


    private Long remember(String title, String content, Kind... kinds) {
        return captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            title, content, null, null, null, EXECUTIONS.incrementAndGet(), conversationId, kinds.length > 0, List.of(), marks(kinds)))
            .memoryId();
    }


    private List<Mark> marks(Kind... kinds) {
        return Arrays.stream(kinds).map(kind -> new Mark(kind, conversationId, EXECUTIONS.get(), NOW)).toList();
    }


    private MemoryStatus status(Long id) {
        return memories.findById(id).map(memory -> memory.status()).orElse(null);
    }


    @Test
    @DisplayName("바깥 글 표시가 있는 기억과 지식 문서, 보관한 기억, 개인 작업 지식만 지우기 대기가 되고 나머지는 그대로다")
    void forgetsOnlyMarkedTopics() {
        Long mail = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        Long archived = remember("옛 지원", "메일에서 본 옛 지원 회사", Kind.EXTERNAL);
        archiving.archive(DAD, archived);
        Long direct = remember("음식", "매운 음식을 못 먹는다");
        Long unattended = remember("예약 결과", "맡긴 실행이 찾은 식당", Kind.UNATTENDED);
        Long document = knowledge.write(DAD, new KnowledgeWriteRequest("job-search", "이직 준비", "메일로 받은 일정",
            null, EXECUTIONS.incrementAndGet(), conversationId, true, marks(Kind.EXTERNAL))).memoryId();
        Long task = taskKnowledge.write(DAD, new KnowledgeWriteRequest("example-com", "예시 사이트", "로그인 뒤 메뉴",
            null, EXECUTIONS.incrementAndGet(), conversationId, true, marks(Kind.EXTERNAL))).memoryId();

        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);

        assertThat(ids).containsExactlyInAnyOrder(mail, archived, document, task);
        assertThat(List.of(mail, archived, document, task)).allSatisfy(id -> assertThat(status(id)).isEqualTo(MemoryStatus.FORGOTTEN));
        assertThat(status(direct)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(status(unattended)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(Objects.toString(assembler.assembleForOwner(DAD).instructions(), "")).doesNotContain("면접 날짜", "이직 준비").contains("음식");
    }


    @Test
    @DisplayName("사람이 묻지 않은 실행 표시를 고르면 그 표시의 기억만 지운다")
    void forgetsUnattendedMarks() {
        Long unattended = remember("예약 결과", "맡긴 실행이 찾은 식당", Kind.UNATTENDED);
        Long mail = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);

        assertThat(forgetting.forgetByProvenance(DAD, Kind.UNATTENDED)).containsExactly(unattended);
        assertThat(status(mail)).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("같은 대화에 메시지를 보내도 24시간 안에는 되돌리고, 되돌린 기억은 다음 조립에 다시 든다")
    void undoesAfterMessageWithinDay() {
        Long mail = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);
        clock.set(NOW.plus(Duration.ofHours(2)));
        messages.save(ChatMessage.fromUser(conversationId, DAD.id(), "다음 질문", NOW.plus(Duration.ofHours(1))));

        assertThat(forgetting.undoByProvenance(DAD, ids)).containsExactly(mail);

        assertThat(status(mail)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(assembler.assembleForOwner(DAD).instructions()).contains("면접 날짜");
    }


    @Test
    @DisplayName("24시간이 지나면 시간 정리가 확정해 줄이 없어지고 되돌리지 못한다")
    void settlesAfterDay() {
        Long mail = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);
        clock.set(NOW.plus(Duration.ofHours(25)));

        forgetting.settleExpired();

        assertThat(memories.findById(mail)).isEmpty();
        assertThat(forgetting.undoByProvenance(DAD, ids)).isEmpty();
    }


    @Test
    @DisplayName("대화에서 지운 기억은 출처별 되돌리기로 되돌리지 못한다")
    void doesNotUndoConversationForget() {
        Long mail = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        forgetting.forget(DAD, MemoryAccess.owner(), mail, null, EXECUTIONS.incrementAndGet(), conversationId, false);

        assertThat(forgetting.undoByProvenance(DAD, List.of(mail))).isEmpty();
        assertThat(status(mail)).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("되돌릴 수 있는 출처별 지우기를 다시 읽으면 요청자의 대기만 나오고, 대화에서 지운 줄과 24시간 지난 줄은 빠진다")
    void readsUndoableProvenanceForgets() {
        Long chat = remember("병원 예약", "메일에서 본 병원 예약은 12월 11일", Kind.EXTERNAL);
        forgetting.forget(DAD, MemoryAccess.owner(), chat, null, EXECUTIONS.incrementAndGet(), conversationId, false);
        Long mail = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);

        assertThat(ids).containsExactly(mail);
        assertThat(forgetting.undoableByProvenance(DAD)).containsExactly(mail);
        assertThat(forgetting.undoableByProvenance(MOM)).isEmpty();

        clock.set(NOW.plus(Duration.ofHours(25)));
        assertThat(forgetting.undoableByProvenance(DAD)).isEmpty();
    }


    @Test
    @DisplayName("지운 것과 같은 글을 다시 기억하면 대기와 부딪히지 않고 새로 남고, 되돌리면 둘 다 남는다")
    void rememberSameTextWhilePending() {
        Long mail = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);

        Long again = remember("면접 날짜", "메일에서 본 면접은 12월 10일");

        assertThat(again).isNotEqualTo(mail);
        assertThat(forgetting.undoByProvenance(DAD, ids)).containsExactly(mail);
        assertThat(status(mail)).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("대화에서 지운 같은 글을 새로 기억해도 지우기 기록을 없애지 않고 별도 줄을 만든다")
    void rememberSameTextAfterChatForget() {
        Long before = remember("합성 제목", "합성 본문");
        forgetting.forget(DAD, MemoryAccess.owner(), before, null, EXECUTIONS.incrementAndGet(), conversationId, false);
        var capture = captures.findByMemoryIdAndKindAndUndoneAtIsNull(before, MemoryCaptureKind.FORGOTTEN).getFirst();
        Long again = remember("합성 제목", "합성 본문");
        assertThat(again).isNotEqualTo(before);
        assertThat(status(before)).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(captureService.undo(DAD, capture.id())).isTrue();
        assertThat(List.of(status(before), status(again))).containsOnly(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("되돌린 뒤 같은 글을 또 기억하면 새로 만들지 않고 되돌린 기억을 답한다")
    void remembersRestoredTextOnce() {
        Long mail = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);

        forgetting.undoByProvenance(DAD, ids);

        assertThat(remember("면접 날짜", "메일에서 본 면접은 12월 10일")).isEqualTo(mail);
    }


    @Test
    @DisplayName("출처별로 지운 지식 문서와 개인 작업 지식의 key 로 새로 쓰면 대기를 확정하지 않고 거절한다")
    void refusesSameKeyWhilePending() {
        knowledge.write(DAD, new KnowledgeWriteRequest("job-search", "이직 준비", "메일로 받은 일정",
            null, EXECUTIONS.incrementAndGet(), conversationId, true, marks(Kind.EXTERNAL)));
        taskKnowledge.write(DAD, new KnowledgeWriteRequest("example-com", "예시 사이트", "로그인 뒤 메뉴",
            null, EXECUTIONS.incrementAndGet(), conversationId, true, marks(Kind.EXTERNAL)));
        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);

        assertThat(knowledge.write(DAD, new KnowledgeWriteRequest("job-search", "이직 준비", "새 일정",
            null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of())).outcome()).isEqualTo(Outcome.KEY_FORGOTTEN);
        assertThat(taskKnowledge.write(DAD, new KnowledgeWriteRequest("example-com", "예시 사이트", "새 메뉴",
            null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of())).outcome()).isEqualTo(Outcome.KEY_FORGOTTEN);
        assertThat(ids).allSatisfy(id -> assertThat(status(id)).isEqualTo(MemoryStatus.FORGOTTEN));
    }


    @Test
    @DisplayName("대화에서 일부 지운 지식 문서를 출처별로 지우면 같은 key 쓰기는 거절되고 24시간 안에 되돌릴 수 있다")
    void undoesAfterEarlierPartialForget() {
        Long doc = knowledge.write(DAD, new KnowledgeWriteRequest("job-search", "이직 준비", "메일로 받은 일정과 연봉 조건",
            null, EXECUTIONS.incrementAndGet(), conversationId, true, marks(Kind.EXTERNAL))).memoryId();
        forgetting.forget(DAD, ACCESS, doc, new MemoryRemainder(null, "메일로 받은 일정", null), EXECUTIONS.incrementAndGet(), conversationId, false);
        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);
        assertThat(ids).containsExactly(doc);

        assertThat(knowledge.write(DAD, new KnowledgeWriteRequest("job-search", "이직 준비", "새 일정",
            null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of())).outcome()).isEqualTo(Outcome.KEY_FORGOTTEN);
        assertThat(forgetting.undoByProvenance(DAD, ids)).containsExactly(doc);
        assertThat(status(doc)).isEqualTo(MemoryStatus.ACCEPTED);
    }


    @Test
    @DisplayName("출처 표시가 없는 기억을 대화에서 지웠으면 번호를 직접 넣어도 출처별 되돌리기가 되살리지 않는다")
    void doesNotUndoUnmarkedForget() {
        Long plain = remember("면접 날짜", "면접은 12월 10일");
        forgetting.forget(DAD, MemoryAccess.owner(), plain, null, EXECUTIONS.incrementAndGet(), conversationId, false);
        captures.findAll().forEach(capture -> {
            capture.undo(clock.instant());
            captures.save(capture);
        });

        assertThat(forgetting.undoByProvenance(DAD, List.of(plain))).isEmpty();
        assertThat(status(plain)).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("이 기능 전에 바깥 글 기억을 합친 기억을 출처별로 지우면 합쳐진 옛 기억도 함께 대기가 되고, 되돌리면 옛 기억은 합쳐진 채로 돌아온다")
    void forgetsSupersededChain() {
        Long old = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        Long merged = remember("면접 일정", "메일에서 본 면접은 12월 10일 오후 2시", Kind.EXTERNAL);
        MemorySupersedeRows.supersede(jdbc, old, merged);

        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);

        assertThat(ids).containsExactly(merged);
        assertThat(status(old)).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(forgetting.undoByProvenance(DAD, ids)).containsExactly(merged);
        assertThat(status(merged)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(status(old)).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(memories.findById(old).orElseThrow().supersededByMemoryId()).isEqualTo(merged);
    }


    @Test
    @DisplayName("이 기능 전에 합쳐진 옛 기억과 같은 글을 대기 중에 다시 기억해도 옛 기억을 확정하지 않고, 되돌리면 옛 기억이 돌아온다")
    void rememberOldTextKeepsChainUndoable() {
        Long old = remember("면접 날짜", "메일에서 본 면접은 12월 10일", Kind.EXTERNAL);
        Long merged = remember("면접 일정", "메일에서 본 면접은 12월 10일 오후 2시", Kind.EXTERNAL);
        MemorySupersedeRows.supersede(jdbc, old, merged);
        List<Long> ids = forgetting.forgetByProvenance(DAD, Kind.EXTERNAL);

        Long again = remember("면접 날짜", "메일에서 본 면접은 12월 10일");

        assertThat(again).isNotEqualTo(old);
        assertThat(status(old)).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(forgetting.undoByProvenance(DAD, ids)).containsExactly(merged);
        assertThat(status(old)).isEqualTo(MemoryStatus.ACCEPTED);
    }
}
