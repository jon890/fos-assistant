package com.bifos.assistant.browser.application.dto;

import java.util.List;
import java.util.Map;

/**
 * 탭 하나의 보이는 글과 누를 수 있는 요소다. {@link PageReadStatus#OK} 가 아니면 다른 칸이 비어 있다. 입력 칸의 값은 담지 않는다.
 *
 * @param site 탭 주소의 호스트. 전체 주소는 담지 않는다
 * @param elements 요소마다 {@code ref}, {@code kind}, {@code label} 과, 사람만 할 요소면 {@code human_only}, {@code reason}
 */
public record PageRead(
    PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
    boolean elementsTruncated) {

    public PageRead {
        elements = List.copyOf(elements);
    }


    public static PageRead failed(PageReadStatus status) {
        return new PageRead(status, "", "", "", false, List.of(), false);
    }
}
