package com.bifos.assistant.browser.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 읽은 요소에 주소를 어떻게 다는지 본다(docs/features/browser/agent-browser/design.md 의 「링크 주소」). */
class PageLinksTest {
    private static final String LIST = "https://shop.example.com/search?q=cup";
    private static final String PRODUCT = "https://shop.example.com/products/123";


    @Test
    @DisplayName("같은 주소는 이름이 가장 긴 링크 하나에만 붙이고, 주지 못한 링크는 표시하며, 링크가 아닌 요소는 그대로 둔다")
    void addsEachAddressOnce() {
        PageLinks links = links(false, List.of(), link("e1", "사진", PRODUCT + "?utm_source=a"), link("e2", "가상 머그컵 350ml", PRODUCT),
            link("e3", "주문 내역", "https://shop.example.com/orders/77"), Map.of("ref", "e4", "kind", "button", "label", "담기"));

        assertThat(links.truncated()).isFalse();
        assertThat(links.elements().get(0)).doesNotContainKeys("url", "url_withheld");
        assertThat(links.elements().get(1)).containsEntry("url", PRODUCT);
        assertThat(links.elements().get(2)).containsEntry("url_withheld", true).doesNotContainKey("url");
        assertThat(links.elements().get(3)).isEqualTo(Map.of("ref", "e4", "kind", "button", "label", "담기"));
        assertThat(links.elements().toString()).doesNotContain("destination", "utm_source", "orders/77");
    }


    @Test
    @DisplayName("주소가 상한을 넘으면 잘렸다고 알리고, 이름으로 찾은 링크의 주소는 먼저 준다")
    void limitsAddresses() {
        int count = PageLinks.MAX_LINKS + 5;
        Map<String, Object>[] many = rows(count);
        String last = "e" + (count - 1);

        PageLinks plain = links(false, List.of(), many);
        PageLinks found = links(false, List.of(last), many);

        assertThat(plain.truncated()).isTrue();
        assertThat(plain.elements().stream().filter(each -> each.containsKey("url"))).hasSize(PageLinks.MAX_LINKS);
        assertThat(plain.elements().getLast()).doesNotContainKey("url");
        assertThat(found.elements().getLast()).containsKey("url");
    }


    @Test
    @DisplayName("결과가 길면 먼저 줄 순서의 뒤에서부터 필요한 만큼만 주소를 빼고, 요소는 남기고 잘렸다고 알린다")
    void dropsLastAddressesFirst() {
        PageLinks full = links(false, List.of("e9"), rows(10));
        PageLinks fitted = full.shortened(80);
        Map<String, Object> body = new HashMap<>();
        fitted.putElements(body);

        assertThat(body).containsEntry("links_truncated", true);
        assertThat(fitted.elements()).hasSize(10);
        assertThat(full.elements().toString().length() - fitted.elements().toString().length()).isGreaterThanOrEqualTo(80);
        assertThat(fitted.elements().getFirst()).containsKey("url");
        assertThat(fitted.elements().getLast()).as("찾은 링크").containsKey("url");
        assertThat(fitted.elements().get(8)).doesNotContainKeys("url", "url_withheld");
    }


    @Test
    @DisplayName("결제 화면에서는 링크와 화면의 주소를 모두 주지 않는다")
    void withholdsOnPaymentScreen() {
        assertThat(links(true, List.of(), link("e1", "가상 머그컵", PRODUCT)).elements().getFirst()).containsEntry("url_withheld", true).doesNotContainKey("url");

        Map<String, Object> body = new HashMap<>();
        PageLinks.putScreen(body, screen(true, List.of()));
        assertThat(body).isEqualTo(Map.of("url_withheld", true));
    }


    @Test
    @DisplayName("본인 확인 화면에서는 링크와 화면의 주소를 모두 주지 않는다")
    void withholdsOnAuthenticationScreen() {
        ScreenRead screen = screen(LIST, false, true, List.of(link("e1", "가상 머그컵", PRODUCT)));
        Map<String, Object> body = new HashMap<>();
        PageLinks.putScreen(body, screen);

        assertThat(PageLinks.of(screen, screen.read().modelElements(), List.of()).elements().getFirst()).containsEntry("url_withheld", true).doesNotContainKey("url");
        assertThat(body).isEqualTo(Map.of("url_withheld", true));
    }


    @Test
    @DisplayName("사람만 할 링크는 상품 주소여도 주지 않는다")
    void withholdsHumanOnlyLink() {
        Map<String, Object> human = new HashMap<>(link("e1", "바로 결제", PRODUCT));
        human.put("human_only", true);

        assertThat(links(false, List.of(), human).elements().getFirst()).containsEntry("url_withheld", true).doesNotContainKey("url");
    }


    @Test
    @DisplayName("주문 내역 화면에서는 상품 자리에 있어도 주문 번호처럼 긴 번호의 링크를 주지 않고, 다른 화면에서는 준다")
    void stricterOnPersonalPage() {
        String numbered = "https://shop.example.com/view.do?itemNo=771234567890";
        ScreenRead orders = screen("https://shop.example.com/pc/history", false, false, List.of(link("e1", "상세", numbered), link("e2", "가상 머그컵", PRODUCT)));

        List<Map<String, Object>> personal = PageLinks.of(orders, orders.read().modelElements(), List.of()).elements();

        assertThat(personal.get(0)).containsEntry("url_withheld", true).doesNotContainKey("url");
        assertThat(personal.get(1)).containsEntry("url", PRODUCT);
        assertThat(links(false, List.of(), link("e1", "상세", numbered)).elements().getFirst()).containsEntry("url", numbered);
    }


    @Test
    @DisplayName("연 화면이 개인 화면이면 그 주소의 긴 번호도 주지 않는다")
    void withholdsPersonalArrival() {
        Map<String, Object> body = new HashMap<>();
        PageLinks.putAddress(body, "https://shop.example.com/view.do?itemNo=771234567890&menu=orders");

        assertThat(body).isEqualTo(Map.of("url_withheld", true));
    }


    @Test
    @DisplayName("연 화면의 주소가 결제나 본인 확인 화면이면 번호가 든 주소를 주지 않는다")
    void withholdsClosedArrival() {
        for (String address : List.of("https://shop.example.com/pay/483920", "https://shop.example.com/cert/483920")) {
            Map<String, Object> body = new HashMap<>();
            PageLinks.putAddress(body, address);

            assertThat(body).as(address).isEqualTo(Map.of("url_withheld", true));
        }
    }


    @SuppressWarnings("unchecked")
    private static Map<String, Object>[] rows(int count) {
        return IntStream.range(0, count).mapToObj(at -> link("e" + at, "상품", "https://shop.example.com/products/" + (1000 + at))).toArray(Map[]::new);
    }


    private static Map<String, Object> link(String ref, String label, String address) {
        return Map.of("ref", ref, "kind", "link", "label", label, PageRead.DESTINATION, address);
    }


    @SafeVarargs
    private static PageLinks links(boolean payment, List<String> found, Map<String, Object>... elements) {
        ScreenRead screen = screen(payment, List.of(elements));
        return PageLinks.of(screen, screen.read().modelElements(), found);
    }


    private static ScreenRead screen(boolean payment, List<Map<String, Object>> elements) {
        return screen(LIST, payment, false, elements);
    }


    private static ScreenRead screen(String address, boolean payment, boolean authentication, List<Map<String, Object>> elements) {
        return new ScreenRead("A1", new PageRead(PageReadStatus.OK, "shop.example.com", "검색", "", false, elements, false, "S1", "", payment, authentication),
            null, address, "1");
    }
}
