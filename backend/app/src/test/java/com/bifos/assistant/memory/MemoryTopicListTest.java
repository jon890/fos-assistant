package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.MemoryForgetting;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemorySources;
import com.bifos.assistant.memory.application.dto.KnowledgeArchiveRequest;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemoryRememberRequest;
import com.bifos.assistant.memory.application.dto.MemoryRemainder;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.presentation.MemoryController;
import com.bifos.assistant.shared.contract.memory.MemoryEntryTypeView;
import com.bifos.assistant.shared.contract.memory.MemoryListKind;
import com.bifos.assistant.shared.contract.memory.MemoryListState;
import com.bifos.assistant.shared.contract.memory.MemoryView;
import com.bifos.assistant.shared.contract.memory.RevisionView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 기억 화면의 한 목록 칸, 이력, 모든 개인 맥락 주제 문서의 보관과 되살리기를 확인한다(docs/features/memory/memory-capture-rules/spec.md 의 REQ7, REQ9).
 */
@BackendIntegrationTest
class MemoryTopicListTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser KID = new CurrentUser(2L, "kid@example.com", "kid", 1L, UserRole.MEMBER);
    private static final MemoryAccess ACCESS = MemoryAccess.of(Set.of("core", MemoryCollection.KNOWLEDGE.key()));
    private static final AtomicLong EXECUTIONS = new AtomicLong(980_000L);

    @Autowired
    MemoryExecutionReads executionReads;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryMerges merges;

    @Autowired
    MemoryCaptureService captureService;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    MemoryArchiving archiving;

    @Autowired
    MemoryForgetting forgetting;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    MemorySources sources;

    @Autowired
    MemoryProvenanceLinks provenanceLinks;

    @Autowired
    MemoryRepository repository;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    MemoryCaptureRepository captures;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private MemoryController controller;


    @BeforeEach
    void setUp() {
        captures.deleteAll();
        revisions.deleteAll();
        repository.deleteAll();
        controller = new MemoryController(memories, assembler, sources, currentUser, knowledge, provenanceLinks, archiving, forgetting, merges, executionReads);
        when(currentUser.require()).thenReturn(DAD);
    }


    private Long remember(String title, String content, String summary) {
        return captureService.remember(DAD, ACCESS, new MemoryRememberRequest(
            title, content, summary, null, null, EXECUTIONS.incrementAndGet(), 77L, false, List.of(), List.of())).memoryId();
    }


    private MemoryView viewOf(Long id) {
        return controller.readable().stream().filter(view -> view.id().equals(id)).findFirst().orElseThrow();
    }


    @Test
    @DisplayName("한 목록이 기억, 지식 문서, 그룹 기억, 사람의 문서, 항상 싣는 항목을 종류, 항목 종류, 상태, key, 요약과 함께 내고 사람의 개인 문서도 주제 문서다")
    void listsAllKindsInOneList() {
        Long fact = remember("음식", "매운 음식을 못 먹는다", "매운 것 못 먹음");
        Long plan = knowledge.write(DAD, new KnowledgeWriteRequest("moving", "이사 준비", "다음 달 15일까지 이사", null,
            EXECUTIONS.incrementAndGet(), 77L, false, List.of(), "1월 15일 이사")).memoryId();
        Long group = memories.create(DAD, MemoryScope.GROUP, "가족 규칙", "저녁은 7시", false).id();
        Long always = memories.create(DAD, MemoryScope.USER, "말투", "존댓말로 답한다", true).id();
        Long document = memories.createDocument(DAD, "identity", "resume", "이력서", "지원서 공통 프로필").id();

        assertThat(List.of(fact, plan, group, always, document))
            .extracting(id -> viewOf(id).kind())
            .containsExactly(MemoryListKind.TOPIC, MemoryListKind.TOPIC, MemoryListKind.GROUP, MemoryListKind.ALWAYS, MemoryListKind.TOPIC);
        assertThat(List.of(fact, plan, group, always, document))
            .extracting(id -> viewOf(id).entryType())
            .containsExactly(MemoryEntryTypeView.MEMORY, MemoryEntryTypeView.DOCUMENT, MemoryEntryTypeView.MEMORY, MemoryEntryTypeView.MEMORY,
                MemoryEntryTypeView.DOCUMENT);
        MemoryView factView = viewOf(fact);
        assertThat(factView.state()).isEqualTo(MemoryListState.ACTIVE);
        assertThat(factView.key()).isEqualTo("memory-" + fact);
        assertThat(factView.summary()).isEqualTo("매운 것 못 먹음");
        assertThat(factView.merge()).isNull();
        assertThat(viewOf(plan)).extracting(MemoryView::key, MemoryView::summary, MemoryView::collection)
            .containsExactly("moving", "1월 15일 이사", "knowledge");
    }


    @Test
    @DisplayName("이력은 버전마다 값과 까닭을 내고, 대화에서 일부 지운 뒤에는 지운 버전을 값 없이 낸다")
    void revisionsHideErasedValues() {
        Long fact = remember("음식", "매운 음식과 새우를 못 먹는다", "매운 것, 새우 못 먹음");
        captureService.remember(DAD, ACCESS, new MemoryRememberRequest("음식", "매운 음식과 새우와 땅콩을 못 먹는다", null, null, fact,
            EXECUTIONS.incrementAndGet(), 77L, false, List.of(), List.of()));
        assertThat(controller.revisions(fact)).singleElement()
            .satisfies(revision -> assertThat(revision.content()).isEqualTo("매운 음식과 새우를 못 먹는다"));

        forgetting.forget(DAD, ACCESS, fact, new MemoryRemainder(null, "매운 음식을 못 먹는다", "매운 것 못 먹음"),
            EXECUTIONS.incrementAndGet(), 77L, false);

        List<RevisionView> history = controller.revisions(fact);
        assertThat(history).hasSize(2).allSatisfy(revision -> {
            assertThat(revision.erased()).isTrue();
            assertThat(revision.title()).isNull();
            assertThat(revision.content()).isNull();
            assertThat(revision.erasedAt()).isNotNull();
        });
    }


    @Test
    @DisplayName("남의 기억 이력은 비어 있다")
    void revisionsOfOthersAreEmpty() {
        Long fact = remember("음식", "매운 음식을 못 먹는다", null);
        captureService.remember(DAD, ACCESS, new MemoryRememberRequest("음식", "매운 음식과 땅콩을 못 먹는다", null, null, fact,
            EXECUTIONS.incrementAndGet(), 77L, false, List.of(), List.of()));
        when(currentUser.require()).thenReturn(KID);

        assertThat(controller.revisions(fact)).isEmpty();
    }


    @Test
    @DisplayName("기억을 보관하면 조립에서 빠지고, 되살리면 요약과 함께 요약 구역에 다시 들며 목록 상태가 바뀐다")
    void archiveAndRestoreMemory() {
        Long fact = remember("운동", "저녁마다 걷는다", "저녁 걷기");

        MemoryView archived = controller.archive(fact);

        assertThat(archived.state()).isEqualTo(MemoryListState.ARCHIVED);
        assertThat(archived.summary()).isEqualTo("저녁 걷기");
        assertThat(Objects.toString(assembler.assembleForOwner(DAD).instructions(), "")).doesNotContain("저녁 걷기");

        MemoryView restored = controller.restore(fact);

        assertThat(restored.state()).isEqualTo(MemoryListState.ACTIVE);
        assertThat(repository.findById(fact).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(assembler.assembleForOwner(DAD).instructions()).contains("- [" + fact + "] (core) 운동: 저녁 걷기");
    }


    @Test
    @DisplayName("항상 싣던 기억은 되살리면 다시 항상 싣는다")
    void restoreReturnsToAlways() {
        Long always = memories.create(DAD, MemoryScope.USER, "말투", "존댓말로 답한다", true).id();

        controller.archive(always);
        controller.restore(always);

        assertThat(repository.findById(always).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ALWAYS);
    }


    @Test
    @DisplayName("지식 문서를 보관해도 요약을 비우지 않는다")
    void archiveKeepsDocumentSummary() {
        Long plan = knowledge.write(DAD, new KnowledgeWriteRequest("moving", "이사 준비", "다음 달 15일까지 이사", null,
            EXECUTIONS.incrementAndGet(), 77L, false, List.of(), "1월 15일 이사")).memoryId();

        controller.archive(plan);
        MemoryView restored = controller.restore(plan);

        assertThat(restored.summary()).isEqualTo("1월 15일 이사");
    }


    @Test
    @DisplayName("그룹 기억과 남의 기억은 보관하지 못한다")
    void rejectsGroupAndOthers() {
        Long group = memories.create(DAD, MemoryScope.GROUP, "가족 규칙", "저녁은 7시", false).id();
        Long fact = remember("음식", "매운 음식을 못 먹는다", null);

        assertThatThrownBy(() -> controller.archive(group)).isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND);
        when(currentUser.require()).thenReturn(KID);
        assertThatThrownBy(() -> controller.archive(fact)).isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code()).isEqualTo(ErrorCode.MEMORY_NOT_FOUND);
    }


    @Test
    @DisplayName("knowledge_archive 가 기억도 보관하고, 답 아래 보관 기록을 되돌리면 다시 쓰는 중이 된다")
    void knowledgeArchiveTakesMemories() {
        Long fact = remember("지원 회사", "세 곳에 지원했다", "세 곳 지원");

        assertThat(knowledge.archive(DAD, ACCESS, new KnowledgeArchiveRequest(fact, EXECUTIONS.incrementAndGet(), 77L, false)).outcome())
            .isEqualTo(Outcome.ARCHIVED);
        assertThat(repository.findById(fact).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);

        Long captureId = captures.findFirstByMemoryIdAndKindOrderByIdDesc(fact, MemoryCaptureKind.ARCHIVED).orElseThrow().id();
        captureService.undo(DAD, captureId);

        assertThat(repository.findById(fact).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
        assertThat(knowledge.archive(DAD, MemoryAccess.of(Set.of(MemoryCollection.KNOWLEDGE.key())),
            new KnowledgeArchiveRequest(fact, EXECUTIONS.incrementAndGet(), 77L, false)).outcome())
                .as("그 실행이 받지 않는 collection 의 기억은 보관하지 못한다")
                .isEqualTo(Outcome.TARGET_NOT_FOUND);
    }
}
