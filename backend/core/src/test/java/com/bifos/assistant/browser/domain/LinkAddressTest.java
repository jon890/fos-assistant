package com.bifos.assistant.browser.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 비서에게 줄 주소에서 무엇을 남기고 지우고 막는지 본다(docs/features/browser/agent-browser/design.md 의 「링크 주소」). */
class LinkAddressTest {

    @ParameterizedTest
    @CsvSource(delimiter = ' ', value = {
        "https://shop.example.com/ https://shop.example.com/",
        "https://shop.example.com https://shop.example.com/",
        "https://shop.example.com/products/1234567 https://shop.example.com/products/1234567",
        "https://shop.example.com/goods/view.do?goodsNo=A000000123456 https://shop.example.com/goods/view.do?goodsNo=A000000123456",
        "https://shop.example.com/search?q=%EB%A8%B8%EA%B7%B8%EC%BB%B5&page=2 https://shop.example.com/search?q=%EB%A8%B8%EA%B7%B8%EC%BB%B5&page=2",
        "https://shop.example.com/dp/B0ABCD1234 https://shop.example.com/dp/B0ABCD1234",
        "https://news.example.com/article/001/0012345678 https://news.example.com/article/001/0012345678"})
    @DisplayName("상품 번호, 검색어, 쪽 번호가 든 공개 주소는 그대로 준다")
    void keepsPublicAddress(String address, String expected) {
        assertThat(LinkAddress.shareable(address, false)).contains(expected);
    }


    @ParameterizedTest
    @CsvSource(delimiter = ' ', value = {
        "https://shop.example.com/products/123?utm_source=mail&gclid=abc https://shop.example.com/products/123",
        "https://shop.example.com/view.do?goodsNo=123456&trackId=zz91&memberNo=778899 https://shop.example.com/view.do?goodsNo=123456",
        "https://shop.example.com/products/123;jsessionid=ABCDEF0123456789 https://shop.example.com/products/123",
        "https://shop.example.com/products/123?JSESSIONID=ABCDEF0123456789 https://shop.example.com/products/123",
        "https://shop.example.com/products/123?name=%ED%99%8D%EA%B8%B8%EB%8F%99#review https://shop.example.com/products/123",
        "https://shop.example.com/products/a_(b)_123 https://shop.example.com/products/a_%28b%29_123"})
    @DisplayName("추적 값과 세션 번호, 뜻을 모르는 값은 지우고 같은 화면을 가리키는 주소만 준다")
    void dropsUnknownValues(String address, String expected) {
        assertThat(LinkAddress.shareable(address, false)).contains(expected);
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/password/reset/123456",
        "https://shop.example.com/products/123?token=abc",
        "https://shop.example.com/products/123?access_token=abc",
        "https://files.example.com/products/123.pdf?X-Amz-Signature=abc&X-Amz-Expires=60",
        "https://shop.example.com/login/callback?code=abc",
        "https://shop.example.com/invite/abc123",
        "https://docs.example.com/d/1aB2cD3eF4gH5iJ6kL7m/edit",
        "https://docs.example.com/9f1b7c52-3d4e-4a5b-8c6d-7e8f9a0b1c2d",
        "https://user:pw@shop.example.com/products/123",
        "https://shop.example.com/#/orders/123",
        "https://shop.example.com/go/https%3A%2F%2Fother.example.com%2F1234",
        "https://shop.example.com/products/%2561bc123",
        "https://shop.example.com/products/%E0%A4%A"})
    @DisplayName("주소 자체가 권한이거나 값을 확인할 수 없는 주소는 주지 않는다")
    void withholdsCredentialAddress(String address) {
        assertThat(LinkAddress.shareable(address, false)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/orders/20261224000123",
        "https://shop.example.com/myOrderDetail/123",
        "https://order.shop.example.com/detail/123456",
        "https://shop.example.com/mypage",
        "https://shop.example.com/%EC%A3%BC%EB%AC%B8/123",
        "https://shop.example.com/products/010-1234-5678",
        "https://shop.example.com/search?q=010-1234-5678",
        "https://shop.example.com/search?q=dad%40example.com"})
    @DisplayName("주문 번호, 계정, 전화번호, 이메일이 놓이는 주소는 주지 않는다")
    void withholdsPersonalAddress(String address) {
        assertThat(LinkAddress.shareable(address, false)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {"https://shop.example.com/view.do?no=123", "https://shop.example.com/view?id=123", "https://shop.example.com/list?page=2&x=1"})
    @DisplayName("지운 값 때문에 다른 화면이 될 수 있으면 주소를 주지 않는다")
    void withholdsWhenPageMayChange(String address) {
        assertThat(LinkAddress.shareable(address, false)).isEmpty();
    }


    @Test
    @DisplayName("주문 내역 화면에서는 상품이라는 근거가 없는 긴 번호의 주소를 주지 않고 상품 주소는 준다")
    void stricterOnPersonalPage() {
        String detail = "https://shop.example.com/detail/20261224000123";
        String product = "https://shop.example.com/products/20261224";

        assertThat(LinkAddress.personalPage("https://shop.example.com/my/orders")).isTrue();
        assertThat(LinkAddress.personalPage("https://shop.example.com/search?q=cup")).isFalse();
        assertThat(LinkAddress.shareable(detail, true)).isEmpty();
        assertThat(LinkAddress.shareable(product, true)).contains(product);
    }


    @Test
    @DisplayName("상한보다 긴 주소는 자르지 않고 주지 않는다")
    void withholdsLongAddress() {
        assertThat(LinkAddress.shareable("https://shop.example.com/" + "cup-".repeat(LinkAddress.MAX_ADDRESS / 4) + "1234", false)).isEmpty();
    }
}
