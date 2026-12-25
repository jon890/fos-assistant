package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.LinkAddress;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 읽기 결과의 요소에 비서가 답에 붙일 링크 주소를 단다(docs/features/browser/agent-browser/design.md 의 「링크 주소」). 원래 주소는 이 밖으로 내보내지 않는다.
 *
 * @param elements 모델에 줄 요소. 링크에 {@link #URL} 이나 {@link #URL_WITHHELD} 가 붙는다
 * @param truncated 상한을 넘어 주소를 붙이지 못한 링크가 있는가
 * @param chosen 주소를 붙인 요소의 번호. 먼저 줄 순서다
 */
public record PageLinks(List<Map<String, Object>> elements, boolean truncated, List<Object> chosen) {


    public static final String URL = "url";
    public static final String URL_WITHHELD = "url_withheld";
    /** 한 번 읽을 때 주는 주소 수의 상한이다. */
    static final int MAX_LINKS = 60;
    /** 주소를 뺐다는 표시({@code links_truncated})가 결과에서 차지하는 글자 수보다 크게 잡은 값이다. */
    private static final int TRUNCATED_CHARS = 40;

    /**
     * @param shown 모델에 줄 요소. {@link PageRead#modelElements} 의 결과다
     * @param found 이름으로 찾은 요소의 번호. 상한을 넘어도 이 요소의 주소를 먼저 준다
     */
    public static PageLinks of(ScreenRead screen, List<Map<String, Object>> shown, Collection<String> found) {
        PageRead read = screen.read();
        boolean closed = closed(read);
        boolean personal = LinkAddress.personalPage(screen.documentUrl());
        Map<Object, Optional<String>> addresses = new HashMap<>();
        for (Map<String, Object> element : read.elements()) {
            if (element.get(PageRead.DESTINATION) instanceof String destination) {
                addresses.put(element.get("ref"), closed || element.containsKey("human_only") ? Optional.empty() : LinkAddress.shareable(destination, personal));
            }
        }
        // 같은 주소는 찾은 요소와 이름이 긴 링크 하나에만 붙인다. 상품 카드의 사진 링크보다 상품명 링크가, 상단 메뉴보다 본문의 링크가 남는다
        Map<String, Object> owners = new LinkedHashMap<>();
        read.elements().stream().filter(each -> addresses.getOrDefault(each.get("ref"), Optional.empty()).isPresent())
            .sorted(Comparator.comparing((Map<String, Object> each) -> !found.contains(each.get("ref")))
                .thenComparing(each -> -String.valueOf(each.get("label")).length()))
            .forEach(each -> owners.putIfAbsent(addresses.get(each.get("ref")).orElseThrow(), each.get("ref")));
        List<Object> chosen = owners.values().stream().limit(MAX_LINKS).toList();
        List<Map<String, Object>> elements = shown.stream().map(each -> with(each, addresses.get(each.get("ref")), chosen)).toList();
        return new PageLinks(elements, owners.size() > MAX_LINKS, chosen);
    }


    /**
     * 결과가 길어 잘릴 때, 먼저 줄 순서의 뒤에서부터 주소를 뺀다. 주소보다 화면의 글과 요소 번호가 먼저다.
     *
     * @param over 결과에서 줄여야 할 글자 수
     */
    public PageLinks shortened(int over) {
        Map<Object, Object> urls = new HashMap<>();
        elements.stream().filter(each -> each.containsKey(URL)).forEach(each -> urls.put(each.get("ref"), each.get(URL)));
        Set<Object> dropped = new HashSet<>();
        int left = over + TRUNCATED_CHARS;
        for (Object ref : chosen.reversed()) {
            if (left > 0 && urls.containsKey(ref)) {
                dropped.add(ref);
                left -= urls.get(ref).toString().length();
            }
        }
        return dropped.isEmpty() ? this : new PageLinks(elements.stream().map(each -> dropped.contains(each.get("ref")) ? withoutUrl(each) : each).toList(), true, chosen);
    }


    /** 요소와, 주소를 다 붙이지 못했다는 표시를 결과에 넣는다. */
    public void putElements(Map<String, Object> body) {
        body.put("elements", elements);
        if (truncated) {
            body.put("links_truncated", true);
        }
    }


    private static Map<String, Object> withoutUrl(Map<String, Object> element) {
        Map<String, Object> copy = new LinkedHashMap<>(element);
        copy.remove(URL);
        return Collections.unmodifiableMap(copy);
    }


    /** 읽은 화면의 주소를 결과에 넣는다. 결제 화면과 본인 확인 화면의 주소는 주지 않는다. */
    public static void putScreen(Map<String, Object> body, ScreenRead screen) {
        if (closed(screen.read())) {
            body.put(URL_WITHHELD, true);
            return;
        }
        putAddress(body, screen.documentUrl());
    }


    /** 도착한 화면의 주소를 결과에 넣는다. 줄 수 없는 주소면 그 사실만 넣는다. */
    public static void putAddress(Map<String, Object> body, String address) {
        LinkAddress.shareable(address, LinkAddress.personalPage(address)).ifPresentOrElse(url -> body.put(URL, url), () -> body.put(URL_WITHHELD, true));
    }


    private static boolean closed(PageRead read) {
        return read.paymentScreen() || read.authenticationRequired();
    }


    private static Map<String, Object> with(Map<String, Object> element, Optional<String> address, Collection<Object> chosen) {
        if (address == null || (address.isPresent() && !chosen.contains(element.get("ref")))) {
            return element;
        }
        Map<String, Object> copy = new LinkedHashMap<>(element);
        address.ifPresentOrElse(url -> copy.put(URL, url), () -> copy.put(URL_WITHHELD, true));
        return Collections.unmodifiableMap(copy);
    }
}
