package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.tool.knowledge.application.service.McpKnowledgeWriteTool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.mcp.domain.MemorySaveStatus;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.MemoryRememberOutcome;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 저장 결과마다 저장 여부와 상태가 짝지어 있는지 본다(docs/features/memory/career-doc-types/design.md 의 「저장 결과」). */
class MemorySaveStatusTest {
    private static final Set<Outcome> ARCHIVE_ONLY = EnumSet.of(Outcome.ARCHIVED, Outcome.ALREADY_ARCHIVED, Outcome.RESTORED_KEPT);


    @ParameterizedTest
    @EnumSource(MemoryRememberOutcome.class)
    @DisplayName("memory_remember 의 모든 결과는 짝이 있고, 줄이 남은 결과만 saved=true 다")
    void coversRememberOutcomes(MemoryRememberOutcome outcome) {
        boolean stored = Set.of("REMEMBERED", "KINDS_UPDATED", "UPDATED", "UPDATED_HELD", "ALREADY_KNOWN").contains(outcome.name());

        assertThat(McpMemoryRemember.statusOf(outcome).saved()).isEqualTo(stored);
    }


    @ParameterizedTest
    @EnumSource(Outcome.class)
    @DisplayName("knowledge_write 의 모든 결과는 짝이 있고, 보관 도구만 내는 결과는 저장 여부로 답하지 않는다")
    void coversKnowledgeOutcomes(Outcome outcome) {
        if (ARCHIVE_ONLY.contains(outcome)) {
            assertThatThrownBy(() -> McpKnowledgeWriteTool.statusOf(outcome)).isInstanceOf(IllegalStateException.class);
            return;
        }
        boolean stored = Set.of("CREATED", "KINDS_UPDATED", "UPDATED", "UPDATED_HELD", "ALREADY_KNOWN").contains(outcome.name());

        assertThat(McpKnowledgeWriteTool.statusOf(outcome).saved()).isEqualTo(stored);
    }


    @Test
    @DisplayName("상태 낱말은 서로 다른 소문자 영문이고, 첫 줄은 고정 낱말, 번호, 종류 key 만 담는다")
    void lineHasFixedWordsOnly() {
        assertThat(Arrays.stream(MemorySaveStatus.values()).map(MemorySaveStatus::status).collect(Collectors.toSet()))
            .hasSize(MemorySaveStatus.values().length).allMatch(status -> status.matches("[a-z_]+"));
        assertThat(MemorySaveStatus.CREATED.line(3L, List.of("career", "study"), List.of(4L, 5L)))
            .isEqualTo("saved=true status=created memory_id=3 kinds=career,study not_replaced=4,5");
        assertThat(MemorySaveStatus.TARGET_NOT_FOUND.line(null, List.of(), List.of())).isEqualTo("saved=false status=target_not_found");
    }
}
