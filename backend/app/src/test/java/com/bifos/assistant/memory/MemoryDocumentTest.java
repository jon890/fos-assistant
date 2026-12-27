package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemorySources;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.memory.presentation.MemoryController;
import com.bifos.assistant.memory.presentation.MemoryDocumentController;
import com.bifos.assistant.memory.presentation.MemoryDtos.CreateDocumentRequest;
import com.bifos.assistant.shared.contract.memory.DocumentSummaryView;
import com.bifos.assistant.shared.contract.memory.DocumentView;
import com.bifos.assistant.memory.presentation.MemoryDtos.PlaceDocumentRequest;
import com.bifos.assistant.shared.contract.memory.MemoryEntryTypeView;
import com.bifos.assistant.shared.contract.memory.MemoryListKind;
import com.bifos.assistant.shared.contract.memory.ProvenanceKind;
import com.bifos.assistant.shared.contract.memory.ProvenanceView;
import com.bifos.assistant.memory.presentation.MemoryDtos.UpdateDocumentRequest;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.sql.Date;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 사용자가 문서를 쓰고 고치는 API 와 문서를 기존 Memory 경로에서 떼어 두는 것을 확인한다. */
@BackendIntegrationTest
class MemoryDocumentTest {

    private static final CurrentUser DAD = new CurrentUser(1L, "dad@example.com", "dad", 1L, UserRole.ADMIN);
    private static final CurrentUser KID = new CurrentUser(2L, "kid@example.com", "kid", 1L, UserRole.MEMBER);
    private static final String MARK = "평문-표식-7391";
    private static final String NAME = "application-profile";

    @Autowired
    MemoryExecutionReads executionReads;

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryMerges merges;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    MemoryRepository repository;

    @Autowired
    MemoryRevisionRepository revisionRepository;

    @Autowired
    ContextAssembler context;

    @Autowired
    MemorySources sources;

    @Autowired
    MemoryProvenanceLinks provenanceLinks;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ConversationRepository conversations;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private MemoryDocumentController controller;


    @BeforeEach
    void setUp() {
        revisionRepository.deleteAll();
        repository.deleteAll();
        controller = new MemoryDocumentController(memories, currentUser, knowledge, provenanceLinks);
        as(DAD);
    }


    private void as(CurrentUser user) {
        when(currentUser.require()).thenReturn(user);
    }


    private DocumentView createDocument() {
        return controller.create(new CreateDocumentRequest("identity", NAME, "지원서 공통 프로필", MARK));
    }


    private Map<String, Object> row(Long id) {
        return jdbc.queryForMap("SELECT * FROM memory WHERE id = ?", id);
    }


    private static void assertCode(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run)
            .isInstanceOfSatisfying(
                ApiException.class, e -> assertThat(e.code()).isEqualTo(code));
    }


    @Test
    @DisplayName("이관한 문서는 읽고 고쳐도 기존 출처가 남고 다른 사용자에게 보이지 않는다")
    void preservesMigratedDocumentProvenance() {
        Long id = controller
            .create(new CreateDocumentRequest("core", "legacy-document", "이관 문서", "기존 본문"))
            .id();
        jdbc.update(
            "UPDATE memory SET source_type = ?, source_ref = ?, source_date = ? WHERE id = ?",
            "brain",
            "legacy/example.md",
            Date.valueOf("2026-01-02"),
            id);

        assertThat(controller.get(id).content()).isEqualTo("기존 본문");
        assertThat(controller.list()).extracting(DocumentSummaryView::id).contains(id);
        controller.update(id, new UpdateDocumentRequest("고친 본문", 1));
        assertThat(controller.get(id).content()).isEqualTo("고친 본문");
        Map<String, Object> stored = row(id);
        assertThat(stored.get("SOURCE_TYPE")).isEqualTo("brain");
        assertThat(stored.get("SOURCE_REF")).isEqualTo("legacy/example.md");
        assertThat(stored.get("SOURCE_DATE")).isEqualTo(Date.valueOf("2026-01-02"));

        as(KID);
        assertCode(() -> controller.get(id), ErrorCode.MEMORY_NOT_FOUND);
        assertThat(controller.list()).extracting(DocumentSummaryView::id).doesNotContain(id);
    }


    @Test
    @DisplayName("문서를 만들면 곧 승인되고 본문은 암호문으로 저장된다")
    void createsAcceptedDocument() {
        DocumentView created = createDocument();

        assertThat(created.revision()).isEqualTo(1);
        assertThat(created.content()).isEqualTo(MARK);
        Map<String, Object> stored = row(created.id());
        assertThat(stored.get("ENTRY_TYPE")).isEqualTo("DOCUMENT");
        assertThat(stored.get("STATUS")).isEqualTo("ACCEPTED");
        assertThat(stored.get("RETRIEVAL")).isEqualTo("SEARCH");
        assertThat(stored.get("SCOPE")).isEqualTo("USER");
        assertThat((String)stored.get("CONTENT")).doesNotContain(MARK);
    }


    @Test
    @DisplayName("같은 이름으로 한 번 더 만들면 거절하고 다른 주인은 같은 이름을 쓴다")
    void rejectsDuplicateNameButAllowsOtherOwner() {
        createDocument();

        assertCode(this::createDocument, ErrorCode.MEMORY_DOCUMENT_EXISTS);

        as(KID);
        assertThat(createDocument().id()).isNotNull();
    }


    @Test
    @DisplayName("남의 문서는 읽지도 고치지도 못한다")
    void hidesOthersDocument() {
        Long id = createDocument().id();

        as(KID);
        assertCode(() -> controller.get(id), ErrorCode.MEMORY_NOT_FOUND);
        assertCode(() -> controller.update(id, new UpdateDocumentRequest("x", 1)), ErrorCode.MEMORY_NOT_FOUND);
    }


    @Test
    @DisplayName("문서 목록은 자기 문서만 낸다")
    void listsOwnDocumentsWithoutContent() {
        createDocument();
        as(KID);
        createDocument();
        as(DAD);

        List<DocumentSummaryView> list = controller.list();

        assertThat(list).hasSize(1);
        assertThat(list.get(0).documentKey()).isEqualTo(NAME);
    }


    @Test
    @DisplayName("판 번호를 견줘 고치고 낡은 판 번호는 거절한다")
    void revisesWithExpectedRevision() {
        Long id = createDocument().id();

        DocumentView revised = controller.update(id, new UpdateDocumentRequest("평문-표식-8802", 1));

        assertThat(revised.revision()).isEqualTo(2);
        assertThat(controller.get(id).content()).isEqualTo("평문-표식-8802");
        assertThat(jdbc.queryForObject(
            "SELECT change_type FROM memory_revision WHERE memory_id = ? AND revision = 1",
            String.class,
            id))
                .isEqualTo("UPDATED");

        long before = revisionRepository.count();
        assertCode(
            () -> controller.update(id, new UpdateDocumentRequest("평문-표식-9913", 1)),
            ErrorCode.MEMORY_REVISION_CONFLICT);
        assertThat(revisionRepository.count()).isEqualTo(before);
        assertThat(controller.get(id).content()).isEqualTo("평문-표식-8802");
    }


    @Test
    @DisplayName("개인 지식의 주인만 읽은 판 번호로 보관하고 되살릴 수 있다")
    void archivesAndRestoresOwnKnowledge() {
        DocumentView document = controller.create(new CreateDocumentRequest("knowledge", NAME, "이사 준비", MARK));
        DocumentSummaryView archived = controller.archive(document.id(), new PlaceDocumentRequest(document.revision()));
        assertThat(archived.archived()).isTrue();
        assertThat(controller.list()).singleElement().satisfies(row -> {
            assertThat(row.id()).isEqualTo(document.id());
            assertThat(row.archived()).isTrue();
        });
        assertThat(controller.get(document.id()).content()).isEqualTo(MARK);
        assertCode(() -> controller.restore(document.id(), new PlaceDocumentRequest(document.revision())), ErrorCode.MEMORY_REVISION_CONFLICT);

        as(KID);
        assertCode(() -> controller.restore(document.id(), new PlaceDocumentRequest(archived.revision())), ErrorCode.MEMORY_NOT_FOUND);

        as(DAD);
        DocumentSummaryView restored = controller.restore(document.id(), new PlaceDocumentRequest(archived.revision()));
        assertThat(restored.archived()).isFalse();
        assertThat(restored.revision()).isEqualTo(archived.revision() + 1);
        DocumentView ordinary = controller.create(new CreateDocumentRequest("identity", "identity-profile", "지원서 공통 프로필", MARK));
        assertCode(() -> controller.archive(ordinary.id(), new PlaceDocumentRequest(ordinary.revision())), ErrorCode.MEMORY_NOT_FOUND);
    }


    @Test
    @DisplayName("사람이 화면에서 쓴 개인 문서는 한 목록에 주제 문서(TOPIC) 종류와 문서(DOCUMENT) 항목 종류로 나온다")
    void documentIsListedAsTopicDocument() {
        Long id = createDocument().id();
        MemoryController memoryController = new MemoryController(memories, context, sources, currentUser, knowledge, provenanceLinks, null, null, merges, executionReads);

        assertThat(memoryController.readable()).filteredOn(view -> view.id().equals(id)).singleElement()
            .satisfies(view -> {
                assertThat(view.kind()).isEqualTo(MemoryListKind.TOPIC);
                assertThat(view.entryType()).isEqualTo(MemoryEntryTypeView.DOCUMENT);
            });
    }


    @Test
    @DisplayName("다른 영역에 같은 key 의 쓰는 중 개인 문서가 있으면 화면에서 새 문서를 만들지 못한다")
    void refusesSameKeyInOtherCollection() {
        createDocument();

        assertCode(() -> controller.create(new CreateDocumentRequest("health", NAME, "다른 영역의 같은 이름", "본문")), ErrorCode.MEMORY_DOCUMENT_EXISTS);
    }


    @Test
    @DisplayName("Memory 의 수정과 승인과 거절은 문서를 찾지 못한다")
    void memoryPathsDoNotTouchDocuments() {
        Long firstId = createDocument().id();
        Long plainId = controller
            .create(new CreateDocumentRequest("career", "position-notes", "직무 메모", "일반 글"))
            .id();

        for (Long id : List.of(firstId, plainId)) {
            assertCode(() -> memories.update(DAD, id, "x", true, 1), ErrorCode.MEMORY_NOT_FOUND);
            assertCode(() -> memories.accept(DAD, id), ErrorCode.MEMORY_NOT_FOUND);
            Map<String, Object> stored = row(id);
            assertThat(stored.get("RETRIEVAL")).isEqualTo("SEARCH");
            assertThat(stored.get("STATUS")).isEqualTo("ACCEPTED");
        }
    }


    @Test
    @DisplayName("문서를 지운 뒤 같은 이름으로 다시 만들 수 있고 지운 판의 본문은 암호문이다")
    void deleteThenRecreate() {
        Long id = createDocument().id();

        memories.delete(DAD, id);

        assertThat(createDocument().id()).isNotEqualTo(id);
        String deleted = jdbc.queryForObject(
            "SELECT content FROM memory_revision WHERE memory_id = ? AND change_type = 'DELETED'",
            String.class,
            id);
        assertThat(deleted).doesNotContain(MARK);
    }


    @Test
    @DisplayName("문서 목록은 출처 표시마다 요청자의 지난 대화를 실행 기록으로 열고, 남의 대화는 표시만 낸다")
    void listsDocumentProvenanceWithLinks() {
        Instant at = Instant.parse("2026-12-05T01:02:03Z");
        Conversation past = conversations.save(Conversation.startedBy(DAD.id(), "", null, at));
        Conversation others = conversations.save(Conversation.startedBy(KID.id(), "", null, at));
        Long id = createDocument().id();
        repository.save(repository.findById(id).orElseThrow().provenance(new MemoryProvenance(List.of(
            new Mark(Kind.EXTERNAL, past.id(), 31L, at),
            new Mark(Kind.UNATTENDED, others.id(), 32L, at.plusSeconds(1))))));

        DocumentSummaryView view = controller.list().stream().filter(row -> row.id().equals(id)).findFirst().orElseThrow();

        assertThat(view.provenance()).containsExactly(
            new ProvenanceView(ProvenanceKind.EXTERNAL, at, null, 31L),
            new ProvenanceView(ProvenanceKind.UNATTENDED, at.plusSeconds(1), null, null));
    }
}
