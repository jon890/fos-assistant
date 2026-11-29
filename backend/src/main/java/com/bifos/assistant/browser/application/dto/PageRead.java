package com.bifos.assistant.browser.application.dto;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 탭 하나의 보이는 글과 누를 수 있는 요소다. {@link PageReadStatus#OK} 가 아니면 다른 칸이 비어 있다. 입력 칸의 값은 담지 않는다.
 *
 * @param site 탭 주소의 호스트. 전체 주소는 담지 않는다
 * @param elements 요소마다 {@code ref}, {@code kind}, {@code label} 과, 사람만 할 요소면 {@code human_only}, {@code reason}
 * @param screen 화면 지문. 주소와 요소 목록의 SHA-256 이다. 모델에 주지 않는다
 * @param secretFilled 비밀번호 칸이 아닌 비밀 칸에 값이 들어 있는가. 값은 담지 않는다. 사진을 찍지 않는 데만 쓴다
 * @param image 화면 사진(JPEG)의 base64. 사진을 찍은 결과에만 있고 그때 글과 요소는 비어 있다
 */
public record PageRead(
    PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
    boolean elementsTruncated, String screen, boolean secretFilled, String image) {

    public PageRead {
        elements = List.copyOf(elements);
    }


    public PageRead(PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
        boolean elementsTruncated, String screen) {
        this(status, site, title, text, textTruncated, elements, elementsTruncated, screen, false, "");
    }


    /** 그 번호의 요소다. */
    public Optional<Map<String, Object>> element(String ref) {
        return elements.stream().filter(each -> ref.equals(each.get("ref"))).findFirst();
    }


    public static PageRead failed(PageReadStatus status) {
        return new PageRead(status, "", "", "", false, List.of(), false, "");
    }


    /** 그 사이트에서 찍은 화면 사진이다. */
    public static PageRead image(String site, String image) {
        return new PageRead(PageReadStatus.OK, site, "", "", false, List.of(), false, "", false, image);
    }
}
