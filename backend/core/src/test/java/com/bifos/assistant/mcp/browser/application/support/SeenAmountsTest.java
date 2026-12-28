package com.bifos.assistant.mcp.browser.application.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SeenAmountsTest {
    private static final Instant APPROVED = Instant.parse("2026-12-28T01:00:00Z");


    private static PageRead page(String site, String text) {
        return new PageRead(PageReadStatus.OK, site, "화면", text, false, List.of(), false, "doc");
    }


    @ParameterizedTest
    @ValueSource(strings = {"합계 28,800원", "28800", "₩28,800", "KRW 28,800", "총 28,800, 배송비 포함", "28,800원/1개", "합계\n28,800\n원", "28,800."})
    @DisplayName("쉼표와 통화 표기가 달라도 같은 금액으로 본다")
    void readsSameAmount(String text) {
        assertThat(SeenAmounts.shows(page("shop.example.org", text), 28800)).isTrue();
    }


    @ParameterizedTest
    @ValueSource(strings = {"128,800원", "28,800,000원", "288001", "28,800.5", "1.28800", "1588-28800", "2만 28,800원", "28,800만원", "28 800원", "2,8800", ""})
    @DisplayName("더 큰 숫자나 다른 숫자와 이어진 값의 일부는 그 금액으로 보지 않는다")
    void ignoresPartOfOtherNumber(String text) {
        assertThat(SeenAmounts.shows(page("shop.example.org", text), 28800)).isFalse();
    }


    @Test
    @DisplayName("같은 실행이 같은 승인으로 같은 가게에서 읽은 금액만 본 것으로 친다")
    void keepsRunApprovalAndStore() {
        var seen = new SeenAmounts();
        seen.remember(1L, APPROVED, page("cart.example.org", "결제 예정 금액 28,800원"));
        var pressed = page("order.example.org", "");
        assertThat(seen.has(1L, APPROVED, pressed, 28800)).isTrue();
        assertThat(seen.has(1L, APPROVED, pressed, 28801)).isFalse();
        assertThat(seen.has(2L, APPROVED, pressed, 28800)).as("다른 실행").isFalse();
        assertThat(seen.has(1L, APPROVED.plusSeconds(1), pressed, 28800)).as("다시 승인한 뒤").isFalse();
        assertThat(seen.has(1L, APPROVED, page("other.example", ""), 28800)).as("다른 가게").isFalse();
    }
}
