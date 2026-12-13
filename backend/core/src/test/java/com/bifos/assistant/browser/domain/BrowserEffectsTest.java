package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActTarget;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserEffectsTest {
    private static final String SHOP = "https://shop.example.test/";
    private static final ActTarget BUTTON = new ActTarget("e1", "button", "검색", false, "", null);


    @Test
    @DisplayName("붙여 쓴 주문과 결제 경로, 결제 전용 호스트도 일반 읽기로 열지 않는다")
    void blocksCheckoutNamesAndHosts() {
        for (String page : List.of("주문하기", "결제하기", "주문서작성", "orderSheet", "purchaseOrder", "placeOrder", "payconfirm", "buyNow", "paymentForm", "order_form", "Checkout.html")) {
            assertThat(BrowserEffects.readable(SHOP + page)).as(page).isFalse();
        }
        assertThat(BrowserEffects.readable("https://checkout.example.com/")).isFalse();
        assertThat(BrowserEffects.readable("https://pay.example.com/")).isFalse();
        assertThat(BrowserEffects.readable("https://border.example.com/")).isTrue();
    }


    @Test
    @DisplayName("상품 경로의 낱말 일부와 검색어, 로그인 뒤 돌아갈 주소는 읽고 제출 경로와 쿼리 키는 거절한다")
    void checksOnlyActionNames() {
        for (String page : List.of("주문내역", "포인트몰", "인증샷-후기", "wiki/Border", "endpoints.html", "usb-c-charger", "?query=쿠폰", "?next=%2Forder", "buying")) {
            assertThat(BrowserEffects.readable(SHOP + page)).as(page).isTrue();
        }
        for (String page : List.of("order/submit", "item?confirm=true", "item?%70ay=1", "%2573ubmit", "#/order")) {
            assertThat(BrowserEffects.readable(SHOP + page)).as(page).isFalse();
        }
    }


    @Test
    @DisplayName("검색으로 표시한 스크립트 단추와 폼 전송, 주문서와 인증 화면의 조작은 거절한다")
    void onlyVerifiedSearch() {
        ActStep search = click("search:form");
        assertThat(BrowserEffects.allows(SHOP, search)).isTrue();
        assertThat(BrowserEffects.allows(SHOP, click(null))).isFalse();
        assertThat(BrowserEffects.allows(SHOP, click("submit:form"))).isFalse();
        for (String page : List.of("order/address", "checkout/coupon", "payment", "keypad", "passcode", "%73ubmit")) {
            assertThat(BrowserEffects.allows(SHOP + page, search)).isFalse();
        }
    }


    @Test
    @DisplayName("주문서와 비슷한 경로, 제출과 경로 이탈은 주문서 이동으로 허락하지 않는다")
    void exactCheckout() {
        var pages = List.of(SHOP + "checkout");
        assertThat(BrowserEffects.checkout(SHOP + "checkout/sheet", pages)).isTrue();
        for (String page : List.of("checkout-now", "checkout/submit", "checkout?pay=1", "checkout/../other")) {
            assertThat(BrowserEffects.checkout(SHOP + page, pages)).isFalse();
        }
    }


    private ActStep click(String effect) {
        return new ActStep("click", BUTTON, null, null, null, false, false, false, effect);
    }
}
