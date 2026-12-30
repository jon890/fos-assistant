package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.payment.application.port.PaymentHandoffs;
import com.bifos.assistant.testsupport.OwnCasesOnly;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(OwnCasesOnly.class)
class EarlierShopPaymentTest extends ChoiceSubmissionTest {
    @Test
    @DisplayName("가게를 세 번 바꿔 고른 뒤 두 번째 가게의 주문 내역만 빠져도 승인을 거두고 결제하지 않는다")
    void refusesPaymentWhenMiddleShopIsMissing() throws Exception {
        approvedOnTab();
        for (String site : List.of("example.net", "example.org", "example.test")) {
            plainReturned(HandoffNeed.UNEXPECTED_PAGE);
            approvedAnew("다시 찾기만");
            approveAt(site);
        }

        assertThat(pay()).isFalse();
        assertThat(refusal).contains("사이트: example.com", "사이트: example.net", "사이트: example.org");
        assertThat(reportEmpty("example.com", "example.org", "example.test")).contains("앞선 승인을 거뒀다").doesNotContain("이 주문이 없다");

        assertThat(pay()).as("내역을 확인하지 못한 가게가 남은 승인").isFalse();
        assertThat(clicks).hasValue(0);
    }


    @Test
    @DisplayName("다른 가게를 승인하고 두 가게의 내역을 확인하는 사이 앞 결제 화면을 다시 열면 새로 확인하고 추가 결제하지 않는다")
    void rechecksBothShopsWhenEarlierScreenReopens() {
        approvedOnTab();
        assertThat(click(order("컵", 0, 18900, true), true)).isTrue();
        clock.advance(Duration.ofMinutes(30));
        empty(expired());
        assertThat(flow().phase()).isEqualTo(PaymentPhase.REAPPROVING);
        var screen = handoff().publicId();
        viewAndClose(screen);
        approveAt("example.net");
        assertThat(pay()).isFalse();
        String firstCheck = checkId();
        assertThat(refusal).contains("사이트: example.com");

        viewAndClose(screen);
        assertThat(reportEmpty("example.com", "example.net")).contains("이 주문이 없다");

        assertThat(pay()).as("앞 화면을 다시 열기 전에 시작한 확인").isFalse();
        assertThat(checkId()).isNotEqualTo(firstCheck);
        assertThat(refusal).contains("사이트: example.com");
        assertThat(clicks).as("만료된 첫 결제만 보냈다").hasValue(1);
    }


    private void approveAt(String site) {
        var listing = JSON.readTree(cupListing().toString().replace("example.com", site));
        assertThat(candidates.receive(caller, listing)).contains("사람이 고를 카드");
        id = offers.list(user, conversationId()).getLast().offerId();
        approvedOnTab();
    }


    private void viewAndClose(UUID screen) {
        openScreen(screen);
        clock.advance(Duration.ofMinutes(1));
        closeScreen();
        clock.advance(Duration.ofMinutes(1));
    }


    private String reportEmpty(String... sites) {
        for (String site : sites) {
            opened("order." + site);
        }
        var histories = Arrays.stream(sites).map(site -> new PaymentHandoffs.EmptyHistory("ORDERS", "주문 내역이 없습니다", "전체 기간, 조건 없음", site)).toList();
        return paymentHandoffs.report(user.id(), caller.id(), UUID.fromString(checkId()), new PaymentHandoffs.Report(false, List.of(), true, false, histories));
    }
}
