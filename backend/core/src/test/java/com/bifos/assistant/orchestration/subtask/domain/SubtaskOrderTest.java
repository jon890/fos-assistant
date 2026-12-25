package com.bifos.assistant.orchestration.subtask.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SubtaskOrderTest {

    private record Row(Long id, Instant queuedAt, Instant resumedAt) {
    }


    @Test
    @DisplayName("다시 줄 선 줄이 먼저 맡긴 줄보다 앞이고, 그 밖은 맡긴 순서다")
    void resumedRowsGoFirst() {
        Instant t0 = Instant.parse("2026-12-04T00:00:00Z");
        Row first = new Row(1L, t0, null);
        Row second = new Row(2L, t0.plusSeconds(1), null);
        Row resumedLate = new Row(3L, t0.plusSeconds(2), t0.plusSeconds(20));
        Row resumedEarly = new Row(4L, t0.plusSeconds(3), t0.plusSeconds(10));

        List<Row> sorted = List.of(second, resumedLate, first, resumedEarly).stream()
            .sorted(SubtaskOrder.of(Row::resumedAt, Row::queuedAt, Row::id))
            .toList();

        assertThat(sorted).containsExactly(resumedEarly, resumedLate, first, second);
    }
}
