package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.shared.util.Sha256;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * 로그인 판단에 보이는 화면 요약이다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」). 입력 칸의 값은 없다. 판단 답의 번호는 이
 * 요약의 글 덩어리와 요소 번호만 가리킨다. {@link #toString()} 은 화면 글을 내지 않는다.
 *
 * @param url 최상위 주소. 쿼리와 조각을 뺐다
 * @param timeOrigin 문서가 열린 시각. 문서가 새로 열리면 바뀐다
 * @param texts 보이는 글 덩어리
 * @param elements 보이는 누를 수 있는 요소와 입력 칸
 * @param frames 다른 출처의 보이는 끼워진 화면. 안은 읽지 않았다
 * @param inner 요소를 더한 같은 등록 도메인의 끼워진 화면(설계 「PR9 같은 등록 도메인의 끼워진 화면」). 요소의 {@code frame} 이 그 {@code index} 다
 */
public record LoginScreenDigest(String url, String title, double timeOrigin, List<Text> texts, List<Element> elements, List<Frame> frames,
    List<Inner> inner) {


    /** 넣은 값과 글자가 같은 부분을 바꾸는 글이다. */
    public static final String MASK = "[입력한 값]";
    private static final Set<String> TEXT_INPUTS = Set.of("", "text", "email", "tel");
    private static final Set<String> TYPED_INPUTS = Set.of("", "text", "email", "tel", "number", "password");
    private static final Set<String> BUTTON_INPUTS = Set.of("submit", "button", "image");
    /** 끼워진 화면 요소의 번호에 더하는 단위다. 판단 답은 번호만 고르므로 번호가 요약 전체에서 하나여야 한다. {@code n / FRAME_STEP} 이 화면 번호다. */
    public static final int FRAME_STEP = 1_000_000;
    /** 카드와 알림 줄에 보일 사이트 문구의 상한이다. */
    public static final int MAX_SITE_MESSAGE = 100;
    /** 카드에 보일 보안 질문 글의 글자 상한이다. 웹의 응답 검사가 받는 길이와 같다. */
    public static final int MAX_SCREEN_QUESTION = 200;

    public LoginScreenDigest {
        texts = List.copyOf(texts);
        elements = List.copyOf(elements);
        frames = List.copyOf(frames);
        inner = List.copyOf(inner);
    }


    /** 최상위 문서만 읽은 요약이다. */
    public LoginScreenDigest(String url, String title, double timeOrigin, List<Text> texts, List<Element> elements, List<Frame> frames) {
        this(url, title, timeOrigin, texts, elements, frames, List.of());
    }


    /** 판단 답 확인의 테스트처럼 글과 요소만 있는 요약이다. */
    public LoginScreenDigest(List<Text> texts, List<Element> elements) {
        this("", "", 0, texts, elements, List.of());
    }


    /**
     * 글 덩어리 하나다. {@code within} 은 그 글을 품은 가장 가까운 요소 번호이고 없으면 -1 이다. {@code frame} 은 글이 든 같은 등록 도메인 끼워진 화면의
     * 번호이고 최상위면 0 이다. 모델 입력에는 0 이 아닐 때만 보인다.
     */
    public record Text(int n, String text, int within, @JsonInclude(JsonInclude.Include.NON_DEFAULT) int frame,
        @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean dialog) {

        /** 창 글이 아닌 글 덩어리다. */
        public Text(int n, String text, int within, int frame) {
            this(n, text, within, frame, false);
        }


        public Text(int n, String text) {
            this(n, text, -1);
        }


        /** 최상위 문서의 글 덩어리다. */
        public Text(int n, String text, int within) {
            this(n, text, within, 0);
        }


        /** 끼워진 화면에서 읽은 글을 요약의 {@code order} 번째 글과 그 화면 번호로 옮긴 글이다. 품은 요소 번호도 그 화면의 번호로 옮긴다. */
        public Text in(int frameIndex, int order) {
            return new Text(order, text, within < 0 ? -1 : frameIndex * FRAME_STEP + within, frameIndex, dialog);
        }
    }

    /**
     * 요소 하나다. {@code tag} 는 소문자 태그, {@code type} 은 입력 칸과 단추의 소문자 {@code type} 이고 없으면 빈 글이다. {@code role} 은
     * {@code role} 속성이고 없으면 빈 글이다. {@code form} 은 그 문서 양식의 차례이고 양식 밖이면 -1, {@code href} 는 링크의 호스트이고 갈 곳이 없는 링크면 빈 글이다.
     * {@code frame} 은 요소가 든 같은 등록 도메인 끼워진 화면의 번호이고 최상위면 0 이다. 모델 입력에서 빈 속성과 최상위 화면 번호를 생략해 요약 한도 안에
     * 요소를 더 많이 보낸다. {@code pressable} 은 다른 요소에 덮이거나 접힌 곳 안에 있거나 꺼져 지금 눌리지 않을 때만 거짓이고, 눌리면 null 이다.
     * {@code checked} 는 체크 상자, 스위치, 라디오가 지금 켜졌는지이고 그 밖의 요소는 null 이다. {@code withheld} 는 이름이 본인 정보라
     * 브라우저가 가린 칸인지이고, 서버는 이름표 글 대신 이 표시를 본다.
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Element(int n, String tag, String type, String role, String label, String autocomplete, String name, String id, int form,
        String href, boolean disabled, @JsonInclude(JsonInclude.Include.NON_DEFAULT) int frame, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean pressable,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean checked, @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean withheld) {

        /** 가리지 않은 요소다. */
        public Element(int n, String tag, String type, String role, String label, String autocomplete, String name, String id, int form, String href,
            boolean disabled, int frame, Boolean pressable, Boolean checked) {
            this(n, tag, type, role, label, autocomplete, name, id, form, href, disabled, frame, pressable, checked, false);
        }


        /** 켜고 끄는 칸이 아닌 요소다. */
        public Element(int n, String tag, String type, String role, String label, String autocomplete, String name, String id, int form, String href,
            boolean disabled, int frame, Boolean pressable) {
            this(n, tag, type, role, label, autocomplete, name, id, form, href, disabled, frame, pressable, null, false);
        }


        /** 지금 눌리는 요소다. */
        public Element(int n, String tag, String type, String role, String label, String autocomplete, String name, String id, int form, String href,
            boolean disabled, int frame) {
            this(n, tag, type, role, label, autocomplete, name, id, form, href, disabled, frame, null);
        }


        public Element(int n, String tag, String type, String role, String label) {
            this(n, tag, type, role, label, "", "", "", -1, "", false);
        }


        /** 최상위 문서의 요소다. */
        public Element(int n, String tag, String type, String role, String label, String autocomplete, String name, String id, int form, String href,
            boolean disabled) {
            this(n, tag, type, role, label, autocomplete, name, id, form, href, disabled, 0);
        }


        /** 그 요소가 든 문서 안의 번호다. 화면 식이 요소를 다시 찾을 때 쓴다. */
        public int localN() {
            return n - frame * FRAME_STEP;
        }


        /** 끼워진 화면에서 읽은 요소를 그 화면 번호와 요약 번호로 옮긴 요소다. */
        public Element in(int frameIndex) {
            return new Element(frameIndex * FRAME_STEP + n, tag, type, role, label, autocomplete, name, id, form, href, disabled, frameIndex,
                pressable, checked, withheld);
        }


        /** 글자 칸(아이디 칸이 될 수 있는 종류)인가. */
        public boolean textInput() {
            return tag.equals("input") && TEXT_INPUTS.contains(type);
        }


        /** 그림 요소({@code img}, {@code canvas})인가. 그림 글자 보안문자를 자를 때만 쓴다(설계 「PR8b 카드가 받는 단계 넓히기」). */
        public boolean image() {
            return tag.equals("img") || tag.equals("canvas");
        }


        /** 비밀번호 칸인가. */
        public boolean password() {
            return tag.equals("input") && type.equals("password");
        }


        /** 단추 모양 요소인가. 링크는 들지 않는다. */
        public boolean button() {
            return tag.equals("button") || role.equals("button") || (tag.equals("input") && BUTTON_INPUTS.contains(type));
        }


        /** 링크인가. */
        public boolean link() {
            return tag.equals("a") || role.equals("link");
        }


        /** 입력 칸이거나 단추처럼 쓰는 요소인가. 그림과 다른 화면으로 가는 링크는 들지 않는다. 갈 곳이 없는 링크({@code href="#none"})는 단추처럼 쓰는 것이다. */
        public boolean control() {
            return !image() && (button() || !link() || href.isEmpty());
        }


        /** 체크 상자나 스위치인가. 유지 선택이 될 수 있는 모양이다(docs/features/browser/login-keep/design.md 의 「판단 결과」). */
        public boolean checkbox() {
            return (tag.equals("input") && type.equals("checkbox")) || role.equals("checkbox") || role.equals("switch");
        }
    }


    /** 다른 출처의 끼워진 화면 하나다. */
    public record Frame(String host, int width, int height) {
    }

    /**
     * 요소를 더한 같은 등록 도메인의 끼워진 화면 하나다. {@code frameId} 는 CDP 의 frame 번호, {@code url} 은 쿼리와 조각을 뺀 그 화면 주소,
     * {@code timeOrigin} 은 그 문서가 열린 시각이다. 모델 입력에는 번호와 호스트만 간다.
     */
    public record Inner(int index, String frameId, String url, double timeOrigin) {

        /** 그 화면의 호스트다. 소문자이고 끝의 점은 뗀다. */
        public String host() {
            return WebHosts.host(url).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
        }


        /** {@code https} 화면인가. */
        public boolean https() {
            return url != null && url.regionMatches(true, 0, "https://", 0, 8);
        }
    }

    /** 요소가 든 문서다. {@code frameId} 가 null 이면 최상위 문서이고, {@code timeOrigin} 은 그 문서가 열린 시각이다. */
    public record Doc(String frameId, double timeOrigin) {

        /** 최상위 문서인가. */
        public boolean top() {
            return frameId == null;
        }
    }


    /** 그 번호의 끼워진 화면이다. 최상위(0)이거나 없으면 빈 값이다. */
    public Optional<Inner> inner(int index) {
        return inner.stream().filter(each -> each.index() == index).findFirst();
    }


    /** 요소가 든 문서다. 끼워진 화면 목록에 없는 화면 번호면 빈 값이다. */
    public Optional<Doc> docOf(Element element) {
        if (element.frame() == 0) {
            return Optional.of(new Doc(null, timeOrigin));
        }
        return inner(element.frame()).map(each -> new Doc(each.frameId(), each.timeOrigin()));
    }


    /** 요소가 든 문서의 호스트다. 끼워진 화면 목록에 없으면 빈 글이다. */
    public String hostOf(Element element) {
        return element.frame() == 0 ? host() : inner(element.frame()).map(Inner::host).orElse("");
    }


    /** 최상위 호스트다. 소문자이고 끝의 점은 뗀다. */
    public String host() {
        return WebHosts.host(url).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }


    /** {@code https} 최상위 주소인가. */
    public boolean https() {
        return url != null && url.regionMatches(true, 0, "https://", 0, 8);
    }


    /** 그 번호의 요소다. */
    public Optional<Element> element(Integer n) {
        return n == null ? Optional.empty() : elements.stream().filter(element -> element.n() == n).findFirst();
    }


    /**
     * 이 화면 주소와 그 비밀번호 칸의 해시다. 브라우저 서비스의 제출 감지({@code login-form.ts} 의 {@code screenOf})가 같은 글로 만든 해시와 비교한다. 제출 감지는
     * 최상위 문서만 보므로 끼워진 화면의 칸이면 빈 값이다. 이름표와 속성이 모두 빈 칸은 다른 화면의 칸과 구분할 수 없어 빈 값이다.
     */
    public Optional<String> passwordScreen(Integer n) {
        return element(n).filter(element -> element.frame() == 0)
            .map(element -> String.join("\n", element.label(), element.name(), element.id(), element.autocomplete())).filter(field -> !field.isBlank())
            .map(field -> Sha256.hex(url + "\n" + field));
    }


    /** 최상위 문서에 있는 모든 비밀번호 칸의 {@link #passwordScreen} 이다. */
    public Set<String> passwordScreens() {
        return elements.stream().filter(element -> "password".equals(element.type())).map(element -> passwordScreen(element.n()))
            .flatMap(Optional::stream).collect(Collectors.toSet());
    }


    /** 보이는 비밀번호 칸 수다. */
    public long passwords() {
        return elements.stream().filter(Element::password).count();
    }


    /** 새 비밀번호 칸 표시가 있는가. 비밀번호 바꾸기와 가입 화면이다. */
    public boolean newPassword() {
        return elements.stream().anyMatch(element -> element.autocomplete().toLowerCase(Locale.ROOT).contains("new-password"));
    }


    /**
     * 요소의 서명이다. 태그, 종류, {@code name}, {@code id}, {@code autocomplete}, 이름표와, 같은 것끼리의 차례다. 멈춘 탭에서 판단한 요소를 새로 연
     * 로그인 탭에서 찾을 때 쓴다(설계 DECISION37).
     */
    public Map<Integer, String> signatures() {
        Map<String, Integer> seen = new HashMap<>();
        Map<Integer, String> signatures = new HashMap<>();
        for (Element element : elements) {
            String base = String.join("\n", element.tag(), element.type(), element.name(), element.id(), element.autocomplete(), element.label());
            // 끼워진 화면 요소는 그 화면 주소를 더해 최상위나 다른 화면의 같은 모양 요소와 섞이지 않게 한다. 최상위 요소의 서명은 그대로다
            if (element.frame() != 0) {
                base = base + "\n@" + inner(element.frame()).map(Inner::url).orElse("");
            }
            int order = seen.merge(base, 1, Integer::sum);
            signatures.put(element.n(), base + "\n" + order);
        }
        return signatures;
    }


    /** 서명이 같은 요소 번호다. 없으면 빈 값이다. 서명에 차례가 들어 있어 둘 이상 맞지 않는다. */
    public Optional<Integer> bySignature(String signature) {
        return signatures().entrySet().stream().filter(entry -> entry.getValue().equals(signature)).map(Map.Entry::getKey).findFirst();
    }


    /** 앞서 본 화면에 없던 입력 칸이 있는가. 무엇에 쓰는 칸인지는 보지 않는다. 새 칸이 로그인에 쓰이는지는 다시 하는 판단이 정한다. */
    public boolean hasNewInput(LoginScreenDigest before) {
        Map<String, Long> earlier = before.inputs();
        return inputs().entrySet().stream().anyMatch(each -> each.getValue() > earlier.getOrDefault(each.getKey(), 0L));
    }


    /**
     * 앞서 본 화면에서 고른 칸이 지금도 있는가. 고른 칸이 없으면 앞서 본 화면의 입력 칸을 모두 본다. 앞서 본 화면에 입력 칸이 없으면 참이다.
     *
     * @param chosen 앞서 본 화면의 요소 번호다. 입력 칸이 아닌 번호는 뺀다
     */
    public boolean keepsInputs(LoginScreenDigest before, List<Integer> chosen) {
        List<Element> wanted = before.elements.stream().filter(element -> typedInput(element) && chosen.contains(element.n())).toList();
        if (wanted.isEmpty()) {
            return covers(inputs(), before.inputs());
        }
        // 고른 칸은 이름과 id 가 없어도 다른 칸으로 바뀐 것을 알도록 라벨까지 본다
        return covers(counts(elements.stream().filter(LoginScreenDigest::typedInput).toList(), LoginScreenDigest::labeledKey),
            counts(wanted, LoginScreenDigest::labeledKey));
    }


    private static boolean covers(Map<String, Long> current, Map<String, Long> wanted) {
        return wanted.entrySet().stream().allMatch(each -> current.getOrDefault(each.getKey(), 0L) >= each.getValue());
    }


    /**
     * 앞서 본 화면의 그 번호 요소가 지금도 같은 번호의 같은 요소인가. 누를 곳과 그림은 요소 번호로 다시 찾으므로, 앞에 요소가 끼어들어 번호가 밀리면 거짓이다.
     * "다시 받기 (02:59)" 처럼 매초 바뀌는 글로 흔들리지 않게 글의 숫자는 빼고 비교한다. 앞서 본 화면에 없는 번호는 보지 않는다.
     */
    public boolean keepsElements(LoginScreenDigest before, List<Integer> numbers) {
        return numbers.stream().filter(Objects::nonNull)
            .allMatch(n -> before.element(n).map(found -> element(n).map(LoginScreenDigest::undigited).filter(undigited(found)::equals).isPresent())
                .orElse(true));
    }


    private static Element undigited(Element element) {
        return new Element(element.n(), element.tag(), element.type(), element.role(), element.label().replaceAll("\\d", ""), element.autocomplete(),
            element.name(), element.id(), element.form(), element.href().replaceAll("\\d", ""), element.disabled(), element.frame());
    }


    private static boolean typedInput(Element element) {
        return element.tag().equals("textarea") || (element.tag().equals("input") && TYPED_INPUTS.contains(element.type()));
    }


    /** 이 화면의 입력 칸마다의 수다. */
    private Map<String, Long> inputs() {
        return counts(elements.stream().filter(LoginScreenDigest::typedInput).toList(), LoginScreenDigest::inputKey);
    }


    private static Map<String, Long> counts(List<Element> inputs, Function<Element, String> key) {
        return inputs.stream().collect(Collectors.groupingBy(key, Collectors.counting()));
    }


    /** 이름이나 id 로 칸을 구분한다. 둘 다 없으면 종류가 같은 칸끼리 센다. 검색창처럼 안내 글이 계속 바뀌는 칸을 새 칸으로 세지 않으려고 라벨은 보지 않는다. */
    private static String inputKey(Element element) {
        return element.type() + "|" + element.frame() + "|" + (!element.name().isEmpty() ? "name:" + element.name() : "id:" + element.id());
    }


    /** {@link #inputKey} 에 더해, 이름과 id 가 모두 없는 칸은 숫자를 뺀 라벨로 구분한다. */
    private static String labeledKey(Element element) {
        return element.name().isEmpty() && element.id().isEmpty() ? inputKey(element) + "label:" + element.label().replaceAll("\\d", "") : inputKey(element);
    }


    /**
     * 화면의 글과 광고가 바뀌어도 그대로인 열쇠다. 주소, 문서 시각, 입력 칸만 본다. 지문이 계속 바뀌는 화면이 판단해도 될 만큼
     * 그려졌는지 정할 때 쓴다.
     */
    public String formPrint() {
        return url + "\n" + timeOrigin + "\n" + new TreeMap<>(inputs());
    }


    /**
     * 요약의 지문이다. 주소, 문서 시각, 끼워진 화면의 주소와 문서 시각, 숫자를 지운 글, 숫자를 지운 요소 서명, 눌리지 않는 칸과 단추({@link Element#control})의 서명, 켜진 칸의 서명으로 만든다. 남은 시간처럼 1초마다 바뀌는 숫자로 흔들리지 않는다. 같은 지문이면 판단을 다시
     * 부르지 않는다.
     */
    public String fingerprint() {
        StringBuilder all = new StringBuilder().append(url).append('\n').append(timeOrigin).append('\n');
        // 끼워진 화면만 다시 열리거나 옮겨 가도 지문이 바뀌게 그 화면의 주소와 문서 시각을 넣는다
        inner.forEach(each -> all.append(each.frameId()).append(' ').append(each.url()).append(' ').append(each.timeOrigin()).append('\n'));
        return print(all);
    }


    /** 문서가 열린 때와 끼워진 화면의 번호를 뺀 지문이다. 다른 탭이나 새로 고친 문서라도 주소와 글, 요소가 같으면 같다. */
    public String contentPrint() {
        StringBuilder all = new StringBuilder().append(url).append('\n');
        inner.forEach(each -> all.append(each.url()).append('\n'));
        return print(all);
    }


    private String print(StringBuilder all) {
        texts.forEach(text -> all.append(text.text().replaceAll("\\d", "")).append('\n'));
        // "다시 받기 (02:59)" 처럼 매초 바뀌는 단추 글로도 흔들리지 않게 서명에서도 숫자를 뺀다.
        Map<Integer, String> signatures = signatures();
        signatures.values().stream().map(signature -> signature.replaceAll("\\d", "")).sorted().forEach(signature -> all.append(signature).append('\n'));
        // 사용자가 탭을 열거나 창을 닫은 뒤에는 앞 판단을 다시 쓰지 않는다. 모두 눌리는 화면의 지문은 그대로다
        // 광고가 요소 번호를 밀어도 그대로이게 번호 대신 서명을 쓴다. 이름이 같은 단추는 서명 끝의 차례로 구분한다
        // 돌아가는 배너는 넘어갈 때마다 그림과 링크가 접혔다 보였다 하므로 칸과 단추만 본다
        elements.stream().filter(element -> Boolean.FALSE.equals(element.pressable()) && element.control()).map(element -> signatures.get(element.n()))
            .map(LoginScreenDigest::unnumbered).sorted().forEach(blocked -> all.append("blocked ").append(blocked).append('\n'));
        // 사람이 체크 상자나 스위치, 라디오를 켜고 끄면 앞 판단을 다시 쓰지 않는다. 이미 켜진 동의 항목은 판단이 답을 정하는 재료다
        elements.stream().filter(element -> Boolean.TRUE.equals(element.checked())).map(element -> signatures.get(element.n())).map(LoginScreenDigest::unnumbered)
            .sorted().forEach(checked -> all.append("checked ").append(checked).append('\n'));
        return Sha256.hex16(all.toString());
    }


    /** 서명 글에서 숫자를 뺀다. 이름이 같은 요소를 구분하는 끝의 차례는 둔다. */
    private static String unnumbered(String signature) {
        int order = signature.lastIndexOf('\n');
        return signature.substring(0, order).replaceAll("\\d", "") + signature.substring(order);
    }


    /**
     * 넣은 값과 글자가 같은 부분을 {@link #MASK} 로 바꾼 요약이다(스펙 REQ7). 주소와 링크 주소도 가린다. 빈 값은 보지 않는다. 모델에 보낼 때만 쓰고 지문과 요소
     * 찾기는 가리기 전 요약으로 한다.
     */
    public LoginScreenDigest masked(List<String> values) {
        // 한 값이 다른 값의 앞부분이면 짧은 값을 먼저 바꿔 긴 값의 나머지가 드러나지 않게 긴 값부터 바꾼다.
        List<String> held = values.stream().filter(value -> value != null && !value.isEmpty())
            .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        return held.isEmpty() ? this : masked(text -> mask(text, held));
    }


    /** @param hide 화면 글 하나에서 값을 가리는 것 */
    public LoginScreenDigest masked(UnaryOperator<String> hide) {
        List<Text> maskedTexts = texts.stream().map(text -> new Text(text.n(), hide.apply(text.text()), text.within(), text.frame(), text.dialog())).toList();
        List<Element> maskedElements = elements.stream()
            .map(element -> new Element(element.n(), element.tag(), element.type(), element.role(), hide.apply(element.label()), element.autocomplete(),
                element.name(), element.id(), element.form(), hide.apply(element.href()), element.disabled(), element.frame(), element.pressable(),
                element.checked(), element.withheld()))
            .toList();
        return new LoginScreenDigest(hide.apply(url), hide.apply(title), timeOrigin, maskedTexts, maskedElements, frames, inner);
    }


    /**
     * 브라우저 확인 창의 글을 {@code texts} 맨 앞에 {@code dialog} 글로 더한 요약이다(설계 「오류 창의 글을 모은다」 2). 나머지 글 덩어리의 번호는 그 뒤로 하나씩
     * 민다. 판단 답의 번호가 이 요약을 가리키므로 지문과 판단이 모두 이 요약으로 한다. 글이 없으면 그대로다.
     */
    public LoginScreenDigest withDialog(String message) {
        if (message == null || message.isBlank()) {
            return this;
        }
        List<Text> all = new ArrayList<>();
        all.add(new Text(0, message, -1, 0, true));
        texts.forEach(text -> all.add(new Text(text.n() + 1, text.text(), text.within(), text.frame(), text.dialog())));
        return new LoginScreenDigest(url, title, timeOrigin, all, elements, frames, inner);
    }


    /** {@code after} 에는 없는 이 요약의 글이다. 남은 시간처럼 숫자만 바뀐 글은 같은 글로 본다. */
    public List<Text> textsMissingIn(LoginScreenDigest after) {
        Set<String> shown = after.texts.stream().map(text -> text.text().replaceAll("\\d", "")).collect(Collectors.toSet());
        return texts.stream().filter(text -> !shown.contains(text.text().replaceAll("\\d", ""))).toList();
    }


    /**
     * 서버가 칸을 비우며 사라진 글({@code lost})을 맨 앞에 되살리고 번호를 차례로 다시 매긴 요약이다. 새로 생긴 글은 빼지 않는다. 그 틈에 도착한 거절
     * 안내일 수 있고, 칸을 채우라고만 하는 글은 판단이 까닭으로 보지 않는다. 판단 답의 번호가 이 요약을 가리키므로 지문과 판단이 모두 이 요약으로 한다. 요소와 칸은 지금 화면 그대로다.
     */
    public LoginScreenDigest beforeClear(List<Text> lost) {
        Set<String> shown = texts.stream().map(Text::text).collect(Collectors.toSet());
        List<Text> all = new ArrayList<>();
        lost.stream().filter(text -> !shown.contains(text.text()))
            .forEach(text -> all.add(new Text(all.size(), text.text(), -1, text.frame(), text.dialog())));
        texts.forEach(text -> all.add(new Text(all.size(), text.text(), text.within(), text.frame(), text.dialog())));
        return new LoginScreenDigest(url, title, timeOrigin, all, elements, frames, inner);
    }


    /** 그 번호의 글 덩어리다. 없으면 빈 값이다. */
    public Optional<Text> text(Integer n) {
        return n == null ? Optional.empty() : texts.stream().filter(text -> text.n() == n).findFirst();
    }


    /** 첫 창 글이다. 없으면 빈 값이다. */
    public Optional<Text> firstDialog() {
        return texts.stream().filter(Text::dialog).findFirst();
    }


    /** 로그에 남길 주소다. scheme, 호스트, 경로만 두고 쿼리, 조각, 사용자 정보는 뺀다. 읽지 못하면 빈 값이다. */
    public static String pathOnly(String url) {
        try {
            URI uri = URI.create(url == null ? "" : url);
            return uri.getHost() == null ? "" : uri.getScheme() + "://" + uri.getHost() + (uri.getRawPath() == null ? "" : uri.getRawPath());
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }


    /**
     * 로그에 남길 화면 모양이다. 글 없이 요소 종류의 개수만 센다(입력 칸, 그중 비밀번호 칸, 그림, 다른 출처 화면, 창 글). 판단이 칸을 놓쳤는지 로그로 알아보려는
     * 것이다.
     */
    public String shape() {
        long inputs = elements.stream().filter(element -> "input".equals(element.tag()) || "textarea".equals(element.tag())).count();
        long passwords = elements.stream().filter(element -> "password".equals(element.type())).count();
        long images = elements.stream().filter(element -> "img".equals(element.tag()) || "canvas".equals(element.tag())).count();
        boolean dialog = texts.stream().anyMatch(Text::dialog);
        return "inputs=" + inputs + "/passwords=" + passwords + "/images=" + images + "/frames=" + frames.size() + "/inner=" + inner.size()
            + "/dialog=" + dialog;
    }


    /**
     * 카드와 알림 줄에 보일 사이트 문구다(설계 「사이트 문구에서 넣은 값을 뺀다」). 줄바꿈을 지우고 100자에서 자른다. 쥔 값을 대소문자 구분 없이 찾아, 글에 들었으면
     * 넣은 값이 드러나지 않게 빈 값이다. 일부만 되풀이한 값은 찾지 못한다.
     *
     * @param values 그 진행 기록이 쥔 값(아이디, 비밀번호, 넣은 저장 아이디)
     */
    public static Optional<String> siteMessage(String text, List<String> values) {
        return shownText(text, values, MAX_SITE_MESSAGE);
    }


    /**
     * 카드에 보일 화면 글이다. {@link #siteMessage} 와 같이 줄바꿈을 지우고, 쥔 값이나 가린 표시가 든 글이면 빈 값이며, {@code max} 자에서 자른다.
     *
     * @param values 그 진행 기록이 쥔 값(아이디, 비밀번호, 넣은 저장 아이디)
     */
    public static Optional<String> shownText(String text, List<String> values, int max) {
        if (text == null) {
            return Optional.empty();
        }
        String line = text.replaceAll("\\s+", " ").strip();
        String lower = line.toLowerCase(Locale.ROOT);
        boolean held = line.contains(MASK) || values.stream().filter(value -> value != null && !value.isEmpty())
            .anyMatch(value -> lower.contains(value.toLowerCase(Locale.ROOT)));
        if (held || line.isEmpty()) {
            return Optional.empty();
        }
        if (line.length() <= max) {
            return Optional.of(line);
        }
        // 두 글자로 된 문자(이모지 등)의 가운데에서 자르지 않는다
        int end = Character.isLowSurrogate(line.charAt(max)) ? max - 1 : max;
        return Optional.of(line.substring(0, end));
    }


    /** 글 덩어리를 앞에서 그 개수만 남긴 요약이다. 크기 상한을 지킬 때 쓴다. */
    public LoginScreenDigest firstTexts(int count) {
        return count >= texts.size() ? this : new LoginScreenDigest(url, title, timeOrigin, texts.subList(0, Math.max(0, count)), elements, frames, inner);
    }


    private static String mask(String text, List<String> values) {
        String masked = text;
        for (String value : values) {
            masked = masked.replace(value, MASK);
        }
        return masked;
    }


    @Override
    public String toString() {
        return "LoginScreenDigest[texts=" + texts.size() + ", elements=" + elements.size() + ", inner=" + inner.size() + "]";
    }
}
