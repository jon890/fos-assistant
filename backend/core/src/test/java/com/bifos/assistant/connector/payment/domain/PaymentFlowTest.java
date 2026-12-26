package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 결제 묶음 상태의 JSON 왕복과 전이 도우미를 본다. */
class PaymentFlowTest {

    private static final Instant NOW = Instant.parse("2026-12-13T05:00:00Z");
    private static final PaymentFlow.Scope SCOPE = new PaymentFlow.Scope(3L, 7L);


    @Test
    @DisplayName("묶음 상태를 JSON 으로 쓰고 읽으면 같은 값이 된다")
    void roundTrip() {
        var lookup = new PaymentFlow.Lookup(UUID.randomUUID(), Set.of(PaymentOrderReport.Source.PAYMENTS, PaymentOrderReport.Source.ORDERS),
            PaymentEntry.OPEN, NOW, true);
        var flow = PaymentFlow.orderSheet(SCOPE, NOW, new PaymentSheet("가게", "키보드", List.of("블랙"), 1, 39_000L)).lookingUp(lookup);

        assertThat(PaymentFlow.read(flow.write())).isEqualTo(flow);
    }


    @Test
    @DisplayName("뒤 PR 이 더한 모르는 칸이 있어도 읽는다")
    void ignoresUnknownFields() {
        String raw = PaymentFlow.authentication(SCOPE, NOW, 11L).write().replaceFirst("\\{", "{\"resumed\":true,");

        assertThat(PaymentFlow.read(raw).attemptActionId()).isEqualTo(11L);
    }


    @Test
    @DisplayName("시각을 되물었다는 표시는 다시 넘긴 상태로 돌아가 내역을 새로 읽어도 남고, 닫으면 지워지며, 표시가 없던 상태는 되묻지 않은 것으로 읽는다")
    void keepsTimeAsked() {
        var lookup = new PaymentFlow.Lookup(UUID.randomUUID(), Set.of(PaymentOrderReport.Source.ORDERS), PaymentEntry.OPEN, NOW, true);
        var flow = PaymentFlow.authentication(SCOPE, NOW, 11L).lookingUp(lookup);
        String before = flow.write().replaceFirst(",\"timeAsked\":false", "");

        assertThat(before).doesNotContain("timeAsked");
        assertThat(PaymentFlow.read(before).timeAsked()).isFalse();
        var asked = PaymentFlow.read(flow.askedTime(List.of(), ZoneOffset.UTC).write()).finishedWhileChecking();
        assertThat(asked.timeAsked()).isTrue();
        assertThat(asked.lookup().lookupId()).isEqualTo(lookup.lookupId());
        assertThat(asked.handed(null).viewed().checking(PaymentEntry.OPEN).lookingUp(lookup).timeAsked()).isTrue();
        assertThat(asked.withPhase(PaymentPhase.UNKNOWN).timeAsked()).isFalse();
    }


    @Test
    @DisplayName("주문서를 다시 여는 중에 결과 모름으로 닫힌 것만 다시 열지 못했다고 남기고, 그 사이 내역을 새로 읽다가 닫히거나 표시가 없던 상태는 남기지 않는다")
    void recordsReopenFailedOnlyFromReopening() {
        var lookup = new PaymentFlow.Lookup(UUID.randomUUID(), Set.of(PaymentOrderReport.Source.ORDERS), PaymentEntry.OPEN, NOW, true);
        var reopening = PaymentFlow.orderSheet(SCOPE, NOW, null).lookingUp(lookup).retrying(PaymentPhase.REOPENING);
        var failed = PaymentFlow.read(reopening.withPhase(PaymentPhase.UNKNOWN).write());

        assertThat(failed.reopenFailed()).isTrue();
        assertThat(failed.withFollowUp(3L).reopenFailed()).isTrue();
        assertThat(reopening.lookingUp(lookup).withPhase(PaymentPhase.UNKNOWN).reopenFailed()).isFalse();
        assertThat(PaymentFlow.read(failed.write().replaceFirst(",\"reopenFailed\":true", "")).reopenFailed()).isFalse();
    }


    @Test
    @DisplayName("사람에게 넘김은 결제를 기다리는 상태(새 승인 카드 기다림, 내역 확인)에서만 바뀌고, 이미 넘긴 묶음과 끝난 묶음에서는 예외를 던진다")
    void handedOnlyWhileWaiting() {
        var handed = PaymentFlow.authentication(SCOPE, NOW, 11L);
        assertThat(handed.phase()).isEqualTo(PaymentPhase.HANDED);
        assertThatThrownBy(() -> handed.handed(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> handed.withPhase(PaymentPhase.DONE).handed(null)).isInstanceOf(IllegalStateException.class);

        assertThat(handed.reapproving().handed(null).phase()).isEqualTo(PaymentPhase.HANDED);
        var lookup = new PaymentFlow.Lookup(UUID.randomUUID(), Set.of(PaymentOrderReport.Source.PAYMENTS), PaymentEntry.OPEN, NOW, true);
        assertThat(handed.lookingUp(lookup).handed(null).phase()).isEqualTo(PaymentPhase.HANDED);
    }


    @Test
    @DisplayName("다시 누르기를 시작하면 이 시도에서 다시 했다고 표시하고, 새 승인 줄이 생기면 표시를 비운다")
    void retryMarks() {
        var retried = PaymentFlow.authentication(SCOPE, NOW, 11L).retrying(PaymentPhase.RESUBMITTING);
        assertThat(retried.retried()).isTrue();

        var next = retried.reapproving().cardAttached().attempt(21L);
        assertThat(next.retried()).isFalse();
        assertThat(next.attemptActionId()).isEqualTo(21L);
        assertThat(next.reapprovalCard()).isTrue();
        assertThat(next.orderSince()).isEqualTo(NOW);
    }


    @Test
    @DisplayName("열기 판단 중 온 마침 단추는 들어온 길만 바꾸고, 내역 읽기 중이면 요청의 들어온 길을 바꾼다")
    void finishWhileChecking() {
        var checking = PaymentFlow.authentication(SCOPE, NOW, 11L).checking(PaymentEntry.OPEN);
        assertThat(checking.finishedWhileChecking().checkFrom()).isEqualTo(PaymentEntry.FINISH);

        var lookup = new PaymentFlow.Lookup(UUID.randomUUID(), Set.of(PaymentOrderReport.Source.ORDERS), PaymentEntry.OPEN, NOW, true);
        var looking = checking.lookingUp(lookup);
        assertThat(looking.finishedWhileChecking().lookup().entry()).isEqualTo(PaymentEntry.FINISH);
        assertThat(looking.withPhase(PaymentPhase.HANDED).finishedWhileChecking().phase()).isEqualTo(PaymentPhase.HANDED);
    }


    @Test
    @DisplayName("완료나 결과 모름으로 닫으면 늦은 보고를 번호로 찾도록 마지막 내역 읽기를 남기고, 다른 상태로 옮기면 비운다")
    void keepsLookupWhenClosed() {
        var lookup = new PaymentFlow.Lookup(UUID.randomUUID(), Set.of(PaymentOrderReport.Source.ORDERS), PaymentEntry.FINISH, NOW, true);
        var looking = PaymentFlow.authentication(SCOPE, NOW, 11L).lookingUp(lookup);

        assertThat(looking.withPhase(PaymentPhase.UNKNOWN).lookup()).isEqualTo(lookup);
        assertThat(looking.confirmed(PaymentPhase.DONE, NOW).lookup()).isEqualTo(lookup);
        assertThat(looking.withPhase(PaymentPhase.HANDED).lookup()).isNull();
        assertThat(looking.withPhase(PaymentPhase.UNKNOWN).reapproving().lookup()).isNull();
        var reopenFailed = looking.retrying(PaymentPhase.REOPENING).withPhase(PaymentPhase.UNKNOWN);
        assertThat(reopenFailed.reopenFailed()).isTrue();
        assertThat(reopenFailed.lookup()).as("주문서를 다시 여는 중에 닫히면 이미 끝난 내역 읽기를 남기지 않는다").isNull();
    }


    @Test
    @DisplayName("기다리는 상태와 끝 상태를 구분한다")
    void phases() {
        assertThat(PaymentPhase.REAPPROVING.waiting()).isTrue();
        assertThat(PaymentPhase.HANDED.waiting()).isFalse();
        assertThat(PaymentPhase.UNKNOWN.ended()).isTrue();
        assertThat(PaymentPhase.DEFERRED.ended()).isFalse();
    }
}
