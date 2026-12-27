package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.EmbeddingText;
import com.bifos.assistant.memory.config.MemoryEmbeddingProperties;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.MemoryVectorCache;
import com.bifos.assistant.memory.application.dto.RelevanceCandidate;
import com.bifos.assistant.memory.application.MemoryTexts;
import com.bifos.assistant.memory.domain.MemoryEmbeddingVector;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryChangeType;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.profilehold.infra.repository.MemoryProfileHoldRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

/** Memory 의 공개 범위, 승인 상태, 쓰기 권한을 확인한다. */
@BackendIntegrationTest
class MemoryServiceTest {

    private static final CurrentUser ADMIN = user(1L, 10L, UserRole.ADMIN);
    private static final CurrentUser MEMBER = user(2L, 10L, UserRole.MEMBER);
    private static final CurrentUser OTHER_GROUP = user(3L, 20L, UserRole.ADMIN);

    /** core collection 만 받고 민감 항목은 받지 않는 에이전트의 실행이다. 표를 넓히기 전의 모든 실행과 같다. */
    private static final MemoryAccess CORE = MemoryAccess.of(Set.of("core"));

    private static final Instant NOW = Instant.parse("2026-10-02T00:00:00Z");

    @Autowired
    MemoryTexts texts;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository repository;

    @Autowired
    MemoryProfileHoldRepository holds;

    @Autowired
    MemoryRevisionRepository revisionRepository;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MemoryEmbeddingProperties embeddingProperties;

    @Autowired
    MemoryVectorCache vectorCache;


    @BeforeEach
    void setUp() {
        repository.deleteAll();
        revisionRepository.deleteAll();
    }


    @Test
    @DisplayName("항목을 지우면 그 벡터도 지우고 다른 항목의 것은 남긴다")
    void deletesEmbeddingWithMemory() {
        Memory deleted = memories.create(ADMIN, MemoryScope.USER, "지울 항목", "내용", false);
        Memory kept = memories.create(ADMIN, MemoryScope.USER, "남길 항목", "내용", false);
        MemoryEmbeddingRows.write(jdbc, kept.id(), "test-model", new byte[32], new float[] {1f});

        RelevanceCandidate candidate = new RelevanceCandidate(deleted.id(), "지울 항목", "내용", MemoryScope.USER, ADMIN.id());
        String text = EmbeddingText.of("지울 항목", "내용", embeddingProperties.maxTextChars());
        MemoryEmbeddingRows.write(jdbc, deleted.id(), embeddingProperties.model(), texts.embeddingFingerprint(MemoryScope.USER, ADMIN.id(), embeddingProperties.model(), text).orElseThrow(), new float[] {1f});
        assertThat(vectorCache.vectorsFor(List.of(candidate))).containsKey(deleted.id());

        memories.delete(ADMIN, deleted.id());

        assertThat(MemoryEmbeddingRows.memoryIds(jdbc)).containsExactly(kept.id());
        assertThat(vectorCache.vectorsFor(List.of(candidate))).as("지운 항목의 벡터는 캐시에서도 빠진다").isEmpty();
        MemoryEmbeddingRows.clearAll(jdbc);
        vectorCache.clear();
    }


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("먼저 읽어 둔 기억을 고쳐 저장해도 그 사이 쓴 벡터와 가림이 남는다")
    void entitySaveKeepsVectorAndHold() {
        Long id = memories.create(ADMIN, MemoryScope.USER, "항목", "내용", false).id();
        byte[] fingerprint = new byte[32];
        fingerprint[31] = 9;
        transactions.executeWithoutResult(status -> {
            Memory loaded = repository.findById(id).orElseThrow();
            CompletableFuture.runAsync(() -> transactions.executeWithoutResult(other -> {
                assertThat(repository.writeVector(id, "test-model", fingerprint, MemoryEmbeddingVector.encode(new float[] {1f, -2f}))).isEqualTo(1);
                assertThat(holds.storeHold(id, "가림")).isEqualTo(1);
            })).join();
            loaded.assignTopicKey("renamed-key");
        });

        assertThat(repository.findById(id).orElseThrow().documentKey()).isEqualTo("renamed-key");
        assertThat(holds.findHold(id)).contains("가림");
        assertThat(repository.findStamps()).singleElement().satisfies(stamp -> {
            assertThat(stamp.memoryId()).isEqualTo(id);
            assertThat(stamp.textFingerprint()).isEqualTo(fingerprint);
        });
        assertThat(repository.findVectors(List.of(id))).singleElement().satisfies(row -> {
            assertThat(row.textFingerprint()).isEqualTo(fingerprint);
            assertThat(row.vector()).containsExactly(1f, -2f);
        });
        assertThat(transactions.<Integer>execute(status -> repository.clearVectors(List.of(id)))).isEqualTo(1);
        assertThat(repository.findStamps()).isEmpty();
    }


    @Test
    @DisplayName("대신한 새 항목을 화면에서 지우면 그 항목이 대신한 옛 항목도 함께 지워지고 다른 항목이 대신한 것은 그대로다")
    void deletingSupersederErasesOlderItem() {
        Memory old = memories.create(ADMIN, MemoryScope.USER, "옛", "내용", false);
        Memory other = memories.create(ADMIN, MemoryScope.USER, "다른 옛", "내용", false);
        Memory fresh = memories.create(ADMIN, MemoryScope.USER, "새", "내용", false);
        Memory another = memories.create(ADMIN, MemoryScope.USER, "다른 새", "내용", false);
        MemorySupersedeRows.supersede(jdbc, old.id(), fresh.id());
        MemorySupersedeRows.supersede(jdbc, other.id(), another.id());

        memories.delete(ADMIN, fresh.id());

        assertThat(repository.findById(old.id())).as("합친 옛 내용이 다시 쓰이지 않는다").isEmpty();
        assertThat(MemorySupersedeRows.supersededBy(jdbc, other.id())).isEqualTo(another.id());
        assertThat(memories.indexedFor(ADMIN, CORE)).extracting(Memory::id).containsExactly(another.id());
    }


    @Test
    @DisplayName("대체된 항목은 주입과 본문 읽기에서 빠져도 사람이 보는 목록에는 남는다")
    void keepsSupersededItemInListButNotInInjection() {
        Memory old = memories.create(ADMIN, MemoryScope.USER, "옛", "내용", false);
        Memory fresh = memories.create(ADMIN, MemoryScope.USER, "새", "내용", false);
        MemorySupersedeRows.supersede(jdbc, old.id(), fresh.id());

        assertThat(memories.readableBy(ADMIN)).extracting(Memory::id).containsExactly(old.id(), fresh.id());
        assertThat(memories.indexedFor(ADMIN, CORE)).extracting(Memory::id).containsExactly(fresh.id());
        assertNotFound(() -> memories.bodyFor(ADMIN, CORE, old.id()));
    }


    @Test
    @DisplayName("개인 항목은 주인만 보고 그룹 항목은 같은 그룹이 본다")
    void personalItemsOnlyOwnerSeesAndGroupItemsSameGroupSees() {
        Memory personal = memories.create(ADMIN, MemoryScope.USER, "개인", "내용", false);
        Memory group = memories.create(ADMIN, MemoryScope.GROUP, "그룹", "내용", false);

        assertThat(personal.groupId()).isNull();
        assertThat(memories.readableBy(ADMIN)).extracting(Memory::id).contains(personal.id(), group.id());
        assertThat(memories.readableBy(MEMBER)).extracting(Memory::id).containsExactly(group.id());
        assertThat(memories.readableBy(OTHER_GROUP)).isEmpty();
    }


    @Test
    @DisplayName("남의 개인 항목은 목록과 주입과 본문에서 모두 없다")
    void othersPersonalItemsAreAbsentFromListInjectionAndBody() {
        Memory personal = memories.create(ADMIN, MemoryScope.USER, "개인", "내용", true);

        assertThat(memories.readableBy(MEMBER)).isEmpty();
        assertThat(memories.alwaysInjectedFor(MEMBER, CORE)).isEmpty();
        assertThat(memories.indexedFor(MEMBER, CORE)).isEmpty();
        assertNotFound(() -> memories.bodyFor(MEMBER, CORE, personal.id()));
    }


    @Test
    @DisplayName("제안은 승인 전까지 주입과 본문에서 제외되고 승인 뒤 주입 층이 정해진다")
    void proposalIsExcludedUntilApprovedThenGetsInjectionLayer() {
        Memory proposed = memories.proposeUser(ADMIN, "제안", "내용", 99L);

        assertThat(proposed.scope()).isEqualTo(MemoryScope.USER);
        assertThat(proposed.groupId()).isNull();
        assertThat(proposed.status()).isEqualTo(MemoryStatus.PROPOSED);
        assertThat(memories.alwaysInjectedFor(ADMIN, CORE)).isEmpty();
        assertThat(memories.indexedFor(ADMIN, CORE)).isEmpty();
        assertNotFound(() -> memories.bodyFor(ADMIN, CORE, proposed.id()));

        memories.update(ADMIN, proposed.id(), "내용", true, 1);
        memories.accept(ADMIN, proposed.id());
        assertThat(memories.alwaysInjectedFor(ADMIN, CORE))
            .extracting(Memory::id)
            .contains(proposed.id());
        assertThat(memories.indexedFor(ADMIN, CORE)).isEmpty();

        memories.update(ADMIN, proposed.id(), "내용", false, repository.findById(proposed.id()).orElseThrow().revision());
        assertThat(memories.indexedFor(ADMIN, CORE)).extracting(Memory::id).contains(proposed.id());
        assertThat(memories.bodyFor(ADMIN, CORE, proposed.id()).content()).isEqualTo("내용");
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("저장소도 동시에 들어온 중복 공용 제안을 막는다")
    void repositoryAlsoBlocksConcurrentDuplicateProposals() {
        String key = "a".repeat(64);
        TaskProposal proposal = TaskProposal.of(TaskProposal.Kind.FIX, "example.com", null, "제안", false);
        repository.saveAndFlush(Memory.proposedForService(proposal, "내용", key, NOW));

        assertThatThrownBy(() -> repository.saveAndFlush(Memory.proposedForService(proposal, "내용", key, NOW)))
            .isInstanceOf(DataIntegrityViolationException.class);
    }


    @Test
    @DisplayName("고치면 고치기 전의 값이 판으로 남고 지금 값의 판 번호가 하나 오른다")
    void updatingKeepsThePreviousValueAsARevision() {
        Memory memory = memories.create(ADMIN, MemoryScope.USER, "제목", "처음 내용", false);
        assertThat(memory.revision()).isOne();

        memories.update(ADMIN, memory.id(), "둘째 내용", true, 1);
        Memory current = memories.update(ADMIN, memory.id(), "셋째 내용", false, 2);

        assertThat(current.revision()).isEqualTo(3);
        assertThat(current.content()).isEqualTo("셋째 내용");
        List<MemoryRevision> history = memories.revisionsOf(ADMIN, memory.id());
        assertThat(history).extracting(revision -> revision.id().revision()).containsExactly(1, 2);
        assertThat(history).extracting(MemoryRevision::content).containsExactly("처음 내용", "둘째 내용");
        assertThat(history)
            .extracting(MemoryRevision::retrieval)
            .containsExactly(MemoryRetrieval.SEARCH, MemoryRetrieval.ALWAYS);
        assertThat(history).allSatisfy(revision -> {
            assertThat(revision.changeType()).isEqualTo(MemoryChangeType.UPDATED);
            assertThat(revision.changedByUserId()).isEqualTo(ADMIN.id());
        });
    }


    @Test
    @DisplayName("지워도 판이 남고 마지막 값이 지운 판으로 더해진다")
    void deletingKeepsHistoryAndAddsATombstone() {
        Memory memory = memories.create(ADMIN, MemoryScope.GROUP, "제목", "처음 내용", false);
        memories.update(ADMIN, memory.id(), "고친 내용", false, 1);

        memories.delete(ADMIN, memory.id());

        assertThat(repository.findById(memory.id())).isEmpty();
        List<MemoryRevision> history = memories.revisionsOf(ADMIN, memory.id());
        assertThat(history)
            .extracting(MemoryRevision::changeType)
            .containsExactly(MemoryChangeType.UPDATED, MemoryChangeType.DELETED);
        assertThat(history).extracting(MemoryRevision::content).containsExactly("처음 내용", "고친 내용");
        assertThat(history.getLast().id().revision()).isEqualTo(2);
        assertThat(history.getLast().status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(history.getLast().entryType()).isEqualTo(MemoryEntryType.MEMORY);
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("수정이 커밋되는 사이에 들어온 승인은 그 수정의 본문과 판 번호를 되돌리지 않는다")
    void acceptingWhileAnUpdateCommitsDoesNotRevertTheUpdate() throws Exception {
        Memory proposed = memories.proposeUser(ADMIN, "제안", "처음 내용", 99L);
        CountDownLatch locked = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> accepting = pool.submit(() -> {
                locked.await();
                // 수정 트랜잭션이 줄을 잠근 동안 들어온다. 잠그지 않고 읽으면 처음 내용을 읽어 통째로 저장한다.
                return memories.accept(ADMIN, proposed.id());
            });
            transactions.executeWithoutResult(status -> {
                Memory held = repository.findByIdForUpdate(proposed.id()).orElseThrow();
                revisionRepository.save(MemoryRevision.of(held, MemoryChangeType.UPDATED, ADMIN.id(), null, NOW));
                held.revise(held.title(), "고친 내용", held.summary(), null, MemoryRetrieval.SEARCH, null, NOW);
                locked.countDown();
                // 승인 쪽이 읽기에 닿을 틈을 준다. 잠금이 있으면 이 커밋 뒤에야 읽는다.
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(500));
            });
            accepting.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        Memory current = repository.findById(proposed.id()).orElseThrow();
        assertThat(current.status()).isEqualTo(MemoryStatus.ACCEPTED);
        assertThat(current.content()).isEqualTo("고친 내용");
        assertThat(current.revision()).isEqualTo(2);
        assertThat(memories.revisionsOf(ADMIN, proposed.id()))
            .singleElement()
            .satisfies(revision -> assertThat(revision.content()).isEqualTo("처음 내용"));
    }


    @Test
    @DisplayName("같은 번호의 판을 다시 넣으면 덮어쓰지 않고 실패한다")
    void savingARevisionWithAnExistingNumberFailsInsteadOfOverwriting() {
        Memory memory = memories.create(ADMIN, MemoryScope.USER, "제목", "처음 내용", false);
        revisionRepository.saveAndFlush(MemoryRevision.of(memory, MemoryChangeType.UPDATED, ADMIN.id(), null, NOW));

        assertThatThrownBy(() -> revisionRepository.saveAndFlush(
            MemoryRevision.of(memory, MemoryChangeType.DELETED, ADMIN.id(), null, NOW)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(memories.revisionsOf(ADMIN, memory.id()))
            .singleElement()
            .satisfies(revision -> assertThat(revision.changeType()).isEqualTo(MemoryChangeType.UPDATED));
    }


    @Test
    @DisplayName("승인 전인 제안을 지우면 제안이었다는 것이 판에 남는다")
    void deletingAProposalKeepsItsStatusInTheTombstone() {
        Memory proposed = memories.proposeUser(ADMIN, "제안", "내용", 99L);

        memories.delete(ADMIN, proposed.id());

        assertThat(memories.revisionsOf(ADMIN, proposed.id())).singleElement().satisfies(revision -> {
            assertThat(revision.changeType()).isEqualTo(MemoryChangeType.DELETED);
            assertThat(revision.status()).isEqualTo(MemoryStatus.PROPOSED);
        });
    }


    @Test
    @DisplayName("그룹이 없는 사용자는 그룹이 비어 있는 그룹 항목을 보지 못한다")
    void usersWithoutAGroupDoNotMatchGroupItemsWithoutAGroup() {
        Memory orphan = repository.save(Memory.accepted(
            MemoryScope.GROUP,
            null,
            null,
            "주인 없는 그룹 항목",
            "내용",
            MemoryPlacement.core(MemoryRetrieval.SEARCH),
            1L,
            NOW));
        CurrentUser noGroup = user(9L, null, UserRole.ADMIN);

        assertThat(memories.readableBy(noGroup)).isEmpty();
        assertNotFound(() -> memories.bodyFor(noGroup, CORE, orphan.id()));
        assertNotFound(() -> memories.update(noGroup, orphan.id(), "고침", false, 1));
        assertNotFound(() -> memories.delete(noGroup, orphan.id()));
    }


    @Test
    @DisplayName("남의 개인 항목의 판과 다른 그룹 항목의 판은 없는 항목과 같게 비어 있다")
    void revisionsOfOthersItemsLookLikeMissingItems() {
        Memory personal = memories.create(ADMIN, MemoryScope.USER, "개인", "처음", false);
        Memory group = memories.create(ADMIN, MemoryScope.GROUP, "그룹", "처음", false);
        memories.update(ADMIN, personal.id(), "고침", false, 1);
        memories.delete(ADMIN, group.id());

        assertThat(memories.revisionsOf(MEMBER, personal.id())).isEmpty();
        assertThat(memories.revisionsOf(OTHER_GROUP, group.id())).isEmpty();
        assertThat(memories.revisionsOf(MEMBER, group.id())).hasSize(1);
        assertThat(memories.revisionsOf(ADMIN, 999_999L)).isEmpty();
    }


    @Test
    @DisplayName("그 실행이 받지 않는 collection 의 항목은 주입과 색인에 없고 본문은 없는 항목과 같다")
    void itemsOutsideReceivedCollectionsAreAbsentEverywhere() {
        Memory core = memories.create(ADMIN, MemoryScope.USER, "기본", "기본 본문", false);
        Memory career = memories.create(
            ADMIN, MemoryScope.USER, "커리어", "커리어 본문", "career", MemoryRetrieval.SEARCH);
        Memory careerAlways = memories.create(
            ADMIN, MemoryScope.USER, "커리어 항상", "항상 본문", "career", MemoryRetrieval.ALWAYS);
        MemoryAccess careerAgent = MemoryAccess.of(Set.of("core", "career"));

        assertThat(memories.indexedFor(ADMIN, CORE)).extracting(Memory::id).containsExactly(core.id());
        assertThat(memories.alwaysInjectedFor(ADMIN, CORE)).isEmpty();
        assertNotFound(() -> memories.bodyFor(ADMIN, CORE, career.id()));

        assertThat(memories.indexedFor(ADMIN, careerAgent))
            .extracting(Memory::id)
            .containsExactly(core.id(), career.id());
        assertThat(memories.alwaysInjectedFor(ADMIN, careerAgent))
            .extracting(Memory::id)
            .containsExactly(careerAlways.id());
        assertThat(memories.bodyFor(ADMIN, careerAgent, career.id()).content()).isEqualTo("커리어 본문");
    }


    @Test
    @DisplayName("아무 collection 도 받지 않는 실행은 본인 항목도 받지 못한다")
    void runsWithoutAnyCollectionReceiveNothing() {
        Memory indexed = memories.create(ADMIN, MemoryScope.USER, "색인", "본문", false);
        memories.create(ADMIN, MemoryScope.USER, "항상", "본문", true);

        assertThat(memories.alwaysInjectedFor(ADMIN, MemoryAccess.none())).isEmpty();
        assertThat(memories.indexedFor(ADMIN, MemoryAccess.none())).isEmpty();
        assertNotFound(() -> memories.bodyFor(ADMIN, MemoryAccess.none(), indexed.id()));
    }


    @Test
    @DisplayName("보관한 항목은 색인에 없고 본문도 읽지 못하며 옛 화면의 수정이 보관을 풀지 않는다")
    void archivedItemsStayOutOfTheIndex() {
        Memory memory = memories.create(ADMIN, MemoryScope.USER, "옛 사실", "본문", false);
        memories.update(ADMIN, memory.id(), "본문", MemoryRetrieval.ARCHIVE);

        assertThat(memories.indexedFor(ADMIN, CORE)).isEmpty();
        assertThat(memories.alwaysInjectedFor(ADMIN, CORE)).isEmpty();
        assertNotFound(() -> memories.bodyFor(ADMIN, CORE, memory.id()));
        assertThat(memories.readableBy(ADMIN)).extracting(Memory::id).containsExactly(memory.id());

        Memory edited = memories.update(ADMIN, memory.id(), "고친 본문", false, 2);
        assertThat(edited.retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(edited.alwaysInject()).isFalse();
    }


    @Test
    @DisplayName("사람이 화면에서 본문을 고치면 출처 표시가 사라지고 항상 넣기만 바꾸면 남는다")
    void screenEditClearsProvenanceOnlyWhenTextChanges() {
        Memory memory = memories.create(ADMIN, MemoryScope.USER, "면접", "면접은 12월 10일", false);
        Mark external = new Mark(Kind.EXTERNAL, 7L, 1L, NOW);
        repository.save(repository.findById(memory.id()).orElseThrow().provenance(new MemoryProvenance(List.of(external))));

        memories.update(ADMIN, memory.id(), "면접은 12월 10일", true, 1);
        assertThat(repository.findById(memory.id()).orElseThrow().provenance().marks()).containsExactly(external);

        memories.update(ADMIN, memory.id(), "면접은 12월 11일", true, 2);
        assertThat(repository.findById(memory.id()).orElseThrow().provenance().isEmpty()).isTrue();
    }


    @Test
    @DisplayName("옛 칸 always inject 는 꺼내는 방식과 늘 같은 뜻으로 적힌다")
    void alwaysInjectColumnFollowsRetrieval() {
        Memory memory = memories.create(ADMIN, MemoryScope.USER, "제목", "내용", true);
        assertThat(memory.retrieval()).isEqualTo(MemoryRetrieval.ALWAYS);
        assertThat(memory.alwaysInject()).isTrue();
        assertThat(memory.collection()).isEqualTo("core");

        Memory changed = memories.update(ADMIN, memory.id(), "내용", false, 1);
        assertThat(changed.retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(changed.alwaysInject()).isFalse();
    }


    @Test
    @DisplayName("요약 칸이 없는 화면은 짧은 개인 사실을 만들 때 본문을 요약으로 두고, 본문을 고치면 비서가 쓴 요약도 새 본문으로 덮거나 200자를 넘으면 비운다")
    void screenUpdateKeepsSummaryInStep() {
        Memory followed = memories.create(ADMIN, MemoryScope.USER, "따라갈 사실", "옛 본문", false);
        MemorySummaryRows.summarizeAsContent(texts, jdbc, followed);
        Memory cleared = memories.create(ADMIN, MemoryScope.USER, "비울 사실", "옛 본문 둘", false);
        MemorySummaryRows.summarizeAsContent(texts, jdbc, cleared);
        Memory custom = memories.create(ADMIN, MemoryScope.USER, "따로 쓴 사실", "옛 본문 셋", false);
        MemorySummaryRows.summarize(texts, jdbc, custom, "따로 쓴 요약");

        memories.update(ADMIN, followed.id(), "새 본문", false, 1);
        memories.update(ADMIN, cleared.id(), "가".repeat(201), false, 1);
        memories.update(ADMIN, custom.id(), "새 본문 셋", false, 1);

        assertThat(repository.findById(followed.id()).orElseThrow().summary()).isEqualTo("새 본문");
        assertThat(repository.findById(cleared.id()).orElseThrow().summary()).isEmpty();
        assertThat(repository.findById(custom.id()).orElseThrow().summary()).isEqualTo("새 본문 셋");
        Memory created = memories.create(ADMIN, MemoryScope.USER, "새로 만든 사실", "새로 만든 본문", false);
        assertThat(repository.findById(created.id()).orElseThrow().summary()).isEqualTo("새로 만든 본문");
        Memory longCreated = memories.create(ADMIN, MemoryScope.USER, "긴 사실", "가".repeat(201), false);
        assertThat(repository.findById(longCreated.id()).orElseThrow().summary()).isEmpty();
        Memory groupCreated = memories.create(ADMIN, MemoryScope.GROUP, "그룹 사실", "그룹 본문", false);
        assertThat(repository.findById(groupCreated.id()).orElseThrow().summary()).isEmpty();
    }


    private static CurrentUser user(Long id, Long groupId, UserRole role) {
        return new CurrentUser(id, "user" + id + "@example.com", "user" + id, groupId, role);
    }


    private static void assertNotFound(ThrowingAction action) {
        assertThatThrownBy(action::run)
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND));
    }


    @FunctionalInterface
    private interface ThrowingAction {
        void run();
    }
}
