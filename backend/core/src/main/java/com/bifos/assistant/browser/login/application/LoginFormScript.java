package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.LoginForm;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 탭에서 돌릴 로그인 판정 식({@code browser/login-form.js})과 그 답의 해석이다. 답은 페이지가 만든 값이라 정한 칸만 옮긴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LoginFormScript {

    /** 한 화면에서 받는 칸 수 상한이다. 넘으면 로그인 화면으로 보지 않는다. */
    static final int MAX_FIELDS = 40;
    private static final Set<String> KINDS = Set.of("username", "password", "code", "text");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TEMPLATE = load();
    /** {@code Runtime.evaluate} 에 넘길 판정 식이다. */
    static final String EXPRESSION = TEMPLATE.replace("__COMMAND__", "null");


    private static String load() {
        try (InputStream in = LoginFormScript.class.getResourceAsStream("/browser/login-form.js")) {
            if (in == null) {
                throw new IllegalStateException("login form script is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    /** 제출 감지가 값을 보내는 바인딩 이름이다. 감지를 건 격리 공간에만 연다. */
    static final String BINDING = "fosLoginSubmit";
    /** 제출 감지를 거는 식이다. 새 문서마다 다시 돈다. */
    static final String WATCH = command(Map.of("op", "watch", "binding", BINDING));


    /** 칸 하나에 초점을 주고 이미 있던 글을 고르는 식이다. 종류가 다르면 아무것도 하지 않는다. */
    static String focus(int n, String kind) {
        return command(Map.of("op", "focus", "n", n, "kind", kind));
    }


    /** 그 칸 양식의 제출 단추 가운데 좌표를 찾는 식이다. 단추가 없으면 그 칸에 초점을 주고 {@code enter} 를 돌려준다. */
    static String submit(int n) {
        return command(Map.of("op", "submit", "n", n));
    }


    /** 그 종류의 칸 값을 모두 비우는 식이다. */
    static String clear(Set<String> kinds) {
        return command(Map.of("op", "clear", "kinds", List.copyOf(kinds)));
    }


    private static String command(Map<String, Object> command) {
        return TEMPLATE.replace("__COMMAND__", JSON.writeValueAsString(command));
    }


    /**
     * {@code Runtime.evaluate} 의 답을 읽는다.
     *
     * @throws IllegalStateException 식이 예외로 끝났거나, 최상위 문서가 아니거나, 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static LoginForm parse(JsonNode result) {
        return parseValue(value(result));
    }


    /**
     * 판정 식이 돌려준 값을 읽는다. 브라우저 서비스의 {@code login.read} 가 돌려준 문서별 {@code form} 도 같은 모양이다.
     *
     * @throws IllegalStateException 최상위 문서가 아니거나 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static LoginForm parseValue(JsonNode value) {
        if (!value.isObject() || !value.path("top").asBoolean(false) || !value.path("timeOrigin").isNumber() || !value.path("fields").isArray()
            || value.path("fields").size() > MAX_FIELDS) {
            throw new IllegalStateException("login form script answered an unexpected shape");
        }
        List<LoginForm.Field> fields = new ArrayList<>();
        for (JsonNode row : value.path("fields")) {
            String kind = row.path("kind").asString("");
            if (!KINDS.contains(kind) || !row.path("n").isInt()) {
                throw new IllegalStateException("login form script answered an unknown field");
            }
            fields.add(new LoginForm.Field(row.path("n").asInt(), kind, row.path("empty").asBoolean(false), row.path("invalid").asBoolean(false)));
        }
        return new LoginForm(value.path("url").asString(""), value.path("timeOrigin").asDouble(), value.path("newPassword").asBoolean(false), fields);
    }


    /** 판정 식의 답에 우리가 칸에 넣은 표시가 있는가. 읽지 못하면 거짓이다. */
    static boolean marked(JsonNode result) {
        try {
            return value(result).path("marked").asBoolean(false);
        } catch (IllegalStateException ex) {
            return false;
        }
    }


    /** 명령 식의 답 값이다. */
    static JsonNode value(JsonNode result) {
        if (result == null || result.has("exceptionDetails") || !result.path("result").path("value").isObject()) {
            throw new IllegalStateException("login form script failed");
        }
        return result.path("result").path("value");
    }
}
