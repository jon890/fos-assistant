package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로그인 탭에서 돌릴 화면 요약 식({@code browser/login-screen.js})과 그 답의 해석이다. 답은 페이지가 만든 값이라 정한 칸만, 정한 길이까지만
 * 옮긴다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LoginScreenScript {

    private static final int MAX_TEXTS = 150;
    private static final int TEXT_LENGTH = 200;
    /** 요소 200개와 그림 20개다. */
    private static final int MAX_ELEMENTS = 220;
    private static final int ELEMENT_LABEL = 80;
    private static final int MAX_FRAMES = 10;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TEMPLATE = load();


    private static String load() {
        try (InputStream in = LoginScreenScript.class.getResourceAsStream("/browser/login-screen.js")) {
            if (in == null) {
                throw new IllegalStateException("login screen script is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    private static String command(Map<String, Object> command) {
        return TEMPLATE.replace("__COMMAND__", JSON.writeValueAsString(command));
    }


    /** 판단 호출에 보일 화면 요약을 만드는 식이다(설계 「PR8 화면 요약」). */
    static final String DIGEST = command(Map.of("op", "digest"));


    /**
     * 조작 도구가 노리는 요소를 꼭 담는 화면 요약 식이다. {@code refs} 는 읽기 식의 요소 번호({@code e<N>})이고, 비었으면 {@link #DIGEST} 와 같다(설계
     * 「PR9 비서 도구 거절」).
     */
    static String digest(List<String> refs) {
        return refs.isEmpty() ? DIGEST : command(Map.of("op", "digest", "refs", List.copyOf(refs)));
    }


    /** 같은 문서의 같은 번호와 서명인 요소를 화면 안으로 옮기고, 그 가운데가 맨 위 요소일 때 좌표를 돌려주는 식이다. */
    static String locate(double origin, LoginScreenDigest.Element element) {
        return command(at("locate", origin, element));
    }


    /** 같은 문서의 같은 번호와 서명인 입력 칸에 넣은 표시를 남기고 초점을 주는 식이다. */
    static String focus(double origin, LoginScreenDigest.Element element) {
        return command(at("focus", origin, element));
    }


    /** 같은 문서의 같은 번호와 서명인 그림 요소를 화면 안으로 옮기고 문서 기준 좌표와 크기를 돌려주는 식이다. */
    static String box(double origin, LoginScreenDigest.Element element) {
        return command(at("box", origin, element));
    }


    /** 요소 하나를 다루는 명령이다. 이름표가 없어 type, name, id 로만 구분되는 칸도 번호가 밀리면 다른 칸으로 알아보게 서명의 칸을 모두 담는다. */
    private static Map<String, Object> at(String op, double origin, LoginScreenDigest.Element element) {
        return Map.of("op", op, "origin", origin, "n", element.n(), "tag", element.tag(), "label", element.label(), "type", element.type(), "name",
            element.name(), "id", element.id(), "autocomplete", element.autocomplete());
    }


    /** 그 번호의 입력 칸을 비우는 식이다. */
    static String clear(Collection<Integer> ns) {
        return command(Map.of("op", "clear", "ns", List.copyOf(ns)));
    }


    /**
     * 화면 요약 식의 답을 읽는다. 글과 요소는 정한 개수와 길이까지만 옮기고, 모양이 맞지 않는 줄은 버린다.
     *
     * @throws IllegalStateException 식이 예외로 끝났거나, 최상위 문서가 아니거나, 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static LoginScreenDigest digest(JsonNode result) {
        JsonNode value = LoginFormScript.value(result);
        if (!value.path("top").asBoolean(false) || !value.path("timeOrigin").isNumber() || !value.path("url").isString()
            || !value.path("texts").isArray() || !value.path("elements").isArray()) {
            throw new IllegalStateException("login screen script answered an unexpected shape");
        }
        List<LoginScreenDigest.Text> texts = new ArrayList<>();
        for (JsonNode row : value.path("texts")) {
            String text = cut(row.path("text").asString(""), TEXT_LENGTH);
            if (row.path("n").isInt() && !text.isEmpty() && texts.size() < MAX_TEXTS) {
                texts.add(new LoginScreenDigest.Text(row.path("n").asInt(), text, row.path("within").asInt(-1)));
            }
        }
        List<LoginScreenDigest.Element> elements = new ArrayList<>();
        for (JsonNode row : value.path("elements")) {
            if (row.path("n").isInt() && row.path("tag").isString() && elements.size() < MAX_ELEMENTS) {
                elements.add(new LoginScreenDigest.Element(row.path("n").asInt(), cut(row.path("tag").asString(), 20), cut(row.path("type").asString(""), 20),
                    cut(row.path("role").asString(""), 20), cut(row.path("label").asString(""), ELEMENT_LABEL), cut(row.path("autocomplete").asString(""), 40),
                    cut(row.path("name").asString(""), 40), cut(row.path("id").asString(""), 40), row.path("form").asInt(-1),
                    cut(row.path("href").asString(""), 253), row.path("disabled").asBoolean(false)));
            }
        }
        List<LoginScreenDigest.Frame> frames = new ArrayList<>();
        for (JsonNode row : value.path("frames")) {
            if (row.path("host").isString() && frames.size() < MAX_FRAMES) {
                frames.add(new LoginScreenDigest.Frame(cut(row.path("host").asString(), 253), row.path("width").asInt(0), row.path("height").asInt(0)));
            }
        }
        return new LoginScreenDigest(cut(value.path("url").asString(), 2_000), cut(value.path("title").asString(""), 200),
            value.path("timeOrigin").asDouble(), texts, elements, frames);
    }


    /** 요소 다루기 식의 답이다. {@code ok} 이면 {@code x}, {@code y} 가 누를 좌표다. */
    record Located(boolean ok, double x, double y) {
    }


    /** 요소 다루기 식의 답을 읽는다. 좌표가 없으면 {@code ok} 가 아니다. */
    static Located located(JsonNode result) {
        JsonNode value = LoginFormScript.value(result);
        boolean ok = value.path("top").asBoolean(false) && value.path("ok").asBoolean(false);
        return new Located(ok && value.path("x").isNumber() && value.path("y").isNumber(), value.path("x").asDouble(), value.path("y").asDouble());
    }


    /** 그림 요소의 문서 기준 좌표와 크기, 화면 크기다. 그림이 아니거나 문서가 바뀌었으면 {@code ok} 가 아니다. */
    record Box(boolean ok, double x, double y, double width, double height, double viewWidth, double viewHeight) {

        /** 화면 넓이의 절반보다 작은 그림인가. 크면 그림이 아닌 화면 전체를 보낼 수 있어 자르지 않는다(설계 DECISION52). */
        boolean small() {
            return ok && width > 0 && height > 0 && width * height < viewWidth * viewHeight / 2;
        }
    }


    /** 그림 위치 식의 답을 읽는다. */
    static Box box(JsonNode result) {
        JsonNode value = LoginFormScript.value(result);
        boolean ok = value.path("top").asBoolean(false) && value.path("ok").asBoolean(false) && value.path("width").isNumber();
        return new Box(ok, value.path("x").asDouble(), value.path("y").asDouble(), value.path("width").asDouble(), value.path("height").asDouble(),
            value.path("viewWidth").asDouble(), value.path("viewHeight").asDouble());
    }


    /** 초점 주기와 비우기 식의 답이 성공인가. */
    static boolean ok(JsonNode result) {
        JsonNode value = LoginFormScript.value(result);
        return value.path("top").asBoolean(false) && value.path("ok").asBoolean(false);
    }


    private static String cut(String text, int length) {
        String trimmed = text.strip();
        return trimmed.length() <= length ? trimmed : trimmed.substring(0, length);
    }
}
