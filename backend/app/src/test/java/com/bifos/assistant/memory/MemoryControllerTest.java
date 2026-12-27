package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemorySources;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.presentation.MemoryController;
import com.bifos.assistant.shared.contract.memory.MemoryView;
import com.bifos.assistant.shared.contract.memory.ProvenanceKind;
import com.bifos.assistant.shared.contract.memory.ProvenanceView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 사람이 제안을 승인하거나 거절하는 API 응답과 목록의 주입 여부 표시, 출처 표시의 대화 링크를 확인한다. */
@BackendIntegrationTest
class MemoryControllerTest {

    private static final CurrentUser ADMIN = new CurrentUser(1L, "admin@example.com", "admin", 1L, UserRole.ADMIN);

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
    ContextAssembler context;

    @Autowired
    MemorySources sources;

    @Autowired
    MemoryProvenanceLinks provenanceLinks;

    @Autowired
    ConversationRepository conversations;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private MemoryController controller;


    @BeforeEach
    void setUp() {
        repository.deleteAll();
        controller = new MemoryController(memories, context, sources, currentUser, knowledge, provenanceLinks, null, null, merges, executionReads);
        when(currentUser.require()).thenReturn(ADMIN);
    }


    /** 남긴 그룹 기억은 같은 그룹의 다른 검사가 읽는다. */
    @AfterEach
    void tearDown() {
        repository.deleteAll();
    }


    @Test
    @DisplayName("자리가 없어 실리지 않는 항목에만 표시를 단다")
    void marksOnlyItemsNotLoadedForLackOfSpace() {
        Memory tooLong = memories.create(ADMIN, MemoryScope.GROUP, "너무 긴 항목", "가".repeat(11_000), true);
        Memory shortOne = memories.create(ADMIN, MemoryScope.GROUP, "짧은 항목", "짧은 내용", true);

        assertThat(controller.readable())
            .filteredOn(MemoryView::omittedFromContext)
            .extracting(MemoryView::id)
            .containsExactly(tooLong.id());
        assertThat(controller.readable())
            .filteredOn(view -> view.id().equals(shortOne.id()))
            .allMatch(view -> !view.omittedFromContext());
    }


    @Test
    @DisplayName("목록은 출처 표시마다 요청자의 대화방 링크를 달고, 남의 대화와 지운 대화는 표시만 낸다")
    void listsProvenanceWithConversationLinks() {
        Instant at = Instant.parse("2026-12-05T01:02:03Z");
        Conversation room = conversations.save(Conversation.startedForRoom(ADMIN.id(), "", null, at));
        Conversation others = conversations.save(Conversation.startedBy(ADMIN.id() + 1000, "", null, at));
        Memory marked = memories.create(ADMIN, MemoryScope.USER, "면접 날짜", "12월 9일", false);
        repository.save(repository.findById(marked.id()).orElseThrow().provenance(new MemoryProvenance(List.of(
            new Mark(Kind.EXTERNAL, room.id(), 11L, at),
            new Mark(Kind.UNATTENDED, others.id(), 12L, at.plusSeconds(1))))));

        MemoryView view = controller.readable().stream().filter(row -> row.id().equals(marked.id())).findFirst().orElseThrow();

        assertThat(view.provenance()).containsExactly(
            new ProvenanceView(ProvenanceKind.EXTERNAL, at, room.publicId(), null),
            new ProvenanceView(ProvenanceKind.UNATTENDED, at.plusSeconds(1), null, null));
    }


    @Test
    @DisplayName("그룹 기억의 출처 표시는 남긴 사람의 대화라 다른 사용자의 목록에는 링크 없이 보인다")
    void groupMemoryShowsOthersMarksWithoutLinks() {
        Instant at = Instant.parse("2026-12-05T01:02:03Z");
        CurrentUser member = new CurrentUser(2L, "member@example.com", "member", ADMIN.groupId(), UserRole.MEMBER);
        Conversation room = conversations.save(Conversation.startedForRoom(ADMIN.id(), "", null, at));
        Memory shared = memories.create(ADMIN, MemoryScope.GROUP, "가족 여행", "1월 제주", false);
        repository.save(repository.findById(shared.id()).orElseThrow().provenance(new MemoryProvenance(List.of(
            new Mark(Kind.EXTERNAL, room.id(), 21L, at)))));

        when(currentUser.require()).thenReturn(member);
        MemoryView view = controller.readable().stream().filter(row -> row.id().equals(shared.id())).findFirst().orElseThrow();

        assertThat(view.provenance()).containsExactly(new ProvenanceView(ProvenanceKind.EXTERNAL, at, null, null));
    }
}
