package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.shared.util.Sha256;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 로그인 판단에 보이는 화면 요약이다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」). 입력 칸의 값은 없다. 판단 답의 번호는 이
 * 요약의 글 덩어리와 요소 번호만 가리킨다. {@link #toString()} 은 화면 글을 내지 않는다.
 *
 * @param url 최상위 주소. 쿼리와 조각을 뺐다
 * @param timeOrigin 문서가 열린 시각. 문서가 새로 열리면 바뀐다
 * @param texts 보이는 글 덩어리
 * @param elements 보이는 누를 수 있는 요소와 입력 칸
 * @param frames 다른 출처의 보이는 끼워진 화면. 안은 읽지 않았다
 */
public record LoginScreenDigest(String url, String title, double timeOrigin, List<Text> texts, List<Element> elements, List<Frame> frames) {


    /** 넣은 값과 글자가 같은 부분을 바꾸는 글이다. */
    public static final String MASK = "[입력한 값]";
    /** 이보다 짧은 값은 낱말 한가운데서 가리면 화면 글이 망가져, 앞뒤가 글자나 숫자가 아닐 때만 가린다. */
    private static final int SHORT_VALUE = 3;
    private static final Set<String> TEXT_INPUTS = Set.of("", "text", "email", "tel");
    private static final Set<String> BUTTON_INPUTS = Set.of("submit", "button", "image");

    public LoginScreenDigest {
        texts = List.copyOf(texts);
        elements = List.copyOf(elements);
        frames = List.copyOf(frames);
    }


    /** 판단 답 확인의 테스트처럼 글과 요소만 있는 요약이다. */
    public LoginScreenDigest(List<Text> texts, List<Element> elements) {
        this("", "", 0, texts, elements, List.of());
    }


    /** 글 덩어리 하나다. {@code within} 은 그 글을 품은 가장 가까운 요소 번호이고 없으면 -1 이다. */
    public record Text(int n, String text, int within) {

        public Text(int n, String text) {
            this(n, text, -1);
        }
    }

    /**
     * 요소 하나다. {@code tag} 는 소문자 태그, {@code type} 은 입력 칸과 단추의 소문자 {@code type} 이고 없으면 빈 글이다. {@code role} 은
     * {@code role} 속성이고 없으면 빈 글이다. {@code form} 은 그 문서 양식의 차례이고 양식 밖이면 -1, {@code href} 는 링크의 호스트다.
     */
    public record Element(int n, String tag, String type, String role, String label, String autocomplete, String name, String id, int form,
        String href, boolean disabled) {

        public Element(int n, String tag, String type, String role, String label) {
            this(n, tag, type, role, label, "", "", "", -1, "", false);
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
    }


    /** 다른 출처의 끼워진 화면 하나다. */
    public record Frame(String host, int width, int height) {
    }


    /** 최상위 호스트다. 소문자이고 끝의 점은 뗀다. */
    public String host() {
        return BlockedSites.host(url).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }


    /** {@code https} 최상위 주소인가. */
    public boolean https() {
        return url != null && url.regionMatches(true, 0, "https://", 0, 8);
    }


    /** 그 번호의 요소다. */
    public Optional<Element> element(Integer n) {
        return n == null ? Optional.empty() : elements.stream().filter(element -> element.n() == n).findFirst();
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
            int order = seen.merge(base, 1, Integer::sum);
            signatures.put(element.n(), base + "\n" + order);
        }
        return signatures;
    }


    /** 서명이 같은 요소 번호다. 없으면 빈 값이다. 서명에 차례가 들어 있어 둘 이상 맞지 않는다. */
    public Optional<Integer> bySignature(String signature) {
        return signatures().entrySet().stream().filter(entry -> entry.getValue().equals(signature)).map(Map.Entry::getKey).findFirst();
    }


    /**
     * 요약의 지문이다. 주소, 문서 시각, 숫자를 지운 글, 숫자를 지운 요소 서명으로 만든다. 남은 시간처럼 1초마다 바뀌는 숫자로 흔들리지 않는다. 같은 지문이면 판단을 다시
     * 부르지 않는다.
     */
    public String fingerprint() {
        StringBuilder all = new StringBuilder().append(url).append('\n').append(timeOrigin).append('\n');
        texts.forEach(text -> all.append(text.text().replaceAll("\\d", "")).append('\n'));
        // "다시 받기 (02:59)" 처럼 매초 바뀌는 단추 글로도 흔들리지 않게 서명에서도 숫자를 뺀다.
        signatures().values().stream().map(signature -> signature.replaceAll("\\d", "")).sorted().forEach(signature -> all.append(signature).append('\n'));
        return Sha256.hex16(all.toString());
    }


    /**
     * 넣은 값과 글자가 같은 부분을 {@link #MASK} 로 바꾼 요약이다(스펙 REQ7). 주소와 링크 주소도 가린다. 빈 값은 보지 않는다. 모델에 보낼 때만 쓰고 지문과 요소
     * 찾기는 가리기 전 요약으로 한다. 두 글자 이하의 값(짧은 그림 글자 등)은 낱말 단위로 맞을 때만 가린다.
     */
    public LoginScreenDigest masked(List<String> values) {
        // 한 값이 다른 값의 앞부분이면 짧은 값을 먼저 바꿔 긴 값의 나머지가 드러나지 않게 긴 값부터 바꾼다.
        List<String> held = values.stream().filter(value -> value != null && !value.isEmpty())
            .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        if (held.isEmpty()) {
            return this;
        }
        List<Text> maskedTexts = texts.stream().map(text -> new Text(text.n(), mask(text.text(), held), text.within())).toList();
        List<Element> maskedElements = elements.stream()
            .map(element -> new Element(element.n(), element.tag(), element.type(), element.role(), mask(element.label(), held), element.autocomplete(),
                element.name(), element.id(), element.form(), mask(element.href(), held), element.disabled()))
            .toList();
        return new LoginScreenDigest(mask(url, held), mask(title, held), timeOrigin, maskedTexts, maskedElements, frames);
    }


    /** 글 덩어리를 앞에서 그 개수만 남긴 요약이다. 크기 상한을 지킬 때 쓴다. */
    public LoginScreenDigest firstTexts(int count) {
        return count >= texts.size() ? this : new LoginScreenDigest(url, title, timeOrigin, texts.subList(0, Math.max(0, count)), elements, frames);
    }


    private static String mask(String text, List<String> values) {
        String masked = text;
        for (String value : values) {
            masked = value.length() >= SHORT_VALUE ? masked.replace(value, MASK)
                : masked.replaceAll("(?<![\\p{L}\\p{N}])" + Pattern.quote(value) + "(?![\\p{L}\\p{N}])", Matcher.quoteReplacement(MASK));
        }
        return masked;
    }


    @Override
    public String toString() {
        return "LoginScreenDigest[texts=" + texts.size() + ", elements=" + elements.size() + "]";
    }
}
