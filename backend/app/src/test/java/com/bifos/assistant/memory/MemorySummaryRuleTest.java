package com.bifos.assistant.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 요약을 받지 않는 경로가 요약 규칙대로 요약을 정하는지 확인한다(docs/features/memory/memory/spec.md 의 REQ8). */
@BackendIntegrationTest
class MemorySummaryRuleTest {

    private static final CurrentUser ADMIN = new CurrentUser(1L, "admin@example.com", "admin", 1L, UserRole.ADMIN);

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryRepository repository;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    JdbcTemplate jdbc;


    @BeforeEach
    void clean() {
        revisions.deleteAll();
        repository.deleteAll();
    }


    /** 요약 칸이 생기기 전에 만든 줄처럼 요약 칸을 비운다. */
    private Memory pending(Memory memory) {
        jdbc.update("UPDATE memory SET summary = NULL WHERE id = ?", memory.id());
        return memory;
    }


    private Memory reread(Memory memory) {
        return repository.findById(memory.id()).orElseThrow();
    }


    @Test
    @DisplayName("짧은 개인 사실은 요약 = 본문이고, 긴 본문과 보관, 늘 싣기, 그룹, 문서, 제안은 빈 글이다")
    void createdRowsFollowRule() {
        Memory shortFact = memories.create(ADMIN, MemoryScope.USER, "짧은 사실", "짧은 본문", false);
        Memory atLimit = memories.create(ADMIN, MemoryScope.USER, "상한 사실", "나".repeat(200), false);
        Memory longFact = memories.create(ADMIN, MemoryScope.USER, "긴 사실", "다".repeat(201), false);
        Memory archived = memories.create(ADMIN, MemoryScope.USER, "보관 사실", "보관 본문", "core", MemoryRetrieval.ARCHIVE);
        Memory always = memories.create(ADMIN, MemoryScope.USER, "늘 싣는 사실", "늘 본문", true);
        Memory group = memories.create(ADMIN, MemoryScope.GROUP, "그룹 사실", "그룹 본문", false);
        Memory document = memories.createDocument(ADMIN, "core", "doc-rule", "문서", "문서 본문");
        Memory proposal = memories.proposeUser(ADMIN, "제안 사실", "제안 본문", null);

        assertThat(reread(shortFact).summary()).isEqualTo("짧은 본문");
        assertThat(reread(atLimit).summary()).isEqualTo("나".repeat(200));
        for (Memory other : List.of(longFact, archived, always, group, document, proposal)) {
            Memory read = reread(other);
            assertThat(read.storedSummary()).as(other.title()).isNotNull();
            assertThat(read.summary()).as(other.title()).isEmpty();
        }
        assertThat(jdbc.queryForObject("SELECT summary FROM memory WHERE id = ?", String.class, shortFact.id()))
            .startsWith("v1.").doesNotContain("짧은 본문");
    }


    @Test
    @DisplayName("요약 칸이 빈 옛 줄은 요약 구역에 들지 않고, 고쳐 규칙으로 요약을 정하면 든다")
    void pendingFactEntersSummarySectionAfterRevision() {
        Memory fact = pending(memories.create(ADMIN, MemoryScope.USER, "음식 선호", "옛 본문", false));
        assertThat(assembler.assembleForOwner(ADMIN).instructions()).doesNotContain("음식 선호: 옛 본문");

        memories.update(ADMIN, fact.id(), "매운 음식을 못 먹는다", MemoryRetrieval.SEARCH);

        assertThat(assembler.assembleForOwner(ADMIN).instructions())
            .contains("- [" + fact.id() + "] (core) 음식 선호: 매운 음식을 못 먹는다");
    }


    @Test
    @DisplayName("요약 칸이 빈 줄을 요약 없이 고치면 빈 글로 묻히지 않고 규칙으로 요약을 정한다")
    void revisingPendingRowAppliesRule() {
        Memory shortFact = pending(memories.create(ADMIN, MemoryScope.USER, "짧은 사실", "옛 본문", false));
        Memory longFact = pending(memories.create(ADMIN, MemoryScope.USER, "긴 사실", "옛 긴 본문", false));

        memories.update(ADMIN, shortFact.id(), "새 본문", MemoryRetrieval.SEARCH);
        memories.update(ADMIN, longFact.id(), "다".repeat(201), MemoryRetrieval.SEARCH);

        assertThat(reread(shortFact).summary()).isEqualTo("새 본문");
        assertThat(reread(longFact).storedSummary()).isNotNull();
        assertThat(reread(longFact).summary()).isEmpty();
    }
}
