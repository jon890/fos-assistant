package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.shared.util.Sha256;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 탭 하나의 보이는 글과 누를 수 있는 요소다. {@link PageReadStatus#OK} 가 아니면 다른 칸이 비어 있다. 일반 글 칸의 값은 별도로 공개를 판정한다.
 *
 * @param site 탭 주소의 호스트. 전체 주소는 담지 않는다
 * @param elements 요소마다 {@code ref}, {@code kind}, {@code label} 과, 사람만 할 요소면 {@code human_only}, {@code reason}
 * @param document 문서 지문. 주소와 그 문서가 열린 시각의 SHA-256 이다. 모델에 주지 않는다. 승인 지문은 {@link #screen(List)} 다
 * @param paymentScreen 결제 제출 단추나 결제 수단과 인증 영역이 보여 사용자에게 넘겨야 하는 화면인가
 * @param authenticationRequired 본인이 승인하거나 추가 인증해야 하는 화면인가
 * @param paymentRule 결제 화면으로 본 규칙의 정해 둔 코드. 결제 화면이 아니거나 읽기 식이 알리지 않았으면 비어 있다. 모델에 주지 않는다
 * @param authenticationRule 본인 인증 화면으로 본 규칙의 정해 둔 코드. 인증 화면이 아니거나 읽기 식이 알리지 않았으면 비어 있다. 모델에 주지 않는다
 * @param image 화면 사진(JPEG)의 base64. 사진을 찍은 결과에만 있고 그때 글과 요소는 비어 있다
 * @param frames 승인한 구매의 탭에서 합쳐 읽은 끼워진 화면의 번호다. 요소 없이 글만 있는 화면도 든다. 모델에 주지 않는다
 */
public record PageRead(
    PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
    boolean elementsTruncated, String document, String image, boolean paymentScreen, boolean authenticationRequired,
    String paymentRule, String authenticationRule, List<String> frames) {


    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 쓰기가 아닌 누르기 링크의 목적지 칸이다. 서버가 옮기기에 쓰고 모델에는 주지 않는다({@link #modelElements()}). */
    public static final String HREF = "href";
    /** 일반 클릭의 역할과 주변 글, 동작 근거다. 서버에서만 같은 대상을 대조한다. */
    public static final String CLICK_KEY = "click_key";
    /** 다른 화면으로 가는 링크의 주소다. 번호와 이름이 같은 링크의 주소가 읽은 때와 달라졌는지 보고, 비서에게 줄 주소를 만드는 데 쓴다. 이 값 그대로는 모델에 주지 않는다. */
    public static final String DESTINATION = "destination";
    /** 입력 칸의 지금 값과 그 표시다. 글을 넣기만 해도 달라져 같은 요소인지 볼 때는 뺀다. */
    public static final Set<String> FIELD_VALUE_KEYS = Set.of("value", "value_truncated", "value_redacted", "value_empty", "value_withheld",
        "value_present", "shown_code");
    /** 사이트가 고칠 수 없는 칸에 띄운 인증번호나 앱에 넣을 코드다. 비서가 사용자에게 그대로 알려 준다(사용자 결정 2026-12-26). */
    public static final String SHOWN_CODE = "shown_code";
    /** 펼치기 요소의 읽은 때 aria-expanded 값이다. 모델에게는 주지 않는다. */
    public static final String EXPANDED = "expanded";
    /** 읽은 때 눌리는 자리였는가. 눌리지 않을 때만 거짓으로 있다. 모델에게만 알리고 같은 요소인지 대조하는 데는 쓰지 않는다. */
    public static final String PRESSABLE = "pressable";
    /** 눌리지 않은 까닭({@code covered}, {@code folded}, {@code disabled})이다. {@link #PRESSABLE} 과 함께만 있다. */
    public static final String BLOCKED_BY = "blocked_by";

    public PageRead {
        elements = List.copyOf(elements);
        frames = List.copyOf(frames);
    }


    public PageRead(PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
        boolean elementsTruncated, String document) {
        this(status, site, title, text, textTruncated, elements, elementsTruncated, document, "");
    }


    public PageRead(PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
        boolean elementsTruncated, String document, String image) {
        this(status, site, title, text, textTruncated, elements, elementsTruncated, document, image, false);
    }


    public PageRead(PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
        boolean elementsTruncated, String document, String image, boolean paymentScreen, boolean authenticationRequired) {
        this(status, site, title, text, textTruncated, elements, elementsTruncated, document, image, paymentScreen, authenticationRequired, "", "");
    }


    public PageRead(PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
        boolean elementsTruncated, String document, String image, boolean paymentScreen, boolean authenticationRequired,
        String paymentRule, String authenticationRule) {
        this(status, site, title, text, textTruncated, elements, elementsTruncated, document, image, paymentScreen, authenticationRequired,
            paymentRule, authenticationRule, List.of());
    }


    public PageRead(PageReadStatus status, String site, String title, String text, boolean textTruncated, List<Map<String, Object>> elements,
        boolean elementsTruncated, String document, String image, boolean paymentScreen) {
        this(status, site, title, text, textTruncated, elements, elementsTruncated, document, image, paymentScreen, false);
    }


    public List<Map<String, Object>> modelElements() {
        return modelElements(false, false, Set.of());
    }


    /** 사이트가 앱에 넣으라고 띄운 코드가 화면에 보이는가. 사람이 넣은 인증번호처럼 고칠 수 있는 칸의 값은 세지 않는다. */
    public boolean showsCode() {
        return elements.stream().anyMatch(PageRead::siteCode);
    }


    /** 사이트가 앱에 넣으라고 띄운 코드다. 없거나 서로 다른 코드가 둘 이상이라 어느 것인지 모르면 빈 값이다. */
    public Optional<String> codeForApp() {
        List<String> codes = elements.stream().filter(PageRead::siteCode).map(row -> (String)row.get(SHOWN_CODE)).distinct().toList();
        return codes.size() == 1 ? Optional.of(codes.getFirst()) : Optional.empty();
    }


    private static boolean siteCode(Map<String, Object> row) {
        return row.containsKey(SHOWN_CODE) && (Boolean.TRUE.equals(row.get("readonly")) || Boolean.TRUE.equals(row.get("disabled")));
    }


    /** 앱에 넣을 코드가 보이는 화면에서 비서가 누를 수 있는 요소들인가. 비밀 칸과 한 묶음이라 잠긴 단추는 사람이 누른다. */
    public boolean codeClickable(List<String> refs) {
        return showsCode() && refs.stream().allMatch(ref -> element(ref).filter(row -> !"locked".equals(row.get("effect"))).isPresent());
    }


    public boolean hasFieldValues() {
        return elements.stream().anyMatch(row -> row.containsKey("value"));
    }


    /**
     * 읽기 식과 서버가 모두 허용한 경우에만 일반 조작의 사람 몫 표시를 걷는다. 지금 읽기 식은 이름으로 결제 표시를 붙이지 않고 결제 화면의 위임 가능 표시도 없어,
     * 결제 예외는 구매하기 단추에 결제 표시를 붙이던 앞 버전의 브라우저 이미지와 함께 돌 때만 쓰인다.
     */
    public static boolean delegatable(Map<String, Object> row) {
        return Boolean.TRUE.equals(row.get("delegatable")) && !Boolean.TRUE.equals(row.get("disabled"))
            && (!Boolean.TRUE.equals(row.get("human_only")) || "payment".equals(row.get("reason")));
    }


    public List<Map<String, Object>> modelElements(boolean shopping, boolean anyClick, Set<String> allowedFields) {
        return elements.stream().map(each -> {
            Map<String, Object> copy = new LinkedHashMap<>(each);
            if (anyClick && pressed(each)) {
                copy.put("free_click", true);
            }
            if (shopping && delegatable(each)) {
                copy.remove("human_only");
                copy.remove("reason");
                copy.remove("free_click");
            }
            copy.remove("delegatable");
            copy.remove("effect");
            copy.remove(HREF);
            copy.remove(CLICK_KEY);
            copy.remove(DESTINATION);
            copy.remove(EXPANDED);
            if (!allowedFields.contains(copy.get("ref")) && copy.remove("value") != null) {
                copy.remove("value_truncated");
                copy.remove("value_redacted");
                copy.put("value_withheld", true);
                copy.put("value_present", true);
            }
            if ("select".equals(copy.get("kind")) && Boolean.TRUE.equals(copy.get("value_withheld"))) {
                copy.remove("selected");
            }
            return Collections.unmodifiableMap(copy);
        }).toList();
    }


    /** 비서가 {@code browser_page_act} 없이 단추와 링크를 모두 누르는 범위에서 누를 수 있는 요소인가. */
    public static boolean pressed(Map<String, Object> element) {
        return ("button".equals(element.get("kind")) || "link".equals(element.get("kind"))) && !Boolean.TRUE.equals(element.get("human_only"))
            && !Boolean.TRUE.equals(element.get("disabled"));
    }


    /**
     * 승인 조건과 일회 권한을 대조한 뒤에도 누를 결제 확정 단추인가. 결제 화면 안에서 판단이 고른 단추면 이름과 상관없이 받는다. 사람 몫 요소는 결제 확정류
     * ({@code payment})만 받고 비밀 칸과 키패드({@code secret})는 받지 않는다(사용자 결정 2026-12-15).
     */
    public boolean paymentConfirmation(String ref) {
        return element(ref).filter(row -> "button".equals(row.get("kind"))
            && !Boolean.TRUE.equals(row.get("disabled")) && !Boolean.TRUE.equals(row.get("toggle"))
            && (Boolean.TRUE.equals(row.get("human_only"))
                ? "payment".equals(row.get("reason"))
                : paymentScreen))
            .isPresent();
    }


    /** 이름이 같은 요소의 번호들이다. 하나도 없으면 그 글이 이름에 든 요소의 번호들이다. 대소문자와 이어진 공백은 가리지 않는다. */
    public List<String> refsNamed(String name) {
        String wanted = plain(name);
        List<String> same = refs(label -> label.equals(wanted));
        return same.isEmpty() ? refs(label -> label.contains(wanted)) : same;
    }


    private List<String> refs(Predicate<String> named) {
        return elements.stream().filter(each -> named.test(plain(String.valueOf(each.get("label"))))).map(each -> String.valueOf(each.get("ref"))).toList();
    }


    private static String plain(String name) {
        return name.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }


    /** 그 번호의 요소다. */
    public Optional<Map<String, Object>> element(String ref) {
        return elements.stream().filter(each -> ref.equals(each.get("ref"))).findFirst();
    }


    /**
     * 그 번호 요소가 승인 때와 같은지 볼 값이다. 번호, 종류, 이름, 사람만 할 판정, 켜고 끄는 요소면 켜짐 상태이고, 없으면 번호만이다. 꺼짐, 입력
     * 종류, 입력값은 넣지 않아 글자를 넣거나 그 때문에 단추가 켜져도 같다. 켜짐 상태를 넣어 승인한 뒤 사람이 스위치를 바꿨으면 다르다(profile-browser-sync
     * 설계 DECISION14). 켜짐 상태를 담지 않던 옛 카드의 켜고 끄는 대상은 달라 다시 승인받는다. 종류와 이름이 같은 요소가 화면에 여럿이면 앞 영역의 요소 수가 바뀔 때 이웃 요소가 그 번호로 밀려 와도 구분되지 않으므로,
     * 화면의 모든 요소의 같은 값을 더한다. 그 목록에는 켜짐 상태를 넣지 않아 앞 단계가 누른 체크 칸 하나로 멈추지 않는다.
     */
    public List<Object> identity(String ref) {
        Optional<Map<String, Object>> target = element(ref);
        if (target.isEmpty()) {
            return List.of(ref);
        }
        List<Object> row = new ArrayList<>(row(target.get()));
        if (Boolean.TRUE.equals(target.get().get("toggle"))) {
            // 켜고 끄는 대상만 켜짐 상태를 더한다. 다른 대상의 값은 그 전과 같아 배포 때 떠 있던 카드도 같은 화면이면 실행된다
            row.add(state(target.get()));
        }
        long same = elements.stream().filter(each -> sameName(each, target.get())).count();
        return same > 1 ? List.of(row, elements.stream().map(PageRead::row).toList()) : row;
    }


    /**
     * 그 번호 요소를 브라우저 서비스에 보낼 조작 대상 줄로 만든다. 서비스가 같은 요소인지 대조할 값이고 {@link #identity(String)} 가 쓰는 값과 같다. 종류와 이름이
     * 같은 요소가 화면에 여럿이면 화면 전체의 요소 줄을 함께 넣는다.
     */
    public Optional<BrowserScreenLink.ActTarget> target(String ref) {
        return element(ref).map(target -> {
            boolean several = elements.stream().filter(each -> sameName(each, target)).count() > 1;
            return new BrowserScreenLink.ActTarget(ref, String.valueOf(target.get("kind")), String.valueOf(target.get("label")),
                target.containsKey("human_only"), state(target), several ? elements.stream().map(PageRead::row).toList() : null, null,
                (String)target.get(EXPANDED));
        });
    }


    /** 일반 단일 클릭에만 현재 읽은 대상의 식별 근거를 붙인다. 이름이 같은 단추 수가 늘면 다시 찾지 않는다. */
    public BrowserScreenLink.ActTarget clickTarget(BrowserScreenLink.ActTarget target) {
        if (paymentScreen || authenticationRequired || target.human() || !"button".equals(target.kind()) || !"".equals(target.state())) {
            return target;
        }
        Map<String, Object> selected = element(target.ref()).orElseThrow();
        if (!(selected.get(CLICK_KEY) instanceof String key)) {
            return target;
        }
        var names = elements.stream().filter(each -> sameName(each, selected)).toList();
        if (names.stream().filter(each -> key.equals(each.get(CLICK_KEY))).count() != 1) {
            return target;
        }
        return new BrowserScreenLink.ActTarget(target.ref(), target.kind(), target.label(), target.human(), target.state(),
            target.rows(), new BrowserScreenLink.ClickMatch(key, names.size()), target.expanded());
    }


    /**
     * 승인 때 화면({@code this})의 그 번호 대상을 지금 화면({@code now})에서 다시 찾는다(profile-browser-sync 설계 DECISION23). 다른 문서면 찾지
     * 않는다. 승인 때 이름이 하나뿐이던 대상은 지금도 종류와 이름이 같은 요소가 정확히 하나이고 사람 몫 판정과 켜짐 상태가 같을 때 그 요소의 번호다.
     * 앞 단계 때문에 다른 요소가 생기거나 사라져 번호가 밀려도 찾는다. 이름이 같은 요소가 여럿이던 대상은 지금처럼 {@link #identity} 가 같을 때만
     * 그 번호다.
     */
    public Optional<String> locate(PageRead now, String ref) {
        Optional<Map<String, Object>> target = element(ref);
        if (target.isEmpty() || now.status() != PageReadStatus.OK || !now.document().equals(document)) {
            return Optional.empty();
        }
        if (elements.stream().filter(each -> sameName(each, target.get())).count() > 1) {
            return now.identity(ref).equals(identity(ref)) ? Optional.of(ref) : Optional.empty();
        }
        List<Map<String, Object>> found = now.elements().stream().filter(each -> sameName(each, target.get())).toList();
        if (found.size() != 1 || found.get(0).containsKey("human_only") != target.get().containsKey("human_only")
            || !state(found.get(0)).equals(state(target.get()))) {
            return Optional.empty();
        }
        String moved = String.valueOf(found.get(0).get("ref"));
        // 앞 단계 뒤에 다른 화면에만 남은 같은 이름의 요소는 그 대상이 아니다
        return frameOf(moved).equals(frameOf(ref)) ? Optional.of(moved) : Optional.empty();
    }


    /** 요소 번호에서 끼워진 화면의 번호 부분이다. 최상위 요소면 빈 글이다. */
    private static String frameOf(String ref) {
        return ref.substring(0, Math.max(0, ref.indexOf('e')));
    }


    /** 켜고 끄는 요소의 켜짐 상태다. 모르면 {@code unknown}, 켜고 끄는 요소가 아니면 빈 글이다. */
    private static Object state(Map<String, Object> element) {
        return Boolean.TRUE.equals(element.get("toggle")) ? element.getOrDefault("checked", "unknown") : "";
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
        return new PageRead(PageReadStatus.OK, site, "", "", false, List.of(), false, "", image);
    }
}
