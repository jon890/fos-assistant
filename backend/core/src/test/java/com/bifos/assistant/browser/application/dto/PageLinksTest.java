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
    @DisplayName("결제 화면에서는 링크와 화면의 주소를 모두 주지 않는다")
    void withholdsOnPaymentScreen() {
        assertThat(links(true, List.of(), link("e1", "가상 머그컵", PRODUCT)).elements().getFirst()).containsEntry("url_withheld", true).doesNotContainKey("url");

        Map<String, Object> body = new HashMap<>();
        PageLinks.putScreen(body, screen(true, List.of()));
        assertThat(body).isEqualTo(Map.of("url_withheld", true));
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
        return new ScreenRead("A1", new PageRead(PageReadStatus.OK, "shop.example.com", "검색", "", false, elements, false, "S1", true, "", payment, false),
            null, LIST, "1");
    }
}
