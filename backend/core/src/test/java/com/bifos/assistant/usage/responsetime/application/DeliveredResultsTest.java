package com.bifos.assistant.usage.responsetime.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.usage.responsetime.domain.ResultState;
import com.bifos.assistant.usage.responsetime.infra.projection.DeliveryRow;
import com.bifos.assistant.usage.responsetime.infra.projection.ResultRow;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 전달 묶음의 항목을 결과 키로 정확히 찾고, 결과 쪽 상태로 전해진 시각을 정하는 규칙을 고정한다(응답 시간 추이 설계 「종류, 결과 전달과 묶음」). */
class DeliveredResultsTest {

    private static final Instant T0 = Instant.parse("2026-12-08T06:00:00Z");


    @Test
    @DisplayName("결과 키가 앞부분만 겹치는 묶음(1 과 12)을 헷갈리지 않는다")
    void keysDoNotMatchByPrefix() {
        DeliveryRow twelve = delivery("DELEGATION", "12", "SUCCEEDED", T0);

        Map<String, DeliveryRow> byItem = DeliveredResults.deliveriesByItem(List.of(twelve));

        assertThat(byItem).containsOnlyKeys("DELEGATION:12");
    }


    @Test
    @DisplayName("읽을 수 없는 항목 JSON 은 건너뛰고 다른 묶음은 읽는다")
    void brokenJsonIsSkipped() {
        DeliveryRow broken = new Row("{not json", "SUCCEEDED", T0);

        Map<String, DeliveryRow> byItem = DeliveredResults.deliveriesByItem(List.of(broken, delivery("WORK", "7", "FAILED", T0)));

        assertThat(byItem).containsOnlyKeys("WORK:7");
    }


    @Test
    @DisplayName("기한 안에 기다리는 결과가 있으면 정하지 않고, 모두 전해지면 가장 늦은 시각에 성공으로 끝난다")
    void settlesAfterAllDelivered() {
        Instant answered = T0.plusSeconds(10);

        assertThat(ResultState.settle(List.of(ResultState.delivered(T0.plusSeconds(30)), ResultState.pending()), answered, answered))
            .isNull();
        ResultState.Settled settled = ResultState.settle(
            List.of(ResultState.delivered(T0.plusSeconds(30)), ResultState.delivered(T0.plusSeconds(20))), answered, answered);
        assertThat(settled.outcome()).isEqualTo(ResultState.Outcome.SUCCEEDED);
        assertThat(settled.doneAt()).isEqualTo(T0.plusSeconds(30));
    }


    @Test
    @DisplayName("전달 표시만 있는 결과는 답 저장 전이면 답에 든 것, 뒤면 전달 없이 닫힌 것이다")
    void markedOnlyDependsOnAnswerTime() {
        Instant answered = T0.plusSeconds(10);

        assertThat(ResultState.markedOnly(T0.plusSeconds(5), answered)).isEqualTo(ResultState.delivered(answered));
        assertThat(ResultState.markedOnly(T0.plusSeconds(50), answered)).isEqualTo(ResultState.closed(T0.plusSeconds(50)));
    }


    @Test
    @DisplayName("같은 결과를 다음 turn 이 받아 가고 자동 전달도 성공했으면 먼저 전해진 때를 쓴다")
    void earlierOfTwoPathsWins() {
        Instant answered = T0.plusSeconds(10);
        ResultRow tookByNextTurn = new Result(null, T0.plusSeconds(40), 0L, 1L);

        assertThat(DeliveredResults.state(tookByNextTurn, delivery("DELEGATION", "1", "SUCCEEDED", T0.plusSeconds(60)), answered))
            .isEqualTo(ResultState.delivered(T0.plusSeconds(40)));
        assertThat(DeliveredResults.state(tookByNextTurn, delivery("DELEGATION", "1", "SUCCEEDED", T0.plusSeconds(30)), answered))
            .isEqualTo(ResultState.delivered(T0.plusSeconds(30)));
    }


    @Test
    @DisplayName("결과 하나가 닫히면 다른 결과를 기다리지 않고 가장 먼저 닫힌 때에 중지로 정한다")
    void closedResultEndsWaiting() {
        Instant answered = T0.plusSeconds(10);

        ResultState.Settled settled = ResultState.settle(
            List.of(ResultState.closed(T0.plusSeconds(40)), ResultState.pending(), ResultState.closed(T0.plusSeconds(30))), answered, answered);

        assertThat(settled.outcome()).isEqualTo(ResultState.Outcome.CANCELLED);
        assertThat(settled.doneAt()).isEqualTo(T0.plusSeconds(30));
    }


    @Test
    @DisplayName("지운 대화에서는 기다리던 결과가 지운 시각에 닫히고, 정리로 결과 목록이 비어도 닫힌 것으로 본다")
    void deletionClosesPendingResults() {
        Instant deletedAt = T0.plusSeconds(300);

        assertThat(DeliveredResults.afterDeletion(List.of(ResultState.delivered(T0.plusSeconds(20)), ResultState.pending()), deletedAt))
            .containsExactly(ResultState.delivered(T0.plusSeconds(20)), ResultState.closed(deletedAt));
        assertThat(DeliveredResults.afterDeletion(List.of(), deletedAt)).containsExactly(ResultState.closed(deletedAt));
    }


    @Test
    @DisplayName("24시간 기한 뒤에 전해진 결과는 성공이 아니라 기한 시각에 중지로 정한다")
    void deliveryAfterDeadlineCountsAsClosed() {
        Instant answered = T0.plusSeconds(10);
        Instant deadline = answered.plus(ResultState.HORIZON);

        ResultState.Settled settled = ResultState.settle(
            List.of(ResultState.delivered(deadline.plusSeconds(60))), answered, deadline.plusSeconds(120));

        assertThat(settled.outcome()).isEqualTo(ResultState.Outcome.CANCELLED);
        assertThat(settled.doneAt()).isEqualTo(deadline);
    }


    private static DeliveryRow delivery(String source, String key, String status, Instant finishedAt) {
        return new Row("{\"version\":1,\"items\":[{\"source\":\"" + source + "\",\"resultKey\":\"" + key + "\"}]}", status, finishedAt);
    }


    private record Row(String itemsJson, String lastAttemptStatus, Instant lastAttemptFinishedAt) implements DeliveryRow {

        @Override
        public String getItemsJson() {
            return itemsJson;
        }


        @Override
        public String getLastAttemptStatus() {
            return lastAttemptStatus;
        }


        @Override
        public Object getLastAttemptFinishedAtValue() {
            return lastAttemptFinishedAt;
        }
    }

    private record Result(Instant closedAt, Instant markedAt, Long receivedByRoot, Long receivedByOther) implements ResultRow {

        @Override
        public Long getResultId() {
            return 1L;
        }


        @Override
        public Object getClosedAtValue() {
            return closedAt;
        }


        @Override
        public Object getMarkedAtValue() {
            return markedAt;
        }


        @Override
        public Long getReceivedByRoot() {
            return receivedByRoot;
        }


        @Override
        public Long getReceivedByOther() {
            return receivedByOther;
        }
    }
}
