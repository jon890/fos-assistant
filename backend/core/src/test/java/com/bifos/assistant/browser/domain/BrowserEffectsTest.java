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
        for (String page : List.of("주문하기", "결제하기", "주문서작성", "orderSheet", "purchaseOrder", "placeOrder", "payconfirm", "buyNow",
            "paymentForm", "order_form", "checkoutPage", "Checkout.html")) {
            assertThat(BrowserEffects.readable(SHOP + page)).as(page).isFalse();
        }
        assertThat(BrowserEffects.readable("https://checkout.example.com/")).isFalse();
        assertThat(BrowserEffects.readable("https://pay.example.com/")).isFalse();
        assertThat(BrowserEffects.readable("https://border.example.com/")).isTrue();
    }


    @Test
    @DisplayName("앞뒤에 다른 말이나 구분자가 붙은 주문서와 결제 실행 주소도 링크 이동과 화면 조작을 막는다")
    void blocksCheckoutVariants() {
        ActTarget link = new ActTarget("e1", "link", "계속", false, "", null);
        for (String url : List.of(
            "https://shop.example.org/onestepcheckout/",
            "https://shop.example.org/onepagecheckout",
            "https://shop.example.org/checkoutv2",
            "https://shop.example.org/paymentmethods",
            "https://shop.example.org/order_draw_sheet",
            "https://shop.example.org/order-draw-sheet",
            "https://shop.example.org/checkouts/cn/xyz",
            "https://shop.example.org/12345/checkouts/abc",
            "https://shop.example.org/payments/new",
            "https://pay.naver.com/pc/history?pay=1",
            "https://pay.naver.com/pc/history/submit",
            "https://pay.checkout.example.com/pc/history",
            "https://paypal.com/checkoutnow",
            "https://buy.11st.co.kr/order/OrderDrawSheet.tmall")) {
            assertThat(BrowserEffects.readable(url)).as(url).isFalse();
            assertThat(BrowserEffects.allows(SHOP, new ActStep("goto", link, null, null, url, true, false, false, "link:test"))).as(url).isFalse();
            assertThat(BrowserEffects.allows(url, click("approved"))).as(url).isFalse();
            assertThat(BrowserEffects.allows(url, click("write"))).as(url).isFalse();
        }
    }


    @Test
    @DisplayName("주문서 이동은 같은 출처 또는 네이버페이 주문서만 받고 결제나 다른 호스트와 인자를 거절한다")
    void verifiesOrderSheet() {
        assertThat(BrowserEffects.orderSheet(SHOP + "product", SHOP + "checkout")).isTrue();
        String sheet = "https://orders.pay.naver.com/ordersheet/seller/00000000-0000-4000-8000-000000000123";
        assertThat(BrowserEffects.orderSheet(SHOP, sheet)).isTrue();
        assertThat(BrowserEffects.readable(sheet)).isFalse();
        assertThat(BrowserEffects.orderSheet(SHOP, sheet.replace("seller/", ""))).isTrue();
        for (String segment : List.of("submit", "confirm", "payment", "pay", "charge", "buy")) {
            assertThat(BrowserEffects.orderSheet(SHOP, "https://orders.pay.naver.com/ordersheet/seller/" + segment)).isFalse();
            assertThat(BrowserEffects.orderSheet(SHOP, "https://orders.pay.naver.com/ordersheet/" + segment)).isFalse();
        }
        for (String url : List.of(sheet + "/submit", sheet + "?pay", sheet + "#confirm", sheet.replace("seller/", "other/"),
            sheet.replace("naver.com", "naver.com.example.test"), sheet.replace("orders.", "user@orders."), SHOP + "checkout/submit", SHOP + "checkout?confirm=true", SHOP + "pay",
            "https://other.example.test/checkout", "http://shop.example.test/checkout", SHOP + "checkout#pay")) {
            assertThat(BrowserEffects.orderSheet(SHOP, url)).as(url).isFalse();
        }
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
    @DisplayName("상품 경로의 낱말 일부와 검색어, 로그인 뒤 돌아갈 주소는 읽고 제출 경로와 쿼리 키는 거절한다")
    void checksOnlyActionNames() {
        for (String page : List.of("주문내역", "포인트몰", "인증샷-후기", "wiki/Border", "endpoints.html", "usb-c-charger", "?query=쿠폰", "?next=%2Forder", "buying",
            "order", "address", "purchase", "coupon", "shipping", "confirm", "submit", "verify", "item?confirm=true", "#/order")) {
            assertThat(BrowserEffects.readable(SHOP + page)).as(page).isTrue();
        }
        for (String page : List.of("order/submit", "item?submit_order=true", "item?%70ay=1", "%2573ubmit", "#/order/sheet")) {
            assertThat(BrowserEffects.readable(SHOP + page)).as(page).isFalse();
        }
    }


    @Test
    @DisplayName("검색으로 표시한 스크립트 단추와 폼 전송, 주문서와 결제 화면의 조작은 거절한다")
    void onlyVerifiedSearch() {
        ActStep search = click("search:form");
        assertThat(BrowserEffects.allows(SHOP, search)).isTrue();
        assertThat(BrowserEffects.allows(SHOP, click(null))).isFalse();
        assertThat(BrowserEffects.allows(SHOP, click("submit:form"))).isFalse();
        for (String page : List.of("order/confirm", "checkout/coupon", "payment", "pay", "order/%73ubmit", "주문서", "결제")) {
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
