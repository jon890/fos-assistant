package com.bifos.assistant.connector.offer.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.offer.application.dto.PurchaseApprovalView.PointsMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 승인 카드의 배송지 줄이 별칭이나 받는 곳 이름 한 줄만 받는지 본다(docs/features/connectors/purchase-flow/design.md 의 「승인 카드의 칸 계약」). */
class CheckoutDraftShippingTest {

    private static CheckoutDraft.Sheet sheet(String shipping) {
        return new CheckoutDraft.Sheet("TAB2", "DOC1", "DRAFT1", "BUTTON1", "1234567", "두유", List.of("빨강"), 2, 23000, 3000, true, true,
            List.of(new CheckoutDraft.Card(UUID.randomUUID(), "ONLYINSERVER", "카드 ••12")), null, PointsMode.ALL, shipping);
    }


    @Test
    @DisplayName("배송지 별칭 한 줄은 그대로 두고, 숫자가 넷을 넘는 글(주소 본문, 연락처)과 80자를 넘는 글과 빈 글은 버린다")
    void keepsOnlyShortShippingLabel() {
        assertThat(sheet("집 (기본 배송지)").shipping()).isEqualTo("집 (기본 배송지)");
        assertThat(sheet("회사 3층").shipping()).isEqualTo("회사 3층");
        assertThat(sheet("서울시 어딘가 12345").shipping()).as("숫자가 다섯").isNull();
        assertThat(sheet("010-0000-0000").shipping()).as("연락처").isNull();
        assertThat(sheet("가".repeat(81)).shipping()).isNull();
        assertThat(sheet(" ").shipping()).isNull();
        assertThat(sheet(null).shipping()).isNull();
    }


    @Test
    @DisplayName("배송지가 없는 주문서도 승인 카드를 막지 않고 facts 가 빈 목록이다")
    void missingShippingLeavesFactsEmpty() {
        var draft = new CheckoutDraft(1, 1, 1, "b", "c", "2026-12-08T00:00:00Z", "TAB1", "DOC0", List.of(), List.of(), 1, sheet(null), false, null);

        var view = draft.view(UUID.randomUUID(), Instant.parse("2026-12-08T00:01:00Z"), false);

        assertThat(view.facts()).isEmpty();
        assertThat(view.choices()).extracting(PurchaseApprovalView.ChoiceGroup::kind).containsExactly("points", "payment_method");
    }
}
