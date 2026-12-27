package com.bifos.assistant.instruction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.application.AcceptedMemoryLookup;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.MemorySearchCursor;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryEmbeddingSource;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 지시문의 줄은 {@code memory} 표에 있지만 기억이 아니다. 기억 화면, 검색, 임베딩, 정리, 도구의 읽기에 나오지 않는지 조회마다 본다. */
@BackendIntegrationTest
class InstructionMemoryIsolationTest {

    private static final CurrentUser ADMIN = new CurrentUser(7_613_000_001L, "admin@example.com", "admin", 7_613_000_000L, UserRole.ADMIN);

    private static final String QUERY = "선택을 바꿀 사실 agent_report";

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository repository;

    @Autowired
    AcceptedMemoryLookup lookup;

    @Autowired
    TaskKnowledgeRepository playbooks;

    @Autowired
    JdbcTemplate jdbc;


    @Test
    @DisplayName("모든 collection 을 받는 관리자의 실행과 화면에도 지시문이 나오지 않는다")
    void neverAppearsAsMemory() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM memory WHERE collection = 'instructions'", Long.class);
        MemoryAccess all = MemoryAccess.of(Set.of("core", "knowledge", MemoryCollection.INSTRUCTIONS));
        assertThat(ids).hasSizeGreaterThan(1);

        assertThat(memories.readableBy(ADMIN)).extracting(Memory::id).doesNotContainAnyElementsOf(ids);
        assertThat(memories.documentsOf(ADMIN)).extracting(Memory::id).doesNotContainAnyElementsOf(ids);
        assertThat(memories.alwaysInjectedFor(ADMIN, all)).extracting(Memory::id).doesNotContainAnyElementsOf(ids);
        assertThat(memories.indexedFor(ADMIN, all)).extracting(Memory::id).doesNotContainAnyElementsOf(ids);
        assertThat(memories.searchFor(ADMIN, all, QUERY, 20, MemorySearchCursor.first(QUERY), Optional.empty()).items()).isEmpty();
        assertThat(lookup.acceptedReadableAmong(ADMIN, ids)).isEmpty();
        assertThat(memories.collectionsFor(ADMIN)).extracting(MemoryCollection::key).doesNotContain(MemoryCollection.INSTRUCTIONS);
        assertThat(ids).allSatisfy(id -> {
            assertThatThrownBy(() -> memories.bodyFor(ADMIN, all, id)).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> memories.documentFor(ADMIN, id)).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> memories.delete(ADMIN, id)).isInstanceOf(ApiException.class);
            assertThat(memories.revisionsOf(ADMIN, id)).isEmpty();
        });
    }


    @Test
    @DisplayName("임베딩과 매일 정리, 공용 작업 지식의 대상에도 들지 않는다")
    void neverTouchedByBackgroundWork() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM memory WHERE collection = 'instructions'", Long.class);

        assertThat(repository.findEmbeddableSources()).extracting(MemoryEmbeddingSource::memoryId).doesNotContainAnyElementsOf(ids);
        assertThat(repository.findEmbeddableSourcesByIds(ids)).isEmpty();
        assertThat(repository.findAll(MemoryQueries.activePersonalTopicsOf(null, null))).extracting(Memory::id).doesNotContainAnyElementsOf(ids);
        assertThat(repository.findForgottenIdsBefore(Instant.parse("2100-01-01T00:00:00Z"))).doesNotContainAnyElementsOf(ids);
        assertThat(playbooks.publicFiles()).extracting(Memory::id).doesNotContainAnyElementsOf(ids);
    }
}
