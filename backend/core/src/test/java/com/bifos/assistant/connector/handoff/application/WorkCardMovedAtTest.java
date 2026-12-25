package com.bifos.assistant.connector.handoff.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** 카드가 마지막으로 사람 차례가 된 시각(docs/features/agent/work-in-view/design.md 의 "인터페이스와 데이터")을 본다. */
class WorkCardMovedAtTest {

    private static final Instant T0 = Instant.parse("2026-12-14T00:00:00Z");


    @Test
    @DisplayName("일 카드의 기준 시각은 줄마다 사람 손을 기다리며 멈춘 시각 가운데 가장 늦은 시각이다")
    void movedAtIsLatestHumanPauseAcrossLines() {
        var first = line(T0.plusSeconds(10));
        var second = line(T0.plusSeconds(40));
        var never = line(null);

        assertThat(WorkTaskCards.movedAt(List.of(first, second, never))).isEqualTo(T0.plusSeconds(40));
    }


    @Test
    @DisplayName("사람 손을 기다리며 멈춘 적이 없는 일은 기준 시각이 없어 화면이 카드를 옮기지 않는다")
    void movedAtIsNullWithoutHumanPause() {
        assertThat(WorkTaskCards.movedAt(List.of(line(null), line(null)))).isNull();
    }


    @Test
    @DisplayName("맡긴 일 카드는 단계가 있는 넘기기만 사람 차례로 보고, 단계 없는 탭 넘기기와 승인 줄은 기준 시각을 바꾸지 않는다")
    void legacyRowsCountOnlyHandoffsWithNeed() {
        var login = row(ActionStatus.PENDING, HandoffNeed.LOGIN, T0.plusSeconds(20));
        var tabOnly = row(null, null, T0.plusSeconds(30));
        var approval = row(ActionStatus.SUCCEEDED, null, null);

        assertThat(login.humanAt()).isEqualTo(T0.plusSeconds(20));
        assertThat(tabOnly.humanAt()).isNull();
        assertThat(approval.humanAt()).isNull();
    }


    private static TaskActionRow row(ActionStatus status, HandoffNeed need, Instant handoffAt) {
        return new TaskActionRow(UUID.randomUUID(), 1L, "naver", status, need, handoffAt, null, null, null, null, null, null);
    }


    private static WorkSubtaskView line(Instant movedAt) {
        WorkSubtaskView line = Mockito.mock(WorkSubtaskView.class);
        Mockito.when(line.movedAt()).thenReturn(movedAt);
        return line;
    }
}
