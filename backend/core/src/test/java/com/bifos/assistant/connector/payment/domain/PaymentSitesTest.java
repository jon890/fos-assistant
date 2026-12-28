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
    @DisplayName("시도한 사이트를 하나라도 열지 않았거나 사이트를 정하지 못한 시도가 있으면 모두 열었다고 보지 않는다")
    void allRead() {
        assertThat(new PaymentSites(List.of(A, B, A), Set.of(A, B, "pay.example")).allRead()).isTrue();
        assertThat(new PaymentSites(List.of(A, B), Set.of(B)).allRead()).isFalse();
        assertThat(new PaymentSites(List.of(A, ""), Set.of(A)).allRead()).isFalse();
    }


    @Test
    @DisplayName("시도가 모두 한 사이트면 읽은 사이트와 판정의 답이 없어도 그 사이트의 마지막 시도다")
    void singleSite() {
        assertThat(new PaymentSites(List.of(A, A), Set.of()).paidAttempt(Result.FOUND, 2, null)).contains(1);
    }


    @Test
    @DisplayName("주문 내역을 읽은 사이트가 하나뿐이면 판정도 그 사이트를 골랐을 때만 남긴다")
    void readSiteAndJudgeAgree() {
        var sites = new PaymentSites(List.of(A, B), Set.of(B, "pay.example"));
        assertThat(sites.paidAttempt(Result.FOUND, 2, B)).contains(1);
        assertThat(sites.paidAttempt(Result.FOUND, 1, A)).isEmpty();
        assertThat(sites.paidAttempt(Result.FOUND, 2, null)).isEmpty();
    }


    @Test
    @DisplayName("주문 내역에서 찾았는데 읽은 사이트를 모르거나 시도하지 않은 사이트만 읽었으면 판정이 골라도 남기지 않는다")
    void unknownReadSite() {
        assertThat(new PaymentSites(List.of(A, B), Set.of()).paidAttempt(Result.FOUND, 1, A)).isEmpty();
        assertThat(new PaymentSites(List.of(A, B), Set.of("pay.example")).paidAttempt(Result.FOUND, 2, B)).isEmpty();
    }


    @Test
    @DisplayName("판정이 고른 시도와 고른 사이트가 서로 다르거나 시도 번호가 없으면 남기지 않는다")
    void judgeContradictsItself() {
        var sites = new PaymentSites(List.of(A, B), Set.of(A, B));
        assertThat(sites.paidAttempt(Result.FOUND, 1, B)).isEmpty();
        assertThat(sites.paidAttempt(Result.PAYMENT_FOUND, 2, A)).isEmpty();
        assertThat(sites.paidAttempt(Result.FOUND, null, A)).isEmpty();
        assertThat(sites.paidAttempt(Result.FOUND, 3, A)).isEmpty();
    }


    @Test
    @DisplayName("결제 내역으로만 찾았으면 읽은 사이트로 좁히지 않고 판정이 고른 사이트를 쓴다")
    void paymentHistoryIsShared() {
        assertThat(new PaymentSites(List.of(A, B), Set.of(B)).paidAttempt(Result.PAYMENT_FOUND, 1, A)).contains(0);
        assertThat(new PaymentSites(List.of(A, B), Set.of(B)).paidAttempt(Result.PAYMENT_FOUND, 2, null)).isEmpty();
    }


    @Test
    @DisplayName("사이트가 여럿 남고 판정이 가리지 못했거나 시도하지 않은 사이트를 고르면 남기지 않는다")
    void unclear() {
        var sites = new PaymentSites(List.of(A, B), Set.of(A, B));
        assertThat(sites.paidAttempt(Result.FOUND, 2, null)).isEmpty();
        assertThat(sites.paidAttempt(Result.FOUND, 2, "example.org")).isEmpty();
        assertThat(sites.paidAttempt(Result.FOUND, 2, B)).contains(1);
    }


    @Test
    @DisplayName("사이트를 정하지 못한 시도가 섞여 있으면 남기지 않는다")
    void unknownAttemptSite() {
        assertThat(new PaymentSites(List.of("", B), Set.of(B)).paidAttempt(Result.FOUND, 2, B)).isEmpty();
    }


    @Test
    @DisplayName("시도의 사이트가 하나면 판정이 사이트를 비워도 가린 것이고, 여럿이면 판정이 고른 사이트와 그 줄을 읽은 사이트가 고른 시도와 같을 때만 가린 것으로 본다")
    void identifiesAttemptOnlyWhenSitesAgree() {
        var two = new PaymentSites(List.of("example.com", "example.net"), Set.of("example.com"));
        assertThat(two.identified(1, "example.com", "example.com", true)).isTrue();
        assertThat(two.identified(1, "example.com", null, true)).as("적으라고 했는데 읽은 사이트를 모름").isFalse();
        assertThat(two.identified(1, "example.com", null, false)).as("적으라고 하지 않았고 그 사이트를 엶").isTrue();
        assertThat(two.identified(2, "example.net", null, false)).as("적으라고 하지 않았고 그 사이트를 열지 않음").isFalse();
        assertThat(two.identified(1, null, "example.com", true)).as("판정이 가리지 못함").isFalse();
        assertThat(two.identified(2, "example.com", "example.com", true)).as("고른 시도와 사이트가 다름").isFalse();
        assertThat(two.identified(null, "example.com", "example.com", true)).isFalse();
        assertThat(two.identified(3, "example.com", "example.com", true)).isFalse();
        assertThat(new PaymentSites(List.of("example.com", "example.com"), Set.of()).identified(2, null, null, true)).as("사이트가 하나").isTrue();
        assertThat(new PaymentSites(List.of("", ""), Set.of()).identified(2, null, null, true)).as("사이트를 모름").isFalse();
    }
}
