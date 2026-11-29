package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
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
    private static final List<String> KINDS = List.of("link", "button", "input", "select", "textarea");
    /** 식이 문서 차례대로 매긴 요소 번호다. */
    private static final Pattern REF = Pattern.compile("^e[1-9][0-9]{0,3}$");
    private static final List<String> REASONS = List.of("secret", "payment", "publish", "delete");

    /** {@code Runtime.evaluate} 에 넘길 식이다. */
    static final String EXPRESSION = load();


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
            String reason = row.path("reason").asString("");
            if (row.path("human_only").asBoolean(false)) {
                element.put("human_only", true);
                element.put("reason", REASONS.contains(reason) ? reason : "unclear");
            }
            elements.add(element);
        }
        String text = value.path("text").asString("");
        return new PageRead(PageReadStatus.OK, site, clip(value.path("title").asString(""), MAX_TITLE), clip(text, MAX_TEXT),
            value.path("text_truncated").asBoolean(false) || text.length() > MAX_TEXT, elements,
            value.path("elements_truncated").asBoolean(false));
    }


    private static String clip(String value, int max) {
        return value.length() > max ? value.substring(0, max) : value;
    }
}
