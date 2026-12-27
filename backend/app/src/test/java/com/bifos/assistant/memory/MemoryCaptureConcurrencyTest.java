package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;

import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRememberResult;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;

/** 중복 후보 조회와 잠금 사이에 커밋된 사용자 수정을 H2와 MySQL에서 보존한다. */
@BackendIntegrationTest
@MysqlCase(MysqlCase.Reason.ROW_LOCK)
class MemoryCaptureConcurrencyTest {
    private static final CurrentUser USER = new CurrentUser(1L, "memory@example.com", "사용자", 10L, UserRole.ADMIN);
    private static final MemoryAccess CORE = MemoryAccess.of(Set.of("core"));
    private static final String ORIGINAL = "산책은 아침에 한다";
    private static final String CHANGED = "산책은 저녁에 한다";

    @Autowired
    MemoryService service;
    @Autowired
    MemoryCaptureService captureService;
    @Autowired
    MemoryRepository memories;
    @Autowired
    MemoryRevisionRepository revisions;
    @Autowired
    MemoryCaptureRepository captures;
    @Autowired
    AppUserRepository users;


    @BeforeEach
    void setUp() {
        captures.deleteAll();
        revisions.deleteAll();
        memories.deleteAll();
    }


    @Test
    @DisplayName("기존 제안 수락은 동시에 고친 retrieval과 판을 보존하고 그 판으로 되돌린다")
    void preservesConcurrentRetrievalEditWhenAcceptingExistingProposal() throws Exception {
        Memory proposal = service.proposeUser(USER, "산책 시간", ORIGINAL, 901L);

        MemoryRememberResult result = rememberAfterEdit(proposal, ORIGINAL);

        assertThat(result.outcome()).isEqualTo(MemoryRememberOutcome.REMEMBERED);
        assertThat(result.memoryId()).isEqualTo(proposal.id());
        assertThat(memories.count()).isEqualTo(1);
        assertCurrent(proposal.id(), ORIGINAL, MemoryStatus.ACCEPTED, 2);
        assertHistory(proposal.id(), ORIGINAL);
        MemoryCapture capture = captures.findAll().getFirst();
        assertThat(capture.baseRevision()).isEqualTo(2);
        assertThat(capture.previousStatus()).isEqualTo(MemoryStatus.PROPOSED);

        captureService.undo(USER, capture.id());
        assertCurrent(proposal.id(), ORIGINAL, MemoryStatus.PROPOSED, 2);
        assertThat(captures.findById(capture.id()).orElseThrow().undone()).isTrue();
        service.update(USER, proposal.id(), CHANGED, true, 2);
        assertCurrent(proposal.id(), CHANGED, MemoryStatus.PROPOSED, 3);
        assertHistory(proposal.id(), ORIGINAL, ORIGINAL);
    }


    @Test
    @DisplayName("중복 후보의 본문이 바뀌면 원래 제안을 보존하고 새 항목만 되돌린다")
    void preservesOriginalProposalWhenConcurrentEditChangesText() throws Exception {
        Memory proposal = service.proposeUser(USER, "산책 시간", ORIGINAL, 902L);

        MemoryRememberResult result = rememberAfterEdit(proposal, CHANGED);

        assertThat(result.outcome()).isEqualTo(MemoryRememberOutcome.REMEMBERED);
        assertThat(result.memoryId()).isNotEqualTo(proposal.id());
        assertThat(memories.count()).isEqualTo(2);
        assertCurrent(proposal.id(), CHANGED, MemoryStatus.PROPOSED, 2);
        assertHistory(proposal.id(), ORIGINAL);
        MemoryCapture capture = captures.findAll().getFirst();
        assertThat(capture.baseRevision()).isEqualTo(1);
        assertThat(capture.previousStatus()).isNull();

        captureService.undo(USER, capture.id());
        assertThat(memories.findById(result.memoryId())).isEmpty();
        assertCurrent(proposal.id(), CHANGED, MemoryStatus.PROPOSED, 2);
        service.update(USER, proposal.id(), "산책은 점심에 한다", true, 2);
        assertCurrent(proposal.id(), "산책은 점심에 한다", MemoryStatus.PROPOSED, 3);
        assertHistory(proposal.id(), ORIGINAL, CHANGED);
    }


    @Test
    @DisplayName("같은 글을 동시에 두 번 저장하면 한 줄만 남고 늦은 쪽은 그 번호로 이미 저장돼 있다고 답한다")
    void keepsOneRowWhenTheSameTextIsSavedTwiceAtOnce() throws Exception {
        CurrentUser owner = storedUser();
        CountDownLatch bothRead = new CountDownLatch(2);
        Answer<?> repositoryAnswer = mockingDetails(memories).getMockCreationSettings().getDefaultAnswer();
        // 먼저 같은 글을 찾은 쪽이 다른 쪽도 찾을 때까지 기다린다. 주인 줄을 잠그면 다른 쪽이 여기 오지 못해 2초 뒤 이어 간다.
        // 잠그지 않으면 둘 다 없다고 보고 두 줄을 만든다.
        doAnswer(invocation -> {
            Object found = repositoryAnswer.answer(invocation);
            bothRead.countDown();
            bothRead.await(2, TimeUnit.SECONDS);
            return found;
        }).when(memories).findPersonalTopicTexts(anyLong(), argThat(statuses -> statuses != null && statuses.contains(MemoryStatus.ACCEPTED)));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<MemoryRememberResult> first = pool.submit(() -> rememberOriginal(owner, 904L));
            Future<MemoryRememberResult> second = pool.submit(() -> rememberOriginal(owner, 905L));
            List<MemoryRememberResult> results = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));

            assertThat(memories.count()).isEqualTo(1);
            assertThat(results).extracting(MemoryRememberResult::outcome)
                .containsExactlyInAnyOrder(MemoryRememberOutcome.REMEMBERED, MemoryRememberOutcome.ALREADY_KNOWN);
            assertThat(results).extracting(MemoryRememberResult::memoryId).containsOnly(memories.findAll().getFirst().id());
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }
    }


    private MemoryRememberResult rememberOriginal(CurrentUser owner, Long executionId) {
        return captureService.remember(owner, CORE, new MemoryRememberRequest("산책 시간", ORIGINAL, null, null,
            null, executionId, null, false, List.of(), List.of()));
    }


    /** 저장이 잠글 사용자 줄이 실제로 있는 사용자다. */
    private CurrentUser storedUser() {
        String email = "same-text-" + UUID.randomUUID() + "@example.com";
        AppUser saved = users.saveAndFlush(AppUser.of(email, "사용자", 1L, UserRole.MEMBER));
        return new CurrentUser(saved.id(), email, "사용자", 1L, UserRole.MEMBER);
    }


    private MemoryRememberResult rememberAfterEdit(Memory proposal, String editedContent) throws Exception {
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch committed = new CountDownLatch(1);
        Answer<?> repositoryAnswer = mockingDetails(memories).getMockCreationSettings().getDefaultAnswer();
        Answer<Object> pauseAfterRead = invocation -> {
            Object found = repositoryAnswer.answer(invocation);
            read.countDown();
            assertThat(committed.await(20, TimeUnit.SECONDS)).isTrue();
            return found;
        };
        // 같은 글을 찾는 조회는 받아들인 줄, 승인 전 줄 순으로 두 번 부른다. 제안은 둘째 조회가 찾는다.
        doAnswer(pauseAfterRead).when(memories).findPersonalTopicTexts(anyLong(), argThat(statuses -> statuses != null && statuses.contains(MemoryStatus.PROPOSED)));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<MemoryRememberResult> remembering = pool.submit(() -> captureService.remember(
                USER, CORE, new MemoryRememberRequest("산책 시간", ORIGINAL, null, null,
                    null, 903L, null, false, List.of(), List.of())));
            if (!read.await(20, TimeUnit.SECONDS)) {
                remembering.get(1, TimeUnit.SECONDS);
                throw new AssertionError("중복 후보 조회에 도달하지 않았다");
            }
            // 이 서비스 호출이 반환하면 별도 트랜잭션의 수정이 커밋된 상태다.
            service.update(USER, proposal.id(), editedContent, true, 1);
            committed.countDown();
            return remembering.get(20, TimeUnit.SECONDS);
        } finally {
            committed.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }
    }


    private void assertCurrent(Long id, String content, MemoryStatus status, int revision) {
        Memory current = memories.findById(id).orElseThrow();
        assertThat(current.content()).isEqualTo(content);
        assertThat(current.retrieval()).isEqualTo(MemoryRetrieval.ALWAYS);
        assertThat(current.status()).isEqualTo(status);
        assertThat(current.revision()).isEqualTo(revision);
    }


    private void assertHistory(Long id, String... contents) {
        assertThat(service.revisionsOf(USER, id)).extracting(MemoryRevision::content).containsExactly(contents);
        assertThat(revisions.findByIdMemoryIdOrderByIdRevisionAsc(id))
            .extracting(revision -> revision.id().revision())
            .containsExactly(IntStream.rangeClosed(1, contents.length).boxed().toArray(Integer[]::new));
    }
}
