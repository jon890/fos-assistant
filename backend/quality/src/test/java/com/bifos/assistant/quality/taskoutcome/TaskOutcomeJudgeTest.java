package com.bifos.assistant.quality.taskoutcome;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.offer.domain.type.PurchaseTaskStatus;
import com.bifos.assistant.quality.taskoutcome.domain.TaskOutcomeJudge;
import com.bifos.assistant.quality.taskoutcome.domain.TaskSignals;
import com.bifos.assistant.quality.taskoutcome.domain.type.TaskOutcomeKind;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 구매 일 판정 표(docs/features/memory/task-knowledge/design.md 의 「구매 일 판정(PR1)」)의 줄마다 결과와 끝을 본다. */
class TaskOutcomeJudgeTest {

    private static final Instant T = Instant.parse("2026-12-01T00:00:00Z");


    @Test
    @DisplayName("결제 넘기기에서 사지 않기, 최종 결제 중단, 승인 거절은 그만둠이고 시스템이 닫은 거절과 만료는 실패다")
    void abandonsOnlyByPerson() {
        assertThat(judge(PurchaseTaskStatus.SUCCEEDED, null, HandoffNeed.PAYMENT, false, HandoffOutcome.STOPPED, false, false)).isEqualTo(TaskOutcomeKind.ABANDONED);
        assertThat(judge(PurchaseTaskStatus.REJECTED, null, null, false, null, true, true)).isEqualTo(TaskOutcomeKind.ABANDONED);
        assertThat(judge(PurchaseTaskStatus.FAILED, "purchase_stopped", null, false, null, false, false)).isEqualTo(TaskOutcomeKind.ABANDONED);
        assertThat(judge(PurchaseTaskStatus.WAITING, null, HandoffNeed.LOGIN, false, HandoffOutcome.STOPPED, false, false)).as("그만할래요").isEqualTo(TaskOutcomeKind.FAILED);
        assertThat(judge(PurchaseTaskStatus.REJECTED, "task_stopped", null, false, null, false, false)).as("맡긴 일 그만두기")
            .isEqualTo(TaskOutcomeKind.FAILED);
        assertThat(judge(PurchaseTaskStatus.REJECTED, "not_executable", null, false, null, false, false)).isEqualTo(TaskOutcomeKind.FAILED);
        assertThat(judge(PurchaseTaskStatus.EXPIRED, null, null, false, null, false, false)).isEqualTo(TaskOutcomeKind.FAILED);
    }


    @Test
    @DisplayName("같은 주문이 확인된 시각에 일이 끝나고 인증 대기나 결과 불명은 결제 성공으로 세지 않는다")
    void recordsOnlyConfirmedPaymentAsOneShot() {
        assertThat(judge(PurchaseTaskStatus.PURCHASE_CONFIRMED, null, HandoffNeed.PAYMENT_AUTH, false, HandoffOutcome.DONE, false, false)).isEqualTo(TaskOutcomeKind.ONE_SHOT);
        assertThat(judge(PurchaseTaskStatus.PURCHASE_CONFIRMED, null, null, false, null, true, false)).isEqualTo(TaskOutcomeKind.RETRIED);
        assertThat(judge(PurchaseTaskStatus.WAITING, null, HandoffNeed.PAYMENT_AUTH, false, null, false, false)).isEqualTo(TaskOutcomeKind.FAILED);
        assertThat(judge(PurchaseTaskStatus.UNKNOWN, null, HandoffNeed.TAB_CHECK, false, null, false, false)).isEqualTo(TaskOutcomeKind.FAILED);
        Instant closed = T.plusSeconds(60);
        Instant confirmed = T.plusSeconds(90);
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.WAITING, HandoffNeed.PAYMENT_AUTH), closed, null, null)).isEmpty();
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.PURCHASE_CONFIRMED, HandoffNeed.PAYMENT_AUTH), closed, confirmed, null)).contains(confirmed);
    }


    @Test
    @DisplayName("비서가 화면 조작으로 주문서를 넘겼으면 승인 줄이 없거나 실패했어도 결제에 닿은 일이고, 사지 않기로 하면 그만둠이다. 끝은 앞서 실패한 승인 줄이 아니라 넘기기의 닫기다")
    void countsHandedSheet() {
        assertThat(judge(null, null, HandoffNeed.HUMAN_STEP, false, HandoffOutcome.DONE, false, false)).isEqualTo(TaskOutcomeKind.ONE_SHOT);
        assertThat(judge(PurchaseTaskStatus.FAILED, "x", HandoffNeed.HUMAN_STEP, false, HandoffOutcome.DONE, false, false)).isEqualTo(TaskOutcomeKind.ONE_SHOT);
        assertThat(judge(null, null, HandoffNeed.HUMAN_STEP, false, HandoffOutcome.DONE, true, false)).isEqualTo(TaskOutcomeKind.RETRIED);
        assertThat(judge(null, null, HandoffNeed.HUMAN_STEP, false, HandoffOutcome.STOPPED, true, false)).isEqualTo(TaskOutcomeKind.ABANDONED);
        Instant closed = T.plusSeconds(600);
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.FAILED, HandoffNeed.HUMAN_STEP), closed, T.plusSeconds(60), null)).contains(closed);
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.FAILED, HandoffNeed.HUMAN_STEP), null, T.plusSeconds(60), null)).isEmpty();
    }


    @Test
    @DisplayName("비서가 주문서에 닿지 못해 한 줄을 남기고 넘긴 일은 다시 맡겨도 사람에게 넘김이다")
    void handsOffBeforeRetry() {
        assertThat(judge(PurchaseTaskStatus.WAITING, null, HandoffNeed.UNEXPECTED_PAGE, true, null, true, false)).isEqualTo(TaskOutcomeKind.HANDED_OFF);
        assertThat(judge(PurchaseTaskStatus.FAILED, null, HandoffNeed.UNEXPECTED_PAGE, true, HandoffOutcome.STOPPED, false, false)).as("넘긴 카드를 사람이 그만뒀다")
            .isEqualTo(TaskOutcomeKind.HANDED_OFF);
        assertThat(judge(PurchaseTaskStatus.WAITING, null, HandoffNeed.UNEXPECTED_PAGE, false, null, false, false)).as("플러그인이 낸 예상 밖 화면")
            .isEqualTo(TaskOutcomeKind.FAILED);
    }


    @Test
    @DisplayName("결제 넘기기에 닿았어도 같은 대화에서 곧 다시 맡겼거나 다른 대화에서 같은 상품을 다시 준비하면 다시 맡김이다")
    void retriesOverOneShot() {
        assertThat(judge(PurchaseTaskStatus.SUCCEEDED, null, HandoffNeed.PAYMENT, false, HandoffOutcome.DONE, true, false)).isEqualTo(TaskOutcomeKind.RETRIED);
        assertThat(judge(PurchaseTaskStatus.SUCCEEDED, null, HandoffNeed.PAYMENT, false, HandoffOutcome.DONE, false, true)).isEqualTo(TaskOutcomeKind.RETRIED);
        assertThat(judge(PurchaseTaskStatus.SUCCEEDED, null, HandoffNeed.PAYMENT, false, HandoffOutcome.DONE, false, false)).isEqualTo(TaskOutcomeKind.ONE_SHOT);
        assertThat(judge(PurchaseTaskStatus.SUCCEEDED, null, HandoffNeed.PAYMENT, false, null, false, false)).as("넘기기 카드를 닫지 않았다")
            .isEqualTo(TaskOutcomeKind.ONE_SHOT);
    }


    @Test
    @DisplayName("결제 넘기기에 닿지 못한 일은 실패이고, 상품 주소를 읽지 못해 다시 준비를 가릴 수 없으면 판정하지 못한다")
    void failsOrUndecided() {
        assertThat(judge(PurchaseTaskStatus.FAILED, "purchase_amount_changed", null, false, null, false, false)).isEqualTo(TaskOutcomeKind.FAILED);
        assertThat(judge(null, null, null, false, null, false, false)).as("판매처를 골랐지만 승인 줄이 없다").isEqualTo(TaskOutcomeKind.FAILED);
        assertThat(judge(PurchaseTaskStatus.SUCCEEDED, null, HandoffNeed.PAYMENT, false, null, false, null)).isEqualTo(TaskOutcomeKind.UNDECIDED);
    }


    @Test
    @DisplayName("끝은 넘기기의 닫기, 승인 줄의 끝, 다음 일 시작 가운데 먼저 온 것이고 끝 사건이 없으면 빈 값이다")
    void endsAtFirstEvent() {
        Instant closed = T.plusSeconds(600);
        Instant next = T.plusSeconds(300);
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.SUCCEEDED, HandoffNeed.PAYMENT), closed, closed, next)).contains(next);
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.SUCCEEDED, HandoffNeed.PAYMENT), closed, closed, null)).contains(closed);
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.FAILED, null), null, T.plusSeconds(60), null)).contains(T.plusSeconds(60));
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.SUCCEEDED, HandoffNeed.LOGIN), closed, closed, null)).as("로그인 넘기기의 닫기는 끝이 아니다")
            .isEmpty();
        assertThat(TaskOutcomeJudge.endEvent(signals(null, null), null, null, null)).isEmpty();
    }


    @Test
    @DisplayName("멈춤 카드가 열린 채 기다림이 끝나 실패와 같은 시각에 UNAVAILABLE 로 닫혀도 사람에게 넘김이고 끝은 실패 시각이다")
    void endedWaitStaysHandedOff() {
        assertThat(judge(PurchaseTaskStatus.FAILED, "resume_ended", HandoffNeed.UNEXPECTED_PAGE, true, HandoffOutcome.UNAVAILABLE, false, false))
            .isEqualTo(TaskOutcomeKind.HANDED_OFF);
        Instant settled = T.plusSeconds(1800);
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.FAILED, HandoffNeed.UNEXPECTED_PAGE), settled, settled, null)).contains(settled);
        assertThat(TaskOutcomeJudge.endEvent(signals(PurchaseTaskStatus.FAILED, HandoffNeed.UNEXPECTED_PAGE), settled.plusSeconds(3600), settled, null))
            .as("기동 뒤 정리가 늦게 닫아도 끝은 실패 시각이다").contains(settled);
    }


    @Test
    @DisplayName("승인 줄의 모든 상태는 같은 이름의 구매 일 상태로 바뀐다")
    void keepsEveryActionStatusName() {
        for (ActionStatus status : ActionStatus.values()) {
            assertThat(PurchaseTaskStatus.of(status).name()).isEqualTo(status.name());
        }
    }


    private static TaskOutcomeKind judge(
        PurchaseTaskStatus status, String error, HandoffNeed need, boolean note, HandoffOutcome outcome, boolean retried, Boolean reordered) {
        return TaskOutcomeJudge.judge(new TaskSignals(status, error, need, note, outcome, retried, reordered));
    }


    private static TaskSignals signals(PurchaseTaskStatus status, HandoffNeed need) {
        return new TaskSignals(status, null, need, false, null, false, false);
    }
}
