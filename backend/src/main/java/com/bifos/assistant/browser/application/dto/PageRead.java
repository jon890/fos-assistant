package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.shared.util.Sha256;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 탭 하나의 보이는 글과 누를 수 있는 요소다. {@link PageReadStatus#OK} 가 아니면 다른 칸이 비어 있다. 입력 칸의 값은 담지 않는다.
 *
 * @param site 탭 주소의 호스트. 전체 주소는 담지 않는다
 * @param elements 요소마다 {@code ref}, {@code kind}, {@code label} 과, 사람만 할 요소면 {@code human_only}, {@code reason}
 * @param screen 문서 지문. 주소와 그 문서가 열린 시각의 SHA-256 이다. 모델에 주지 않는다. 승인 지문은 {@link #screen(List)} 다
 * @param shotUnsafe 사진을 찍으면 안 되는 화면인가. 비밀번호 칸이 아닌 비밀 칸에 값이 있거나 막는 사이트의 화면이 끼워져 있다. 값은 담지 않는다
 * @param image 화면 사진(JPEG)의 base64. 사진을 찍은 결과에만 있고 그때 글과 요소는 비어 있다
 */
public record PageRead(
    PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
    boolean elementsTruncated, String screen, boolean shotUnsafe, String image) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    public PageRead {
        elements = List.copyOf(elements);
    }


    public PageRead(PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
        boolean elementsTruncated, String screen) {
        this(status, site, title, text, textTruncated, elements, elementsTruncated, screen, true, "");
    }


    /** 그 번호의 요소다. */
    public Optional<Map<String, Object>> element(String ref) {
        return elements.stream().filter(each -> ref.equals(each.get("ref"))).findFirst();
    }


    /**
     * 그 번호 요소의 번호, 종류, 이름, 사람만 할 판정이다. 없으면 번호만이다. 꺼짐, 입력 종류, 입력값은 넣지 않아 글자를 넣거나 그 때문에 단추가
     * 켜져도 같다.
     */
    public List<Object> identity(String ref) {
        return element(ref).<List<Object>>map(each -> List.of(ref, each.get("kind"), each.get("label"), each.containsKey("human_only")))
            .orElse(List.of(ref));
    }


    /**
     * 승인 지문이다. 문서 지문과, 승인할 단계의 대상 요소마다 {@link #identity(String)} 를 묶은 SHA-256 이다. 같은 문서에서 대상 요소가
     * 그대로면 다른 영역의 글이 바뀌어도 같고, 다른 페이지로 가거나 새로 고치거나 대상 요소가 바뀌면 달라진다(「PR3 화면 묶음 조작」).
     */
    public String screen(List<String> refs) {
        return Sha256.hex(screen + "\n" + JSON.writeValueAsString(refs.stream().map(this::identity).toList()));
    }


    public static PageRead failed(PageReadStatus status) {
        return new PageRead(status, "", "", "", false, List.of(), false, "");
    }


    /** 그 사이트에서 찍은 화면 사진이다. */
    public static PageRead image(String site, String image) {
        return new PageRead(PageReadStatus.OK, site, "", "", false, List.of(), false, "", false, image);
    }
}
