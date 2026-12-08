package com.bifos.assistant.memory.maintenance.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.feedback.application.MaintenanceEventLog;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.maintenance.application.MemoryMaintenanceRules.Proposal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 규칙 보관 하나를 잠가 다시 보는 판정을 대역으로 확인한다(rule-68). */
class MemoryMaintenanceApplierTest {

    private static final Instant NOW = Instant.parse("2026-12-08T00:05:00Z");

    private final MemoryRepository memories = mock(MemoryRepository.class);
    private final MemoryArchiving archiving = mock(MemoryArchiving.class);
    private final MaintenanceEventLog events = mock(MaintenanceEventLog.class);
    private final MemoryMaintenanceApplier applier = new MemoryMaintenanceApplier(memories, archiving, events);


    @Test
    @DisplayName("규칙이 문서를 읽은 뒤 사람이 고쳐 버전이 바뀌면 잠가 다시 읽은 값으로 보고 보관하지 않으며 사건도 남기지 않는다")
    void skipsWhenRevisionChangedAfterRead() {
        Memory seen = memory(1);
        Memory locked = memory(2);
        when(memories.findByIdForUpdate(7L)).thenReturn(Optional.of(locked));

        boolean applied = applier.apply(new Proposal(seen, MemoryMaintenanceRules.ARCHIVE, Map.of()), NOW);

        assertThat(applied).isFalse();
        verify(archiving, never()).archiveByRule(any(), anyString());
        verifyNoInteractions(events);
    }


    @Test
    @DisplayName("버전이 같으면 보관하고 보관 전 버전으로 MAINTENANCE_APPLIED 사건을 남긴다")
    void archivesWhenRevisionUnchanged() {
        Memory seen = memory(1);
        Memory locked = memory(1);
        when(memories.findByIdForUpdate(7L)).thenReturn(Optional.of(locked));
        when(archiving.archiveByRule(locked, "maintenance:archive")).thenReturn(true);

        boolean applied = applier.apply(new Proposal(seen, MemoryMaintenanceRules.ARCHIVE, Map.of()), NOW);

        assertThat(applied).isTrue();
        verify(events).applied(any(), any(), anyString(), eq(1), any(), any());
    }


    private static Memory memory(int revision) {
        Memory memory = Memory.accepted(
            MemoryScope.USER, 3L, null, "출장", "이번 달 출장 중이다", MemoryPlacement.core(MemoryRetrieval.SEARCH), 3L, NOW);
        ReflectionTestUtils.setField(memory, "id", 7L);
        ReflectionTestUtils.setField(memory, "revision", revision);
        return memory;
    }
}
