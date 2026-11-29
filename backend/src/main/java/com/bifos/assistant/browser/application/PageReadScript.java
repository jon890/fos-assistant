package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.shared.util.Sha256;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 탭에서 돌릴 읽기 식({@code browser/page-read.js})과 그 답의 해석이다. 답은 페이지가 만든 값이라 정한 칸만, 정한 길이까지 옮긴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PageReadScript {

    /** 모델에 줄 보이는 글의 글자 수 상한이다. */
    static final int MAX_TEXT = 20_000;
    /** 모델에 줄 요소 수의 상한이다. */
    static final int MAX_ELEMENTS = 150;
    private static final int MAX_LABEL = 80;
    private static final int MAX_TITLE = 300;
    private static final List<String> KINDS = List.of("link", "button", "input", "select", "textarea", "editor");
    /** 식이 문서 차례대로 매긴 요소 번호다. */
    private static final Pattern REF = Pattern.compile("^e[1-9][0-9]{0,3}$");
    private static final List<String> REASONS = List.of("secret", "payment", "publish", "delete", "account", "blocked");

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TEMPLATE = load();
    /** {@code Runtime.evaluate} 에 넘길 읽기 식이다. */
    static final String EXPRESSION = TEMPLATE.replace("__COMMAND__", "null");


    private static String load() {
        try (InputStream in = PageReadScript.class.getResourceAsStream("/browser/page-read.js")) {
            if (in == null) {
                throw new IllegalStateException("page read script is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                .replace("__MAX_TEXT__", String.valueOf(MAX_TEXT))
                .replace("__MAX_ELEMENTS__", String.valueOf(MAX_ELEMENTS));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    /**
     * 요소 하나를 누르거나(click) 글자를 넣도록 초점을 옮기는(focus) 식이다. 식은 요소를 같은 차례로 다시 세고, 종류와 이름이 다르거나 사람만 할
     * 요소면 아무것도 하지 않고 {@code ok: false} 를 돌려준다.
     */
    static String command(String ref, String op, String kind, String label) {
        Map<String, String> command = new LinkedHashMap<>();
        command.put("ref", ref);
        command.put("op", op);
        command.put("kind", kind);
        command.put("label", label);
        return TEMPLATE.replace("__COMMAND__", JSON.writeValueAsString(command));
    }


    /**
     * {@code Runtime.evaluate} 의 답을 읽는다.
     *
     * @throws IllegalStateException 식이 예외로 끝났거나 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static PageRead parse(JsonNode result, String site) {
        return parse(result, site, url -> true);
    }


    /**
     * {@link #parse(JsonNode, String)} 에 더해, 식이 돌 때의 {@code location.href} 가 {@code allowed} 를 지나지 않으면
     * {@link PageReadStatus#PAGE_CHANGED} 로 버린다. 탭 목록의 주소와 달리 페이지가 꾸미지 못한다.
     */
    static PageRead parse(JsonNode result, String site, Predicate<String> allowed) {
        if (result == null || result.has("exceptionDetails") || !result.path("result").path("value").isObject()) {
            throw new IllegalStateException("page read script failed");
        }
        JsonNode value = result.path("result").path("value");
        if (!allowed.test(value.path("url").asString(""))) {
            return PageRead.failed(PageReadStatus.PAGE_CHANGED);
        }
        List<Map<String, Object>> elements = new ArrayList<>();
        for (JsonNode row : value.path("elements")) {
            String kind = row.path("kind").asString("");
            String ref = row.path("ref").asString("");
            if (!KINDS.contains(kind) || !REF.matcher(ref).matches() || elements.size() >= MAX_ELEMENTS) {
                continue;
            }
            Map<String, Object> element = new LinkedHashMap<>();
            element.put("ref", ref);
            element.put("kind", kind);
            element.put("label", clip(row.path("label").asString(""), MAX_LABEL));
            if ("input".equals(kind)) {
                element.put("input_type", clip(row.path("input_type").asString("text"), 20));
            }
            if (row.path("disabled").asBoolean(false)) {
                element.put("disabled", true);
            }
            if (row.path("readonly").asBoolean(false)) {
                element.put("readonly", true);
            }
            String reason = row.path("reason").asString("");
            String href = "link".equals(kind) ? row.path("href").asString("") : "";
            if (!href.isEmpty() && !allowed.test(href)) {
                // 목적지가 공개 웹 주소가 아니거나 막는 사이트인 링크는 누르지 않고 사람에게 넘긴다. 목적지는 모델에 주지 않는다
                element.put("human_only", true);
                element.put("reason", "blocked");
            } else if (row.path("human_only").asBoolean(false)) {
                element.put("human_only", true);
                element.put("reason", REASONS.contains(reason) ? reason : "unclear");
            }
            elements.add(element);
        }
        String text = value.path("text").asString("");
        return new PageRead(PageReadStatus.OK, site, clip(value.path("title").asString(""), MAX_TITLE), clip(text, MAX_TEXT),
            value.path("text_truncated").asBoolean(false) || text.length() > MAX_TEXT, elements,
            value.path("elements_truncated").asBoolean(false), screen(value.path("url").asString(""), elements), shotUnsafe(value, allowed),
            "");
    }


    /**
     * 사진을 찍으면 안 되는 화면인가(「PR4 화면 사진」). 비밀 칸에 값이 있거나, 안을 볼 수 없는 끼워진 화면의 주소가 {@code allowed} 를
     * 지나지 않거나, 판정 칸이 없거나 잘렸으면 참이다. 사진은 끼워진 화면까지 담는다.
     */
    static boolean shotUnsafe(JsonNode value, Predicate<String> allowed) {
        JsonNode frames = value.path("frames");
        if (!value.path("secret_filled").isBoolean() || value.path("secret_filled").asBoolean() || !frames.isArray()
            || value.path("frames_truncated").asBoolean(true)) {
            return true;
        }
        for (JsonNode frame : frames) {
            if (!allowed.test(frame.asString(""))) {
                return true;
            }
        }
        return false;
    }


    /**
     * 화면 지문이다. 식이 돈 주소와 옮긴 요소마다 번호, 종류, 이름, 사람만 할 판정의 SHA-256 이다. 본문, 입력값, 꺼짐은 넣지 않아, 글자를 넣거나
     * 그 때문에 단추가 켜져도 바뀌지 않고 칸이나 단추가 생기거나 이름이 바뀌면 바뀐다(「PR3 화면 묶음 조작」).
     */
    static String screen(String url, List<Map<String, Object>> elements) {
        List<List<Object>> rows = elements.stream()
            .map(element -> List.of(element.get("ref"), element.get("kind"), element.get("label"), element.containsKey("human_only")))
            .toList();
        return Sha256.hex(url + "\n" + JSON.writeValueAsString(rows));
    }


    /**
     * 페이지가 준 글을 {@code max} 자(UTF-16 단위)까지 옮긴다. 이모지 같은 서로게이트 쌍이 상한에 걸리면 그 쌍 앞에서 자르고, 페이지 글에 원래
     * 있던 짝 없는 서로게이트는 U+FFFD 로 바꾼다. 짝 없는 서로게이트가 도구 답에 들어가면 Jackson 이 그 글자를 유니코드 이스케이프로 적고 Hermes 의 MCP
     * 클라이언트가 그 JSON 을 해석하지 못한다. 읽기 식도 같은 규칙으로 잘라, 요소 이름이 식이 다시 센 이름과 같게 남는다.
     */
    static String clip(String value, int max) {
        StringBuilder out = new StringBuilder(Math.min(value.length(), max));
        for (int i = 0; i < value.length() && out.length() < max; i++) {
            char c = value.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < value.length() && Character.isLowSurrogate(value.charAt(i + 1))) {
                if (out.length() + 2 > max) {
                    break;
                }
                out.append(c).append(value.charAt(++i));
            } else {
                out.append(Character.isSurrogate(c) ? '\uFFFD' : c);
            }
        }
        return out.toString();
    }
}
