package com.bifos.assistant.browser.domain;

import com.bifos.assistant.browser.domain.BrowserScreenLink.ActStep;
import com.bifos.assistant.browser.domain.BrowserScreenLink.ActTarget;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserEffectsTest {
    private static final String SHOP = "https://shop.example.test/";
    private static final ActTarget BUTTON = new ActTarget("e1", "button", "검색", false, "", null);


    @Test
    @DisplayName("HTTP와 주문서 모양의 내역 주소는 링크로 열고 계정 정보가 든 URL은 거절한다")
    void allowsHistoryLinksOverHttpAndRejectsUserInfo() {
        String history = "http://pay.example.org/checkout/history?payment=1";
        ActTarget link = new ActTarget("e1", "link", "계속", false, "", null);
        assertThat(BrowserEffects.readable(history)).isTrue();
        assertThat(BrowserEffects.allows(SHOP, new ActStep("goto", link, null, null, history, true, false, false, "link:test"))).isTrue();
        assertThat(BrowserEffects.allows(history, click("write"))).isTrue();
        assertThat(BrowserEffects.readable("https://user@example.org/checkout")).isFalse();
        assertThat(BrowserEffects.readable("http://user:password@example.org/checkout")).isFalse();
    }


    @Test
    @DisplayName("일반 탭에서 여는 주문서 주소라도 상품 원문 요청에서는 거절한다")
    void blocksCheckoutAddressesForProductRead() {
        for (String url : List.of(
            SHOP + "order/submit",
            SHOP + "item?submit_order=true",
            SHOP + "item?%70ay=1",
            SHOP + "%2573ubmit",
            SHOP + "#/order/sheet",
            SHOP + "주문하기",
            SHOP + "결제하기",
            SHOP + "orderSheet",
            SHOP + "paymentForm",
            SHOP + "Checkout.html",
            SHOP + "onestepcheckout/",
            SHOP + "onepagecheckout",
            SHOP + "checkoutv2",
            SHOP + "paymentmethods",
            SHOP + "order_draw_sheet",
            SHOP + "order-draw-sheet",
            SHOP + "12345/checkouts/abc",
            SHOP + "payments/new",
            "https://checkout.example.com/",
            "https://pay.example.com/",
            "https://pay.example.com/pc/history?pay=1",
            "https://pay.example.com/pc/history/submit",
            "https://pay.checkout.example.com/pc/history")) {
            assertThat(BrowserEffects.readable(url)).as(url).isTrue();
            assertThat(BrowserEffects.productReadable(url)).as(url).isFalse();
        }
    }


    @Test
    @DisplayName("주문 내역과 일반 주소는 상품 원문을 요청할 수 있다")
    void allowsHistoryAndOrdinaryAddressesForProductRead() {
        for (String url : List.of(
            SHOP + "주문내역",
            SHOP + "?next=%2Forder",
            SHOP + "item?confirm=true",
            SHOP + "order",
            SHOP + "usb-c-charger",
            SHOP + "#/order",
            "https://border.example.com/",
            "https://pay.example.com/pc/history",
            "https://pay.example.com/pc/history?keyword=milk&page=1")) {
            assertThat(BrowserEffects.productReadable(url)).as(url).isTrue();
        }
    }


    @Test
    @DisplayName("일반 도구는 구매 맡김용 동작을 직접 보낼 수 없다")
    void rejectsDelegatedEffectInOrdinaryActions() {
        assertThat(BrowserEffects.allows(SHOP, click("delegated"))).isFalse();
    }


    @Test
    @DisplayName("주문 목록과 일반 문서는 링크로 열고 그 화면에서 다음 쪽도 누른다")
    void opensAndClicksOnHistoryAndArticles() {
        ActTarget link = new ActTarget("e1", "link", "내역", false, "", null);
        for (String url : List.of(
            "https://pay.naver.com/pc/history",
            "https://pay.naver.com/pc/history?keyword=milk&page=1",
            "https://mc.coupang.com/ssr/desktop/order/list",
            "https://11st.co.kr/my11st/order/OrderList.tmall",
            "https://wikipedia.org/wiki/Point_(geometry)",
            "https://example.org/how-to-buy-a-house",
            "https://example.org/src/address.ts")) {
            assertThat(BrowserEffects.readable(url)).as(url).isTrue();
            assertThat(BrowserEffects.allows(SHOP, new ActStep("goto", link, null, null, url, true, false, false, "link:test"))).as(url).isTrue();
            assertThat(BrowserEffects.allows(url, new ActStep("click", BUTTON, null, null, null, true, false, true, "wide:test"))).as(url).isTrue();
        }
    }


    @Test
    @DisplayName("일반 검색은 허용하고 검증되지 않은 제출 효과는 거절한다")
    void onlyVerifiedSearch() {
        ActStep search = click("search:form");
        assertThat(BrowserEffects.allows(SHOP, search)).isTrue();
        assertThat(BrowserEffects.allows(SHOP, click(null))).isFalse();
        assertThat(BrowserEffects.allows(SHOP, click("submit:form"))).isFalse();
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


    @ParameterizedTest
    @CsvSource({
        "goto,link:a,true", "goto,checkout,true", "goto,details:a,false", "click,details:a,true", "click,search,true", "click,expand:a,true",
        "click,wide:a,true", "click,query:a,false", "click,Details:a,false", "type,query:a,true", "type,quantity:a,true", "type,option:a,false",
        "select,option:a,true", "select,details,false", "click,approved,false", "type,approved:a,false", "click,unknown:a,false", "click,'',false",
        "press,search,false"
    })
    @DisplayName("요소의 효과는 앞 낱말로 종류를 정하고, 모르는 낱말과 동작에 맞지 않는 종류는 막는다")
    void matchesEffectKindToAction(String action, String effect, boolean allowed) {
        assertThat(BrowserEffects.allows(SHOP, new ActStep(action, BUTTON, null, null, SHOP, true, false, true, effect))).isEqualTo(allowed);
    }
}
