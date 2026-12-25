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
        "https://shop.example.com/profile/hong@gmail.com",
        "https://shop.example.com/profile/hong%40gmail.com",
        "https://shop.example.com/products/hong@example.co.kr",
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
        assertThat(LinkAddress.personalPage("https://shop.example.com/search?q=%EC%A3%BC%EB%AC%B8%EC%A0%9C%EC%9E%91")).isFalse();
        assertThat(LinkAddress.shareable(detail, true)).isEmpty();
        assertThat(LinkAddress.shareable(product, true)).contains(product);
    }


    @Test
    @DisplayName("상한보다 긴 주소는 자르지 않고 주지 않는다")
    void withholdsLongAddress() {
        assertThat(LinkAddress.shareable("https://shop.example.com/" + "cup-".repeat(LinkAddress.MAX_ADDRESS / 4) + "1234", false)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/article/202612240600001",
        "https://news.example.com/article/2026122409300012345",
        "https://shop.example.com/news/newsView.php?newsId=20261224001001",
        "https://shop.example.com/notice/202612240001",
        "https://shop.example.com/news/articleView.html?idxno=20261224001001",
        "https://shop.example.com/product/desk-lamp/12345/category/45/display/1/",
        "https://shop.example.com/news/politics/1234567",
        "https://shop.example.com/event/12345",
        "https://news.example.com/1234567",
        "https://shop.example.com/products?sort=price_asc&page=2",
        "https://shop.example.com/search?q=cup&sort=latest",
        "https://shop.example.com/category/gift-set",
        "https://shop.example.com/products/gift-card-holder",
        "https://shop.example.com/products/payback-card-wallet",
        "https://shop.example.com/products/certificate-frame-a4",
        "https://shop.example.com/products/apple-pay-card-case",
        "https://shop.example.com/products/%EC%9D%BC%EB%B3%B8%EC%9D%B8%EA%B8%B0-%EA%B0%84%EC%8B%9D-%EB%AA%A8%EC%9D%8C",
        "https://shop.example.com/products/%EA%B8%B0%EB%B3%B8%EC%9D%B8%ED%85%8C%EB%A6%AC%EC%96%B4-%EC%86%8C%ED%92%88",
        "https://news.example.com/%EC%9D%BC%EB%B3%B8%EC%9D%B8-%EA%B4%80%EA%B4%91%EA%B0%9D-%EA%B8%89%EC%A6%9D",
        "https://pay.co.kr/products/123",
        "https://m.shop.example.co.kr/products/123",
        "https://shop.example.com/event/payback/12345",
        "https://shop.example.com/certificate/12345",
        "https://shop.example.com/board/view/12345",
        "https://shop.example.com/abc/483920",
        "https://shop.example.com/x1/483920",
        "https://blog.example.com/myhome/223456789012",
        "https://blog.example.com/kim0512/223456789012",
        "https://product.example.com/detail/S000001234567",
        "https://news.example.com/article/202612240001i",
        "https://news.example.com/newsView/20261224501234",
        "https://news.example.com/view/AKR20261224001234001",
        "https://news.example.com/view/202612240001.html",
        "https://shop.example.com/products/samsung-galaxy-s24-ultra-12gb-256gb-5g",
        "https://shop.example.com/search?q=LG+27GP850+144Hz+1ms",
        "https://shop.example.com/search?q=LG%2027GP850%20144Hz%201ms",
        "https://shop.example.com/products/orderly-desk-organizer",
        "https://shop.example.com/category/delivery-food",
        "https://xn--9d0bm53a1xi.example.com/products/123",
        "https://xn--2n1bp39a0wfq1b.com/products/123",
        "https://shop.example.com/view.do?goodsNo=123456&cateCd=1001&page=12",
        "https://shop.example.com/view.do?product_no=12345&cate_no=123&page=12",
        "https://shop.example.com/products/1234?brandNo=1234&cateNo=1234",
        "https://shop.example.com/pd/pdr/SCR_PDR_0001?pdNo=1042894",
        "https://shop.example.com/board/100?postId=77",
        "https://shop.example.com/search?q=cup&category=123",
        "https://shop.example.com/category/123?brand=5",
        "https://shop.example.com/store/12345",
        "https://shop.example.com/product/desk-lamp/123/category/45/display/1/",
        "https://shop.example.com/goods/goodsDetail.do?goodsNo=A000000123456",
        "https://shop.example.com/news/articleView.html?idxno=123456",
        "https://shop.example.com/2026/12/24/best-mugs-of-2026",
        "https://shop.example.com/best-mugs-1234567",
        "https://shop.example.com/brand/nike",
        "https://shop.example.com/about",
        "https://shop.example.com/m/products/123",
        "https://shop.example.com/products/%EC%A3%BC%EB%AC%B8%EC%A0%9C%EC%9E%91-%EB%A8%B8%EA%B7%B8%EC%BB%B5"})
    @DisplayName("흔한 상품, 글, 검색, 분류 주소는 값이 여럿이거나 이름에 숫자가 많아도 그대로 준다")
    void keepsCommonAddress(String address) {
        assertThat(LinkAddress.shareable(address, false)).contains(address);
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/view.do?keyword=%EC%BB%B5&id=999",
        "https://shop.example.com/view.do?categoryNo=100&id=999",
        "https://shop.example.com/view.do?postcode=04524",
        "https://shop.example.com/store/12345?pid=999",
        "https://shop.example.com/board/100?id=77",
        "https://shop.example.com/category/123?x=5",
        "https://shop.example.com/search?q=cup&x=123",
        "https://shop.example.com/view.do;goodsNo=123",
        "https://shop.example.com/view.do#product=123",
        "https://shop.example.com/products/123;goodsNo=456",
        "https://shop.example.com/products/123#product=456",
        "https://shop.example.com/products/123/reviews?x=9",
        "https://shop.example.com/products/123?goodsNo=abcdefghijklmnopqrst"})
    @DisplayName("지운 값이 화면을 정할 수 있으면 분류나 검색어가 남아도 주소를 주지 않는다")
    void withholdsWhenDroppedValueChoosesPage(String address) {
        assertThat(LinkAddress.shareable(address, false)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/event/gift/AbC12345",
        "https://shop.example.com/event/invite-qkzpwxrt",
        "https://shop.example.com/event/invite-code-ab12c",
        "https://shop.example.com/pay/483920",
        "https://shop.example.com/payForm/483920",
        "https://shop.example.com/order/pay-confirm/483920",
        "https://shop.example.com/buy-now/483920",
        "https://shop.example.com/%EA%B2%B0%EC%A0%9C%ED%95%98%EA%B8%B0/483920",
        "https://shop.example.com/samsung-pay-ring/483920",
        "https://shop.example.com/easy-identity-check/483920",
        "https://shop.example.com/easy-identity-check-483920",
        "https://shop.example.com/mobile-pay",
        "https://shop.example.com/pay-form-qkzpwxrt",
        "https://shop.example.com/mobile-pay-result",
        "https://shop.example.com/cert-result-qkzpwxrt",
        "https://shop.example.com/samsung-pay-ring",
        "https://shop.example.com/blog/brand-identity-design",
        "https://shop.example.com/%EB%B3%B8%EC%9D%B8-%ED%99%95%EC%9D%B8/483920",
        "https://shop.example.com/%EB%B3%B8%EC%9D%B8_%ED%99%95%EC%9D%B8/483920",
        "https://shop.example.com/%EB%B3%B8%EC%9D%B8%20%ED%99%95%EC%9D%B8/483920",
        "https://pay.example.com/view/483920",
        "https://m.pay.example.com/view/483920",
        "https://m.pay.example.co.kr/view/483920",
        "https://m.order.example.com/view/483920",
        "https://m.cert.example.com/view/483920",
        "https://shop.example.com/cert/483920",
        "https://shop.example.com/member-cert/483920",
        "https://shop.example.com/ipin/483920",
        "https://shop.example.com/%EB%B3%B8%EC%9D%B8%ED%99%95%EC%9D%B8/483920",
        "https://cert.example.com/view/483920",
        "https://shop.example.com/store/reset-password-xk3f9",
        "https://shop.example.com/blog/confirm-email-xk3f9",
        "https://shop.example.com/posts/share-link-ab12c",
        "https://shop.example.com/event/gift-card-ab12c",
        "https://shop.example.com/products/gift-card-ab12c",
        "https://shop.example.com/products/reset-password-link",
        "https://shop.example.com/redeem/QKZPWX42",
        "https://shop.example.com/voucher/QKZPWX42",
        "https://shop.example.com/welcome/AbCdEf12",
        "https://shop.example.com/kim0512/483920",
        "https://shop.example.com/invite0512/223456789012",
        "https://shop.example.com/inquiry/483920",
        "https://shop.example.com/event/rsvp/483920",
        "https://shop.example.com/events/ticket/AB12CD34",
        "https://shop.example.com/event/coupon/AB12CD34",
        "https://event.example.com/rsvp/AbC12345",
        "https://news.example.com/optout/AbCd1234",
        "https://news.example.com/preferences/ab12cd34",
        "https://shop.example.com/qna/483920",
        "https://shop.example.com/shop/order-detail-483920",
        "https://shop.example.com/event/entry-pass/AbC12345",
        "https://shop.example.com/event/pass/483920",
        "https://shop.example.com/events/AbC12345",
        "https://event.example.com/pass/483920",
        "https://shop.example.com/join/abc123def",
        "https://shop.example.com/join/team/AbCdEfGh",
        "https://join.example.com/t/team/zt-abc123",
        "https://shop.example.com/o/gAbCdEfg",
        "https://meet.example.com/abc-defg-hij",
        "https://shop.example.com/recover/abc123def",
        "https://shop.example.com/recovery/483920",
        "https://shop.example.com/forgot/abc123",
        "https://shop.example.com/pwreset/483920",
        "https://shop.example.com/changepassword/abc123",
        "https://shop.example.com/pw/change/483920",
        "https://shop.example.com/emailverify/483920",
        "https://shop.example.com/email/change/483920",
        "https://shop.example.com/login/abc123def",
        "https://shop.example.com/signup/abc123def",
        "https://shop.example.com/services/T00000000/B00000000/abcdEFGHijklMNOPqrst",
        "https://shop.example.com/welcome/abc123def",
        "https://shop.example.com/team/AbCdEfGh",
        "https://shop.example.com/products/123#access_token=abc",
        "https://shop.example.com/s/abcdefgh"})
    @DisplayName("초대, 재설정, 확인, 로그인, 결제, 본인 확인 주소와 무엇의 코드인지 모르는 주소는 주지 않는다")
    void withholdsUnknownCode(String address) {
        assertThat(LinkAddress.shareable(address, false)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/history/20261224000123",
        "https://shop.example.com/pc/history/20261224000123",
        "https://shop.example.com/purchase/20261224000123",
        "https://shop.example.com/od/20261224000123",
        "https://shop.example.com/ord/detail/20261224000123",
        "https://shop.example.com/claim/detail/20261224000123",
        "https://shop.example.com/refund/20261224000123",
        "https://shop.example.com/guestorder/20261224000123",
        "https://shop.example.com/trace/20261224000123",
        "https://shop.example.com/view.do?itemNo=20261224000123",
        "https://shop.example.com/products/20261224-0001234",
        "https://shop.example.com/parcel/123456789012",
        "https://shop.example.com/acct/110123456789",
        "https://shop.example.com/customer/778899"})
    @DisplayName("주문, 배송, 계좌, 고객 번호와 상품 자리의 날짜로 시작하는 긴 번호는 주지 않는다")
    void withholdsOrderNumber(String address) {
        assertThat(LinkAddress.shareable(address, false)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/article/202612240600001",
        "https://shop.example.com/view.do?newsId=20261224001001",
        "https://shop.example.com/view.do?itemNo=771234567890",
        "https://shop.example.com/products/list/771234567890",
        "https://shop.example.com/products/771234567890",
        "https://shop.example.com/detail/771234567890"})
    @DisplayName("개인 화면에서는 상품 자리에 있어도 주문 번호처럼 긴 번호의 주소를 주지 않는다")
    void withholdsOrderNumberOnPersonalPage(String address) {
        assertThat(LinkAddress.shareable(address, true)).isEmpty();
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/pc/history",
        "https://shop.example.com/purchase/list",
        "https://shop.example.com/claim/list",
        "https://shop.example.com/%EC%A3%BC%EB%AC%B8/list",
        "https://shop.example.com/main.do?menu=%EC%A3%BC%EB%AC%B8",
        "https://shop.example.com/view.do?order=20261224001001",
        "https://shop.example.com/view.do?order=A1234567",
        "https://shop.example.com/view.do?orderNo=77",
        "https://shop.example.com/view.do?orderBy=latest&menu=orders",
        "https://shop.example.com/order/list?sort=latest",
        "https://shop.example.com/main.do?order=list",
        "https://shop.example.com/%ZZ"})
    @DisplayName("주문, 구매, 취소 내역과 뜻을 풀 수 없는 주소는 개인 화면으로 본다")
    void recognizesPersonalPage(String address) {
        assertThat(LinkAddress.personalPage(address)).isTrue();
    }


    @Test
    @DisplayName("추적 값과 뜻을 모르는 값이 붙은 상품과 기사 주소는 번호가 길고 확장자가 있어도 그 값만 지워 준다")
    void dropsValuesFromNumberedPath() {
        assertThat(LinkAddress.shareable("https://shop.example.com/item/1005006123456789.html?spm=a2g0o.home", false))
            .contains("https://shop.example.com/item/1005006123456789.html");
        assertThat(LinkAddress.shareable("https://news.example.com/article/001/0012345678?sid=104", false)).contains("https://news.example.com/article/001/0012345678");
    }


    @ParameterizedTest
    @ValueSource(strings = {
        "https://shop.example.com/category/45?order=price_asc",
        "https://shop.example.com/category/45?order=-price",
        "https://shop.example.com/category/45?order=2",
        "https://shop.example.com/search?q=cup&orderBy=latest",
        "https://shop.example.com/search?q=cup&order_by=price%20desc",
        "https://shop.example.com/category/45?sortOrder=low-price",
        "https://shop.example.com/category/45?ordering=newest",
        "https://shop.example.com/category/45?sort=order_count",
        "https://shop.example.com/category/45?sortBy=-delivery_fee",
        "https://shop.example.com/search?q=cup&freeDelivery=Y",
        "https://shop.example.com/search?q=cup&filter=free_delivery",
        "https://shop.example.com/search?q=cup&filter=free_delivery,in_stock",
        "https://shop.example.com/search?q=cup&freeDeliveryYn=Y",
        "https://shop.example.com/search?q=cup&free_delivery_only=true",
        "https://shop.example.com/search?q=cup&deliveryType=dawn",
        "https://shop.example.com/search?q=cup&channel=user"})
    @DisplayName("정렬하거나 배송 조건으로 좁힌 공개 목록은 개인 화면으로 보지 않아 상품 링크를 그대로 준다")
    void keepsSortedListPublic(String address) {
        assertThat(LinkAddress.personalPage(address)).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "https://shop.example.com/index?menu=orders",
        "https://shop.example.com/index?page=mypage",
        "https://shop.example.com/index?menu=delivery",
        "https://shop.example.com/index?menu=user",
        "https://shop.example.com/index?delivery=tracking",
        "https://shop.example.com/index?deliveryNo=483920",
        "https://shop.example.com/index?deliveryStatus=Y",
        "https://shop.example.com/index?delivery=list",
        "https://shop.example.com/index?delivery=status",
        "https://shop.example.com/index?todayDeliveryNo=483920",
        "https://shop.example.com/index?rocketDeliveryStatus=Y",
        "https://shop.example.com/today-delivery-list",
        "https://shop.example.com/overseas-delivery/list",
        "https://shop.example.com/index?sort=order_date",
        "https://shop.example.com/index?sort=-order_history",
        "https://shop.example.com/index?target=member",
        "https://shop.example.com/index?channel=user&menu=orders",
        "https://shop.example.com/freeDelivery/orders",
        "https://shop.example.com/index?sort=202612250001&orderNo=202612250001"})
    @DisplayName("정렬이나 배송 조건과 비슷해도 주문, 배송 조회, 계정 화면의 주소는 개인 화면으로 본다")
    void keepsPersonalScreens(String address) {
        assertThat(LinkAddress.personalPage(address)).isTrue();
    }


    @Test
    @DisplayName("사이트가 정렬 값을 아주 길게 이어 붙여도 오류 없이 판정한다")
    void readsVeryLongSortValue() {
        assertThat(LinkAddress.personalPage("https://shop.example.com/category/45?order=a" + "_a".repeat(200_000))).isFalse();
        assertThat(LinkAddress.personalPage("https://shop.example.com/category/45?sort=a" + "_a".repeat(200_000))).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "https://shop.example.com/search?q=cup&todayDelivery=Y",
        "https://shop.example.com/search?q=cup&freeDelivery=true",
        "https://shop.example.com/search?q=cup&dawnDelivery=1",
        "https://shop.example.com/search?q=cup&freeDelivery=",
        "https://shop.example.com/search?q=cup&todayDeliveryYn=N",
        "https://shop.example.com/search?q=cup&deliveryType=free_delivery"})
    @DisplayName("배송 조건 이름의 값이 켜고 끄는 값이거나 비었으면 상품 목록으로 본다")
    void keepsDeliveryConditionPublic(String address) {
        assertThat(LinkAddress.personalPage(address)).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "https://shop.example.com/index?todayDelivery=list",
        "https://shop.example.com/index?todayDelivery=LIST",
        "https://shop.example.com/index?today_delivery=detail",
        "https://shop.example.com/index?dawnDelivery=view",
        "https://shop.example.com/index?rocketDelivery=status",
        "https://shop.example.com/index?freeDeliveryYn=complete",
        "https://shop.example.com/index?freeDelivery=20261225001234",
        "https://shop.example.com/index?freeDelivery=A1234567",
        "https://shop.example.com/index?freeDelivery=orders",
        "https://shop.example.com/index#todayDelivery=list"})
    @DisplayName("배송 조건 이름이어도 값이 화면 이름이나 긴 번호면 개인 화면으로 본다")
    void recognizesDeliveryScreenByValue(String address) {
        assertThat(LinkAddress.personalPage(address)).isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "https://shop.example.com/category/45?orderBy=view",
        "https://shop.example.com/category/45?order_by=view",
        "https://shop.example.com/category/45?sortOrder=view",
        "https://shop.example.com/category/45?ordering=view",
        "https://shop.example.com/category/45#order=desc",
        "https://shop.example.com/category/45#orderBy=view",
        "https://shop.example.com/category/45#page=2&order=price_asc"})
    @DisplayName("정렬만 뜻하는 이름의 조회순과 # 뒤에 적은 정렬은 개인 화면으로 보지 않는다")
    void keepsViewOrderAndFragmentOrderPublic(String address) {
        assertThat(LinkAddress.personalPage(address)).isFalse();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "https://shop.example.com/index?order=view",
        "https://shop.example.com/index?orderType=view",
        "https://shop.example.com/index?orderBy=list",
        "https://shop.example.com/index?orderBy=detail",
        "https://shop.example.com/index?orderBy=20261225001234",
        "https://shop.example.com/index#order=view",
        "https://shop.example.com/index#order=20261225001234",
        "https://shop.example.com/#/order/123"})
    @DisplayName("주문 화면일 수 있는 이름과 값은 질의에 있든 # 뒤에 있든 개인 화면으로 본다")
    void recognizesOrderScreenByValue(String address) {
        assertThat(LinkAddress.personalPage(address)).isTrue();
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "https://shop.example.com/products/123#order=desc",
        "https://shop.example.com/products/123#orderBy=view",
        "https://shop.example.com/products/123#sort=price_asc"})
    @DisplayName("상품 주소의 # 뒤에 적은 정렬은 떼어도 같은 상품이라 떼고 준다")
    void dropsFragmentOrder(String address) {
        assertThat(LinkAddress.shareable(address, false)).contains("https://shop.example.com/products/123");
    }


    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "https://shop.example.com/category/45#order=desc",
        "https://shop.example.com/category/45#sort=price_asc",
        "https://shop.example.com/products/123#sort=order_date",
        "https://shop.example.com/products/123#sort=20261225001234",
        "https://shop.example.com/products/123#sort=price_asc&product=456",
        "https://shop.example.com/products/123#/order/123"})
    @DisplayName("# 뒤의 정렬을 떼면 다른 목록이 되거나, 정렬이 아닌 값이 함께 있으면 주소를 주지 않는다")
    void withholdsWhenFragmentOrderChoosesPage(String address) {
        assertThat(LinkAddress.shareable(address, false)).isEmpty();
    }
}
