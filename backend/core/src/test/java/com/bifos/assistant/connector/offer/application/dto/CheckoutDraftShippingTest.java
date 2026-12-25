package com.bifos.assistant.connector.offer.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.contract.common.PurchaseChoiceGroup;
import com.bifos.assistant.shared.contract.common.PurchasePointsMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 승인 카드의 배송지 줄이 별칭이나 받는 곳 이름 한 줄만 받는지 본다(docs/features/connectors/purchase-flow/design.md 의 「승인 카드의 칸 계약」). */
class CheckoutDraftShippingTest {

    private static CheckoutDraft.Sheet sheet(String shipping) {
        return new CheckoutDraft.Sheet("TAB2", "DOC1", "DRAFT1", "BUTTON1", "1234567", "두유", List.of("빨강"), 2, 23000, 3000, true, true,
            List.of(new CheckoutDraft.Card(UUID.randomUUID(), "ONLYINSERVER", "카드 ••12")), null, PurchasePointsMode.ALL, shipping);
    }


    @Test
    @DisplayName("주소록의 배송지 이름 한 줄만 두고, 숫자가 있는 글(주소, 우편번호, 연락처)과 메일 주소, 30자를 넘는 글과 빈 글은 버린다")
    void keepsOnlyShippingName() {
        assertThat(sheet("집 (기본 배송지)").shipping()).isEqualTo("집 (기본 배송지)");
        assertThat(sheet("부모님 댁").shipping()).isEqualTo("부모님 댁");
        assertThat(sheet("회사 3층").shipping()).as("짧은 주소도 숫자가 있으면 버린다").isNull();
        assertThat(sheet("어느로 1").shipping()).as("도로명 주소").isNull();
        assertThat(sheet("010-0000-0000").shipping()).as("연락처").isNull();
        assertThat(sheet("집 ０１０").shipping()).as("전각 숫자도 숫자다").isNull();
        assertThat(sheet("someone@example.com").shipping()).as("메일 주소").isNull();
        assertThat(sheet("가".repeat(31)).shipping()).isNull();
        assertThat(sheet(" ").shipping()).isNull();
        assertThat(sheet(null).shipping()).isNull();
    }


    @Test
    @DisplayName("결제 카드 JSON은 기본 카드와 선택 값의 null을 유지하고 결제 수단 선택지에서 포인트 전용 칸을 생략한다")
    void serializesCardChoices() {
        var draft = new CheckoutDraft(1, 1, 1, "b", "c", "2026-12-08T00:00:00Z", "TAB1", "DOC0", List.of(), List.of(), 1, sheet(null), false, null, null);
        var view = draft.view(UUID.randomUUID(), Instant.parse("2026-12-08T00:01:00Z"), false, false);
        var json = JsonMapper.builder().build().valueToTree(view);

        assertThat(json.path("defaultCardId").isNull()).isTrue();
        assertThat(json.path("defaultPointsMode").asString()).isEqualTo("ALL");
        assertThat(json.path("status").asString()).isEqualTo("READY");
        var method = json.at("/choices/1");
        assertThat(method.path("selected").isNull()).isTrue();
        assertThat(method.at("/options/0").propertyNames()).containsExactlyInAnyOrder("id", "label");
        assertThat(json.at("/choices/0/options/0/chargeKrw").longValue()).isEqualTo(20000);
    }


    @Test
    @DisplayName("배송지가 없는 주문서도 승인 카드를 막지 않고 facts 가 빈 목록이다")
    void missingShippingLeavesFactsEmpty() {
        var draft = new CheckoutDraft(1, 1, 1, "b", "c", "2026-12-08T00:00:00Z", "TAB1", "DOC0", List.of(), List.of(), 1, sheet(null), false, null, null);

        var view = draft.view(UUID.randomUUID(), Instant.parse("2026-12-08T00:01:00Z"), false, false);

        assertThat(view.facts()).isEmpty();
        assertThat(view.choices()).extracting(PurchaseChoiceGroup::kind).containsExactly("points", "payment_method");
    }
}
