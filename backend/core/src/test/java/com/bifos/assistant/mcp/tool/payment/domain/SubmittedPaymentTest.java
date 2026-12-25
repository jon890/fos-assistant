package com.bifos.assistant.mcp.tool.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.domain.BrowserKeys;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("승인한 제출로 새로 생긴 결제 문서")
class SubmittedPaymentTest {

    private static final Instant SINCE = Instant.EPOCH;
    private static final String SHOP = "order.shop-example.com";
    private static final String PAY = "pay.pay-example.com";


    private static SubmittedPayment submitted(String openedTab, Set<String> before) {
        return new SubmittedPayment(BrowserKeys.browser(7L), "shop-example.com", "SHEET", "1", SHOP, SubmittedPayment.address("https://" + SHOP + "/order?no=1"), openedTab == null ? "SHEET" : openedTab, before, true, SINCE);
    }


    @Test
    @DisplayName("제출이 연 새 탭과 같은 탭에서 옮겨 간 결제 문서는 받고, 그 창이 다음 단계의 사이트로 옮겨 가도 받는다")
    void acceptsNewPaymentDocuments() {
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "POPUP", false, Set.of("POPUP"), "2", PAY, SINCE)).isTrue();
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "POPUP", false, Set.of("POPUP"), "3", "www.app-example.com", SINCE)).isTrue();
        assertThat(document(submitted(null, Set.of("SHEET")), "SHEET", false, Set.of("POPUP"), "2", PAY, SINCE)).isTrue();
        assertThat(document(submitted(null, Set.of("SHEET")), "LATE", true, Set.of("LATE"), "2", PAY, SINCE)).as("늦게 열린 창").isTrue();
    }


    @Test
    @DisplayName("주문서 문서는 화면만 다시 그렸거나 결제 iframe 을 띄웠어도, 새로 고치거나 결제에 실패해 돌아온 문서여도 받지 않는다")
    void refusesOrderSheet() {
        var same = submitted(null, Set.of("SHEET"));
        assertThat(document(same, "SHEET", false, Set.of("POPUP"), "1", SHOP, SINCE)).as("다시 그렸거나 iframe 을 띄운 주문서").isFalse();
        assertThat(document(same, "SHEET", false, Set.of("POPUP"), "1", PAY, SINCE)).as("제출 때의 문서").isFalse();
        assertThat(document(same, "SHEET", false, Set.of("POPUP"), "2", SHOP, SINCE)).as("새로 고친 주문서").isFalse();
        assertThat(document(same, "SHEET", false, Set.of("POPUP"), "3", "m.shop-example.com", SINCE)).as("돌아온 주문서").isFalse();
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "POPUP", false, Set.of("POPUP"), "2", SHOP, SINCE)).as("새 탭에 뜬 주문서").isFalse();
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "SHEET", false, Set.of("POPUP"), "2", PAY, SINCE)).as("결제 창을 따로 연 주문서의 탭").isFalse();
    }


    @Test
    @DisplayName("주문서는 새 문서나 다른 탭이어도 호스트와 경로가 같으면 주문서로 보고, 물음표와 # 와 세션 값은 비교하지 않는다. 경로나 호스트가 다르면 주문서가 아니다")
    void recognizesOrderSheetByAddress() {
        var sent = submitted("POPUP", Set.of("SHEET"));
        for (String url : List.of("/order", "/order/", "/order?no=2", "/order#/pay", "/order;jsessionid=abc?no=1")) {
            assertThat(sent.sheetShown("SHEET", "2", SHOP, "https://" + SHOP + url)).as(url).isTrue();
            assertThat(sent.sheetShown("POPUP", "2", SHOP, "https://" + SHOP + url)).as(url).isTrue();
        }
        assertThat(sent.sheetShown("SHEET", "2", SHOP, "https://" + SHOP + "/order/pay")).isFalse();
        assertThat(sent.sheetShown("SHEET", "2", "pay.shop-example.com", "https://pay.shop-example.com/order")).isFalse();
        assertThat(sent.sheetShown("SHEET", "1", SHOP, "https://" + SHOP + "/other")).as("제출할 때의 문서").isTrue();
        assertThat(SubmittedPayment.address("https://" + SHOP + "/order;s=1?token=secret#x")).isEqualTo(SHOP + "/order");
        assertThat(SubmittedPayment.address("")).isEmpty();
    }


    @Test
    @DisplayName("확인 창에 막힌 화면은 주문서 탭의 같은 주소나 주문한 사이트 밖의 주소일 때만 이 결제의 화면으로 본다. 새 창의 주문서와 같은 사이트의 다른 화면, 모르는 주소는 아니다")
    void recognizesBlockedScreenByAddress() {
        var sent = submitted("POPUP", Set.of("SHEET"));
        assertThat(sent.dialogKnown("SHEET", "https://" + SHOP + "/order?no=1")).isTrue();
        assertThat(sent.dialogKnown("POPUP", "https://pay-example.org/")).isTrue();
        assertThat(sent.dialogKnown("POPUP", "https://" + SHOP + "/order?no=2")).as("새 창의 주문서").isFalse();
        assertThat(sent.dialogKnown("SHEET", "https://" + SHOP + "/order/pay")).isFalse();
        assertThat(sent.dialogKnown("POPUP", "")).isFalse();
        assertThat(sent.sheetKept("SHEET", "2", SHOP)).as("새로 고친 주문서").isFalse();
        assertThat(sent.sheetKept("SHEET", "1", SHOP)).isTrue();
    }


    @Test
    @DisplayName("제출 전부터 있던 탭, 관계없는 탭, 사람이 화면을 가져갔다 돌려준 뒤와 사이트나 문서를 모르는 화면은 받지 않는다")
    void refusesUncertainScreens() {
        assertThat(document(submitted(null, Set.of("SHEET", "HELP")), "HELP", true, Set.of("HELP"), "2", PAY, SINCE)).as("제출 전에 주문서가 연 탭").isFalse();
        assertThat(document(submitted(null, null), "LATE", true, Set.of("LATE"), "2", PAY, SINCE)).as("제출 전 탭을 읽지 못했다").isFalse();
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "OTHER", false, Set.of("OTHER"), "2", PAY, SINCE)).isFalse();
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "POPUP", false, Set.of("POPUP"), "2", PAY, SINCE.plusSeconds(1))).isFalse();
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "POPUP", false, Set.of("POPUP"), "2", PAY, null)).isFalse();
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "POPUP", false, Set.of("POPUP"), "", PAY, SINCE)).isFalse();
        assertThat(document(submitted("POPUP", Set.of("SHEET")), "POPUP", false, Set.of("POPUP"), "2", "", SINCE)).isFalse();
    }


    @Test
    @DisplayName("제출과 함께 새 탭이 둘 이상 열렸거나 세지 못했으면 어느 탭도 결제 창으로 받지 않는다")
    void refusesWhenSeveralTabsOpened() {
        var before = Set.of("SHEET", "HELP");
        assertThat(SubmittedPayment.alone(before, Set.of("HELP", "POPUP"))).as("전부터 있던 탭은 세지 않는다").isTrue();
        assertThat(SubmittedPayment.alone(before, Set.of("AD", "POPUP"))).isFalse();
        assertThat(SubmittedPayment.alone(null, Set.of("POPUP"))).isFalse();
        assertThat(SubmittedPayment.alone(before, null)).isFalse();
        for (String tab : List.of("AD", "POPUP")) {
            assertThat(document(submitted(tab, before), tab, false, Set.of("AD", "POPUP"), "2", PAY, SINCE)).as(tab).isFalse();
        }
        var several = new SubmittedPayment(BrowserKeys.browser(7L), "shop-example.com", "SHEET", "1", SHOP, SubmittedPayment.address("https://" + SHOP + "/order?no=1"), "AD", before, false, SINCE);
        assertThat(document(several, "AD", false, Set.of("AD"), "2", PAY, SINCE)).as("결제 창이 닫히고 광고만 남았다").isFalse();
    }


    /** 이 제출이 연 창인지 본 결과로 결제 문서인지 정한다. */
    private static boolean document(SubmittedPayment payment, String current, boolean child, Set<String> openedNow, String document, String host, Instant now) {
        return payment.paymentDocument(current, payment.opened(current, child, openedNow), document, host, now);
    }
}
