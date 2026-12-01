package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 탭 하나의 보이는 글과 누를 수 있는 요소다. {@link PageReadStatus#OK} 가 아니면 다른 칸이 비어 있다. 입력 칸의 값은 담지 않는다.
 *
 * @param site 탭 주소의 호스트. 전체 주소는 담지 않는다
 * @param elements 요소마다 {@code ref}, {@code kind}, {@code label} 과, 사람만 할 요소면 {@code human_only}, {@code reason}
 * @param document 문서 지문. 주소와 그 문서가 열린 시각의 SHA-256 이다. 모델에 주지 않는다. 승인 지문은 {@link #screen(List)} 다
 * @param shotUnsafe 사진을 찍으면 안 되는 화면인가. 비밀번호 칸이 아닌 비밀 칸에 값이 있거나 막는 사이트의 화면이 끼워져 있다. 값은 담지 않는다
 * @param image 화면 사진(JPEG)의 base64. 사진을 찍은 결과에만 있고 그때 글과 요소는 비어 있다
 * @param links 카드 없이 누를 수 있는 링크({@code free_click})의 번호에서 목적지 주소로. 모델에 주지 않는다. 카드 없는 누르기가 이 주소로 탭을
 * 옮긴다
 */
public record PageRead(
    PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
    boolean elementsTruncated, String document, boolean shotUnsafe, String image, Map<String, String> links) {


    private static final JsonMapper JSON = JsonMapper.builder().build();

    public PageRead {
        elements = List.copyOf(elements);
        links = Map.copyOf(links);
    }


    public PageRead(PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
        boolean elementsTruncated, String document) {
        this(status, site, title, text, textTruncated, elements, elementsTruncated, document, true, "", Map.of());
    }


    /** 그 번호의 요소다. */
    public Optional<Map<String, Object>> element(String ref) {
        return elements.stream().filter(each -> ref.equals(each.get("ref"))).findFirst();
    }


    /**
     * 그 번호 요소가 승인 때와 같은지 볼 값이다. 번호, 종류, 이름, 사람만 할 판정이고, 없으면 번호만이다. 꺼짐, 입력 종류, 입력값은 넣지 않아 글자를
     * 넣거나 그 때문에 단추가 켜져도 같다. 종류와 이름이 같은 요소가 화면에 여럿이면 앞 영역의 요소 수가 바뀔 때 이웃 요소가 그 번호로 밀려 와도
     * 구분되지 않으므로, 화면의 모든 요소의 같은 값을 더한다. 그 요소는 화면의 요소 목록이 그대로일 때만 같다.
     *
     * <p>켜고 끄는 대상은 켜짐 상태({@code checked})를 더한다. 승인한 뒤 사람이 바꾼 스위치를 누르면 끄려던 것을 켜기 때문이다. 화면 전체 요소의
     * 목록에는 켜짐 상태와 고른 선택지를 넣지 않는다. 앞 단계가 누른 체크 칸 하나로 뒤 단계가 멈추지 않게 한다.
     */
    public List<Object> identity(String ref) {
        Optional<Map<String, Object>> target = element(ref);
        if (target.isEmpty()) {
            return List.of(ref);
        }
        List<Object> row = new ArrayList<>(row(target.get()));
        if (Boolean.TRUE.equals(target.get().get("toggle"))) {
            row.add(String.valueOf(target.get().get("checked")));
        }
        long same = sameNames(target.get());
        return same > 1 ? List.of(row, elements.stream().map(PageRead::row).toList()) : row;
    }


    /**
     * 승인 때 화면({@code approved})의 그 번호 대상을 이 화면에서 다시 찾은 번호다(docs/features/profile-browser-sync/design.md 의 「두 번째
     * PR 한 카드 안에서 화면 구성이 바뀔 때」). 같은 문서인지는 부르는 쪽이 본다.
     *
     * <p>승인 때 종류와 이름이 같은 요소가 하나뿐이던 대상은 지금도 그 이름의 요소가 정확히 하나일 때 그 요소다. 앞 단계 때문에 다른 요소가 생기거나
     * 사라져 번호가 밀려도 찾는다. 이름이 같은 요소가 여럿이던 대상은 화면의 요소 목록이 승인 때와 같아야 한다. 몇 번째인지만으로는 이웃 상품의 단추를
     * 누를 수 있다. 어느 쪽이든 사람만 할 판정과 켜짐 상태가 승인 때와 같아야 한다.
     */
    public Optional<String> locate(PageRead approved, String ref) {
        Optional<Map<String, Object>> target = approved.element(ref);
        if (target.isEmpty()) {
            return Optional.empty();
        }
        if (approved.sameNames(target.get()) > 1) {
            return identity(ref).equals(approved.identity(ref)) ? Optional.of(ref) : Optional.empty();
        }
        List<Map<String, Object>> found = elements.stream().filter(each -> sameName(each, target.get())).toList();
        if (found.size() != 1) {
            return Optional.empty();
        }
        String now = String.valueOf(found.get(0).get("ref"));
        List<Object> mine = identity(now);
        List<Object> theirs = approved.identity(ref);
        // 번호는 밀릴 수 있으니 번호를 뺀 나머지(종류, 이름, 사람만 할 판정, 켜짐 상태)를 비교한다
        return mine.subList(1, mine.size()).equals(theirs.subList(1, theirs.size())) ? Optional.of(now) : Optional.empty();
    }


    private long sameNames(Map<String, Object> target) {
        return elements.stream().filter(each -> sameName(each, target)).count();
    }


    private static List<Object> row(Map<String, Object> element) {
        return List.of(element.get("ref"), element.get("kind"), element.get("label"), element.containsKey("human_only"));
    }


    private static boolean sameName(Map<String, Object> one, Map<String, Object> other) {
        return Objects.equals(one.get("kind"), other.get("kind")) && Objects.equals(one.get("label"), other.get("label"));
    }


    /**
     * 승인 지문이다. 문서 지문과, 승인할 단계의 대상 요소마다 {@link #identity(String)} 를 묶은 SHA-256 이다. 같은 문서에서 대상 요소가
     * 그대로면 다른 영역의 글이 바뀌어도 같고, 다른 페이지로 가거나 새로 고치거나 대상 요소가 바뀌면 달라진다(「PR3 화면 묶음 조작」). 카드의
     * {@code screen} 칸이 이 값이다.
     */
    public String screen(List<String> refs) {
        return Sha256.hex(document + "\n" + JSON.writeValueAsString(refs.stream().map(this::identity).toList()));
    }


    public static PageRead failed(PageReadStatus status) {
        return new PageRead(status, "", "", "", false, List.of(), false, "");
    }


    /** 그 사이트에서 찍은 화면 사진이다. */
    public static PageRead image(String site, String image) {
        return new PageRead(PageReadStatus.OK, site, "", "", false, List.of(), false, "", false, image, Map.of());
    }
}
