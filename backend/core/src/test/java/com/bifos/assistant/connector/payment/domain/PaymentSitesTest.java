package com.bifos.assistant.connector.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.payment.domain.PaymentOrderMatch.Result;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 내역에서 찾은 결제를 어느 시도의 사이트로 남기는지 본다. 가릴 수 없으면 남기지 않아야 한다. */
class PaymentSitesTest {

    private static final String A = "example.com";
    private static final String B = "example.net";


    @Test
    @DisplayName("시도가 모두 한 사이트면 읽은 사이트와 판정의 답이 없어도 그 사이트의 마지막 시도다")
    void singleSite() {
        assertThat(new PaymentSites(List.of(A, A), Set.of()).paidAttempt(Result.FOUND, null)).contains(1);
    }


    @Test
    @DisplayName("주문 내역을 읽은 사이트가 하나뿐이면 판정도 그 사이트를 골랐을 때만 남긴다")
    void readSiteAndJudgeAgree() {
        var sites = new PaymentSites(List.of(A, B), Set.of(B, "pay.example"));
        assertThat(sites.paidAttempt(Result.FOUND, B)).contains(1);
        assertThat(sites.paidAttempt(Result.FOUND, A)).isEmpty();
        assertThat(sites.paidAttempt(Result.FOUND, null)).isEmpty();
    }


    @Test
    @DisplayName("결제 내역으로만 찾았으면 읽은 사이트로 좁히지 않고 판정이 고른 사이트를 쓴다")
    void paymentHistoryIsShared() {
        assertThat(new PaymentSites(List.of(A, B), Set.of(B)).paidAttempt(Result.PAYMENT_FOUND, A)).contains(0);
        assertThat(new PaymentSites(List.of(A, B), Set.of(B)).paidAttempt(Result.PAYMENT_FOUND, null)).isEmpty();
    }


    @Test
    @DisplayName("사이트가 여럿 남고 판정이 가리지 못했거나 시도하지 않은 사이트를 고르면 남기지 않는다")
    void unclear() {
        var sites = new PaymentSites(List.of(A, B), Set.of(A, B));
        assertThat(sites.paidAttempt(Result.FOUND, null)).isEmpty();
        assertThat(sites.paidAttempt(Result.FOUND, "example.org")).isEmpty();
        assertThat(sites.paidAttempt(Result.FOUND, B)).contains(1);
    }


    @Test
    @DisplayName("사이트를 정하지 못한 시도가 섞여 있으면 남기지 않는다")
    void unknownAttemptSite() {
        assertThat(new PaymentSites(List.of("", B), Set.of(B)).paidAttempt(Result.FOUND, B)).isEmpty();
    }
}
