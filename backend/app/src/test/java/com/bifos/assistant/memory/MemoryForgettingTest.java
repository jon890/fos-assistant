package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockingDetails;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryForgetOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import org.mockito.stubbing.Answer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 대화의 기억 지우기가 지우기 대기로 바꾸고, 다음 메시지와 관계없이 24시간 안에만 되돌리며, 확정 때 줄과 이력의 값을 지우는지 확인한다
 * (docs/features/memory/memory-capture-rules/spec.md 의 REQ4).
 */
@BackendIntegrationTest
class MemoryForgettingTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final String AGENT_CODE = "memory-forgetting-test";
    private static final Instant NOW = Instant.parse("2026-12-06T03:00:00Z");
    private static final AtomicLong EXECUTIONS = new AtomicLong(960_000L);

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    MemoryService memoryService;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    MemoryRepository memories;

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

    @Autowired
    JdbcTemplate jdbc;

    private Long conversationId;


    @BeforeEach
    void setUp() {
        captures.deleteAll();
        revisions.deleteAll();
        memories.deleteAll();
        clock.set(NOW);
        Long agentId = agents.findByCode(AGENT_CODE).orElseGet(() -> agents.save(Agent.of(
            AGENT_CODE, "기억 지우기 검사", AGENT_CODE, "http://runtime.test/p/" + AGENT_CODE,
            CostMode.API, CredentialScope.DEDICATED, null))).id();
        conversationId = conversations.save(Conversation.startedBy(DAD.id(), "기억 지우기", agentId, NOW.minusSeconds(600))).id();
    }


    /** 한 번 고친 뒤의 기억을 만든다. 지우기가 지난 버전의 값까지 가리는지 보려고 버전 기록을 하나 둔다. */
    private Memory memory(String content) {
        Memory created = memoryService.create(DAD, MemoryScope.USER, "음식", "처음 적은 글", false);
        return memoryService.update(DAD, created.id(), content, false, 1);
    }


    private MemoryForgetOutcome forget(Long memoryId, String remaining) {
        return forgetting.forget(DAD, MemoryAccess.owner(), memoryId, remaining == null ? null : new MemoryRemainder(null, remaining, null),
            EXECUTIONS.incrementAndGet(), conversationId, false);
    }


    private MemoryCapture captureOf(Long memoryId) {
        return captures.findAll().stream().filter(capture -> capture.memoryId().equals(memoryId)).reduce((a, b) -> b).orElseThrow();
    }


    private List<MemoryRevision> revisionsOf(Long memoryId) {
        return revisions.findByIdMemoryIdOrderByIdRevisionAsc(memoryId);
    }


    private int unerasedRevisions(Long memoryId) {
        Integer count = jdbc.queryForObject("select count(*) from memory_revision where memory_id = ? and erased_at is null", Integer.class, memoryId);
        return count == null ? 0 : count;
    }


    private void userMessage(Instant at) {
        messages.save(ChatMessage.fromUser(conversationId, DAD.id(), "다음 질문", at));
    }


    @Test
    @DisplayName("통째로 지우면 지우기 대기가 되어 볼 수 있는 기억에서 빠지고, 모든 버전에 지운 때가 적힌다")
    void forgetWhole() {
        Memory memory = memory("매운 음식을 못 먹는다");

        assertThat(forget(memory.id(), null)).isEqualTo(MemoryForgetOutcome.FORGOTTEN);

        Memory forgotten = memories.findById(memory.id()).orElseThrow();
        assertThat(forgotten.status()).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(forgotten.revision()).isEqualTo(memory.revision() + 1);
        assertThat(memoryService.readableBy(DAD)).extracting(Memory::id).doesNotContain(memory.id());
        assertThat(memoryService.indexedFor(DAD, MemoryAccess.owner())).extracting(Memory::id).doesNotContain(memory.id());
        assertThatThrownBy(() -> memoryService.update(DAD, memory.id(), "다시 쓴다", false, 1))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND));
        assertThat(unerasedRevisions(memory.id())).isZero();
        MemoryCapture capture = captureOf(memory.id());
        assertThat(capture.kind()).isEqualTo(MemoryCaptureKind.FORGOTTEN);
        assertThat(capture.baseRevision()).isEqualTo(memory.revision());
        assertThat(forgetting.undoable(capture, NOW)).isTrue();
    }


    @Test
    @DisplayName("24시간 안에 되돌리면 쓰는 중으로 돌아오고 지운 때 표시가 모두 비워진다")
    void undoWhole() {
        Memory memory = memory("매운 음식을 못 먹는다");
        forget(memory.id(), null);

        forgetting.undo(DAD, captureOf(memory.id()));

        Memory restored = memories.findById(memory.id()).orElseThrow();
        assertThat(restored.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(restored.content()).isEqualTo("매운 음식을 못 먹는다");
        assertThat(unerasedRevisions(memory.id())).isEqualTo(revisionsOf(memory.id()).size());
        assertThat(memoryService.readableBy(DAD)).extracting(Memory::id).contains(memory.id());
    }


    @Test
    @DisplayName("일부만 지우면 남길 본문으로 고치고 지난 버전에 지운 때를 적으며, 되돌리면 지우기 전 본문으로 돌아온다")
    void forgetPartAndUndo() {
        Memory memory = memory("매운 음식을 못 먹고 해산물을 좋아한다");

        assertThat(forget(memory.id(), "해산물을 좋아한다")).isEqualTo(MemoryForgetOutcome.FORGOTTEN_PART);

        Memory revised = memories.findById(memory.id()).orElseThrow();
        assertThat(revised.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(revised.content()).isEqualTo("해산물을 좋아한다");
        assertThat(unerasedRevisions(memory.id())).isZero();
        assertThat(captureOf(memory.id()).kind()).isEqualTo(MemoryCaptureKind.FORGOTTEN_PART);

        forgetting.undo(DAD, captureOf(memory.id()));

        assertThat(memories.findById(memory.id()).orElseThrow().content()).isEqualTo("매운 음식을 못 먹고 해산물을 좋아한다");
        assertThat(unerasedRevisions(memory.id())).isEqualTo(revisionsOf(memory.id()).size());
    }


    @Test
    @DisplayName("일부 지우기에 남길 제목을 주면 제목도 고치고, 되돌리면 지우기 전 제목으로 돌아온다")
    void forgetPartWithTitle() {
        Memory memory = memory("땅콩 알레르기가 있고 해산물을 좋아한다");

        MemoryForgetOutcome outcome = forgetting.forget(DAD, MemoryAccess.owner(), memory.id(),
            new MemoryRemainder("해산물", "해산물을 좋아한다", null), EXECUTIONS.incrementAndGet(), conversationId, false);

        assertThat(outcome).isEqualTo(MemoryForgetOutcome.FORGOTTEN_PART);
        Memory revised = memories.findById(memory.id()).orElseThrow();
        assertThat(revised.title()).isEqualTo("해산물");
        assertThat(revised.content()).isEqualTo("해산물을 좋아한다");

        forgetting.undo(DAD, captureOf(memory.id()));

        Memory restored = memories.findById(memory.id()).orElseThrow();
        assertThat(restored.title()).isEqualTo("음식");
        assertThat(restored.content()).isEqualTo("땅콩 알레르기가 있고 해산물을 좋아한다");
    }


    @Test
    @DisplayName("대신한 옛 줄이 있는 기억을 일부만 지우면 옛 줄도 대기가 되고, 되돌리면 돌아오며, 확정하면 옛 줄만 지워진다")
    void forgetPartTakesSupersededRows() {
        Memory older = memory("땅콩 알레르기가 있다");
        Memory newer = memory("땅콩 알레르기가 있고 해산물을 좋아한다");
        MemorySupersedeRows.supersede(jdbc, older.id(), newer.id());

        forget(newer.id(), "해산물을 좋아한다");
        assertThat(memories.findById(older.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(memoryService.readableBy(DAD)).extracting(Memory::id).doesNotContain(older.id());

        forgetting.undo(DAD, captureOf(newer.id()));
        assertThat(memories.findById(older.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);

        forget(newer.id(), "해산물을 좋아한다");
        clock.advance(Duration.ofHours(25));
        userMessage(clock.instant());
        forgetting.settleExpired();

        assertThat(memories.findById(older.id())).isEmpty();
        assertThat(revisionsOf(older.id())).allSatisfy(revision -> assertThat(revision.blanked()).isTrue());
        assertThat(memories.findById(newer.id()).orElseThrow().content()).isEqualTo("해산물을 좋아한다");
    }


    @Test
    @DisplayName("같은 대화에 메시지를 여러 번 보내도 24시간 안에는 기억이 계속 숨겨지고 되돌릴 수 있다")
    void undoWholeAfterMessages() {
        Memory memory = memory("매운 음식을 못 먹는다");
        forget(memory.id(), null);
        MemoryCapture capture = captureOf(memory.id());
        for (int i = 0; i < 3; i++) {
            clock.advance(Duration.ofHours(7));
            userMessage(clock.instant());
            forgetting.settleExpired();
        }
        assertThat(memoryService.readableBy(DAD)).extracting(Memory::id).doesNotContain(memory.id());
        assertThat(memoryService.indexedFor(DAD, MemoryAccess.owner())).extracting(Memory::id).doesNotContain(memory.id());
        assertThat(forgetting.undoable(capture, clock.instant())).isTrue();
        assertThat(captureService.undo(DAD, capture.id())).isTrue();
        assertThat(memories.findById(memory.id()).orElseThrow().content()).isEqualTo("매운 음식을 못 먹는다");
    }


    @Test
    @DisplayName("시간 정리를 하루 넘게 놓쳐도 전체와 일부 지우기는 정확히 24시간부터 되돌리지 못하고 다음 정리에서 값이 지워진다")
    void missedSweep() {
        Memory whole = memory("전체 합성 기억");
        Memory part = memory("일부 합성 기억과 남길 글");
        forget(whole.id(), null);
        forget(part.id(), "남길 글");
        MemoryCapture wholeCapture = captureOf(whole.id());
        MemoryCapture partCapture = captureOf(part.id());
        clock.advance(MemoryForgetting.UNDO_WINDOW);
        assertThat(forgetting.undoable(wholeCapture, clock.instant())).isFalse();
        assertThat(forgetting.undoable(partCapture, clock.instant())).isFalse();
        assertThatThrownBy(() -> captureService.undo(DAD, wholeCapture.id())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> captureService.undo(DAD, partCapture.id())).isInstanceOf(ApiException.class);
        assertThat(memoryService.readableBy(DAD)).extracting(Memory::id).doesNotContain(whole.id());
        assertThat(memories.findById(part.id()).orElseThrow().content()).isEqualTo("남길 글");
        assertThat(unerasedRevisions(part.id())).isZero();
        clock.advance(Duration.ofHours(2));
        forgetting.settleExpired();
        assertThat(memories.findById(whole.id())).isEmpty();
        assertThat(memories.findById(part.id()).orElseThrow().content()).isEqualTo("남길 글");
        for (Long id : List.of(whole.id(), part.id())) {
            assertThat(revisionsOf(id)).isNotEmpty().allSatisfy(revision -> {
                assertThat(revision.blanked()).isTrue();
                assertThat(revision.title()).isEmpty();
                assertThat(revision.content()).isEmpty();
                assertThat(revision.summary()).isEmpty();
            });
        }
        assertThatThrownBy(() -> captureService.undo(DAD, wholeCapture.id())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> captureService.undo(DAD, partCapture.id())).isInstanceOf(ApiException.class);
        forgetting.settleExpired();
    }


    @Test
    @DisplayName("이전 후보가 돌아온 뒤 다시 지워진 줄이면 잠금 뒤 새 지우기 시간을 검사해 남긴다")
    void staleSweepCandidate() {
        Memory memory = memory("합성 기억");
        forget(memory.id(), null);
        MemoryCapture previous = captureOf(memory.id());
        clock.advance(Duration.ofHours(23));
        captureService.undo(DAD, previous.id());
        forget(memory.id(), null);
        MemoryCapture latest = captureOf(memory.id());
        clock.advance(Duration.ofHours(1));
        doReturn(List.of(memory.id())).when(memories).findForgottenIdsBefore(any());
        forgetting.settleExpired();
        assertThat(memories.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(forgetting.undoable(latest, clock.instant())).isTrue();
        assertThat(captureService.undo(DAD, latest.id())).isTrue();
    }


    @Test
    @DisplayName("처음 시간 정리가 실패해도 만료는 유지되고 다음 정리가 실제 줄과 지운 이력 값을 지운다")
    void retriesFailedSweep() {
        Memory whole = memory("합성 전체");
        Memory part = memory("합성 일부와 남길 글");
        forget(whole.id(), null);
        forget(part.id(), "남길 글");
        MemoryCapture wholeCapture = captureOf(whole.id());
        MemoryCapture partCapture = captureOf(part.id());
        clock.advance(Duration.ofHours(26));
        AtomicBoolean unavailable = new AtomicBoolean(true);
        Answer<?> repository = mockingDetails(memories).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            if (unavailable.get()) {
                throw new IllegalStateException("합성 잠금 실패");
            }
            return repository.answer(invocation);
        }).when(memories).findByIdForUpdate(any());
        forgetting.settleExpired();
        assertThat(memories.findById(whole.id())).isPresent();
        assertThat(revisionsOf(part.id())).anyMatch(revision -> !revision.blanked());
        assertThat(forgetting.undoable(wholeCapture, clock.instant())).isFalse();
        assertThat(forgetting.undoable(partCapture, clock.instant())).isFalse();
        unavailable.set(false);
        clock.advance(Duration.ofHours(1));
        forgetting.settleExpired();
        assertThat(memories.findById(whole.id())).isEmpty();
        assertThat(memories.findById(part.id()).orElseThrow().content()).isEqualTo("남길 글");
        assertThat(revisionsOf(whole.id())).isNotEmpty().allMatch(MemoryRevision::blanked);
        assertThat(revisionsOf(part.id())).isNotEmpty().allMatch(MemoryRevision::blanked);
    }


    @Test
    @DisplayName("일부 지우기를 확정하면 줄과 지금 본문은 남고 지난 버전의 값만 빈 글이 된다")
    void settlePart() {
        Memory memory = memory("매운 음식을 못 먹고 해산물을 좋아한다");
        forget(memory.id(), "해산물을 좋아한다");

        forgetting.settle(memory.id());

        assertThat(memories.findById(memory.id()).orElseThrow().content()).isEqualTo("해산물을 좋아한다");
        assertThat(revisionsOf(memory.id())).isNotEmpty().allSatisfy(revision -> assertThat(revision.blanked()).isTrue());
        assertThat(unerasedRevisions(memory.id())).isZero();
        assertThatThrownBy(() -> forgetting.undo(DAD, captureOf(memory.id())))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_REVISION_CONFLICT));
    }


    @Test
    @DisplayName("24시간이 지나면 되돌리지 못하고 한 시간마다 도는 확정이 지운다")
    void settleExpiredAfterDay() {
        Memory memory = memory("매운 음식을 못 먹는다");
        forget(memory.id(), null);
        MemoryCapture capture = captureOf(memory.id());

        clock.advance(MemoryForgetting.UNDO_WINDOW);

        assertThat(forgetting.undoable(capture, clock.instant())).isFalse();
        forgetting.settleExpired();
        assertThat(memories.findById(memory.id())).isEmpty();
    }


    @Test
    @DisplayName("다른 대화의 메시지나 되돌리기 시간 안의 시간 정리는 지우기를 확정하지 않는다")
    void notSettledEarly() {
        Memory memory = memory("매운 음식을 못 먹는다");
        forget(memory.id(), null);

        forgetting.settleExpired();

        assertThat(memories.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
    }


    @Test
    @DisplayName("받지 않는 collection 의 기억, 비밀값이 든 남길 본문은 지우지 않는다")
    void refusals() {
        Memory own = memory("매운 음식을 못 먹는다");

        assertThat(forgetting.forget(DAD, MemoryAccess.of(Set.of("other")), own.id(), null, 1L, conversationId, false))
            .isEqualTo(MemoryForgetOutcome.NOT_READABLE);
        assertThat(forget(own.id(), "카드 4111-1111-1111-1111")).isEqualTo(MemoryForgetOutcome.SECRET_REFUSED);
        assertThat(memories.findById(own.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(captures.findAll()).noneMatch(capture -> MemoryCaptureKind.forgetting(capture.kind()));
    }


    @Test
    @DisplayName("지운 기억과 같은 key 로 지식 문서를 다시 쓰면 24시간 안에는 막고 시간이 지나면 확정하고 새로 쓴다")
    void rewriteSameKnowledgeKey() {
        KnowledgeResult first = knowledge.write(DAD, new KnowledgeWriteRequest(
            "food", "음식", "매운 음식을 못 먹는다", null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of()));
        forget(first.memoryId(), null);

        KnowledgeResult blocked = knowledge.write(DAD, new KnowledgeWriteRequest(
            "food", "음식", "해산물을 좋아한다", null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of()));
        assertThat(blocked.outcome()).isEqualTo(KnowledgeResult.Outcome.KEY_FORGOTTEN);
        assertThat(memories.findById(first.memoryId()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
        clock.advance(MemoryForgetting.UNDO_WINDOW);
        KnowledgeResult again = knowledge.write(DAD, new KnowledgeWriteRequest(
            "food", "음식", "해산물을 좋아한다", null, EXECUTIONS.incrementAndGet(), conversationId, false, List.of()));

        assertThat(memories.findById(first.memoryId())).isEmpty();
        assertThat(memories.findById(again.memoryId()).orElseThrow().content()).isEqualTo("해산물을 좋아한다");
        Integer keyed = jdbc.queryForObject(
            "select count(*) from memory_revision where memory_id = ? and document_key is not null", Integer.class, first.memoryId());
        assertThat(keyed).as("통째로 지운 지식 문서의 주제 이름도 이력에서 지운다").isZero();
    }


    @Test
    @DisplayName("일부 지우기를 확정한 뒤 같은 기억을 통째로 지우면, 앞 기록의 확정이 다시 돌아도 뒤 지우기는 되돌릴 수 있다")
    void settledEarlierForgetDoesNotSettleLaterOne() {
        Memory memory = memory("매운 음식을 못 먹고 해산물을 좋아한다");
        forget(memory.id(), "해산물을 좋아한다");
        clock.advance(Duration.ofHours(25));
        userMessage(clock.instant());
        forgetting.settleExpired();
        clock.advance(Duration.ofMinutes(1));

        forget(memory.id(), null);
        MemoryCapture later = captureOf(memory.id());
        forgetting.settleExpired();

        assertThat(memories.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(forgetting.undoable(later, clock.instant())).isTrue();
        forgetting.undo(DAD, later);
        Memory restored = memories.findById(memory.id()).orElseThrow();
        assertThat(restored.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(restored.content()).isEqualTo("해산물을 좋아한다");
        assertThat(revisionsOf(memory.id()))
            .filteredOn(revision -> revision.id().revision() < later.baseRevision())
            .as("앞 지우기가 지운 버전은 빈 채로 남는다")
            .allSatisfy(revision -> assertThat(revision.blanked()).isTrue());
    }


    @Test
    @DisplayName("통째로 지우면 그 기억이 대신한 옛 줄도 함께 대기가 되고, 되돌리면 함께 돌아오며, 확정하면 함께 지워진다")
    void supersededRowsFollow() {
        Memory older = memory("매운 음식을 못 먹는다");
        Memory newer = memory("매운 음식과 해산물을 못 먹는다");
        MemorySupersedeRows.supersede(jdbc, older.id(), newer.id());

        forget(newer.id(), null);
        assertThat(memories.findById(older.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);

        forgetting.undo(DAD, captureOf(newer.id()));
        assertThat(memories.findById(older.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);

        forget(newer.id(), null);
        forgetting.settle(newer.id());
        assertThat(memories.findById(older.id())).isEmpty();
        assertThat(memories.findById(newer.id())).isEmpty();
        assertThat(revisionsOf(older.id())).allSatisfy(revision -> assertThat(revision.blanked()).isTrue());
    }


    @Test
    @DisplayName("여러 번 합쳐 대신한 옛 줄도 모든 단계가 함께 대기가 되고, 되돌리면 함께 돌아오며, 확정하면 함께 지워진다")
    void supersededChainFollows() {
        Memory oldest = memory("매운 음식을 못 먹는다");
        Memory middle = memory("매운 음식과 해산물을 못 먹는다");
        Memory newest = memory("매운 음식과 해산물, 견과류를 못 먹는다");
        MemorySupersedeRows.supersede(jdbc, oldest.id(), middle.id());
        MemorySupersedeRows.supersede(jdbc, middle.id(), newest.id());

        forget(newest.id(), null);
        assertThat(memories.findById(oldest.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
        assertThat(memories.findById(middle.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);

        forgetting.undo(DAD, captureOf(newest.id()));
        assertThat(memories.findById(oldest.id()).orElseThrow().status()).isEqualTo(MemoryStatus.ACCEPTED);

        forget(newest.id(), null);
        forgetting.settle(newest.id());
        assertThat(memories.findById(oldest.id())).isEmpty();
        assertThat(memories.findById(middle.id())).isEmpty();
        assertThat(revisionsOf(oldest.id())).allSatisfy(revision -> assertThat(revision.blanked()).isTrue());
    }


    @Test
    @DisplayName("지운 기억의 앞선 기억했어요 기록은 되돌리지 못한다")
    void earlierCaptureCannotBeUndone() {
        Memory memory = memory("매운 음식을 못 먹는다");
        MemoryCapture created = captures.save(MemoryCapture.of(
            memory.id(), DAD.id(), conversationId, EXECUTIONS.incrementAndGet(), MemoryCaptureKind.CREATED, null, null, false));
        forget(memory.id(), null);

        assertThatThrownBy(() -> captureService.undo(DAD, created.id()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_REVISION_CONFLICT));
        assertThat(memories.findById(memory.id()).orElseThrow().status()).isEqualTo(MemoryStatus.FORGOTTEN);
    }
}
