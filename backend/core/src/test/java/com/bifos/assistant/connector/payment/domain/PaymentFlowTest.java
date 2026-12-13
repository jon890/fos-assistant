package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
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
    @DisplayName("기다리는 상태와 끝 상태를 구분한다")
    void phases() {
        assertThat(PaymentPhase.REAPPROVING.waiting()).isTrue();
        assertThat(PaymentPhase.HANDED.waiting()).isFalse();
        assertThat(PaymentPhase.UNKNOWN.ended()).isTrue();
        assertThat(PaymentPhase.DEFERRED.ended()).isFalse();
    }
}
