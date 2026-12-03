package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import com.bifos.assistant.browser.login.domain.ProviderButton;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로그인 탭에서 돌릴 승인 읽기 식({@code browser/login-screen.js})과 그 답의 해석이다. 답은 페이지가 만든 값이라 정한 칸만, 정한 길이까지만
 * 옮긴다(docs/features/browser/in-chat-login/design.md 의 「PR6 승인 화면 읽기」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LoginScreenScript {

    private static final int MAX_GUIDE = 3;
    private static final int GUIDE_LENGTH = 100;
    private static final int MAX_BUTTONS = 4;
    private static final int LABEL_LENGTH = 30;
    private static final int MAX_SECONDS = 1800;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TEMPLATE = load();
    /** 승인 화면을 읽는 식이다. */
    static final String APPROVAL = command(Map.of("op", "approval"));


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


    /** 같은 번호와 글의 패널 단추를 화면 안으로 옮기고, 그 가운데가 맨 위 요소일 때 좌표를 돌려주는 식이다. */
    static String press(int n, String label) {
        return command(Map.of("op", "press", "n", n, "label", label));
    }


    private static String command(Map<String, Object> command) {
        return TEMPLATE.replace("__COMMAND__", JSON.writeValueAsString(command));
    }


    /**
     * {@code Runtime.evaluate} 의 답을 읽는다.
     *
     * @throws IllegalStateException 식이 예외로 끝났거나, 최상위 문서가 아니거나, 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static ApprovalScreen parse(JsonNode result) {
        JsonNode value = LoginFormScript.value(result);
        if (!value.path("top").asBoolean(false) || !value.path("timeOrigin").isNumber() || !value.path("guide").isArray()
            || !value.path("buttons").isArray() || !value.path("clickables").isInt()) {
            throw new IllegalStateException("login screen script answered an unexpected shape");
        }
        List<String> guide = new ArrayList<>();
        for (JsonNode line : value.path("guide")) {
            if (line.isString() && !line.asString().isBlank() && guide.size() < MAX_GUIDE) {
                guide.add(cut(line.asString(), GUIDE_LENGTH));
            }
        }
        List<ApprovalScreen.Button> buttons = new ArrayList<>();
        for (JsonNode row : value.path("buttons")) {
            String label = row.path("label").asString("");
            if (row.path("n").isInt() && !label.isBlank() && buttons.size() < MAX_BUTTONS) {
                buttons.add(new ApprovalScreen.Button(row.path("n").asInt(), cut(label, LABEL_LENGTH), row.path("resend").asBoolean(false)));
            }
        }
        JsonNode remaining = value.path("remaining");
        Integer seconds = remaining.isInt() && remaining.asInt() >= 0 && remaining.asInt() <= MAX_SECONDS ? remaining.asInt() : null;
        return new ApprovalScreen(value.path("timeOrigin").asDouble(), guide, seconds, value.path("expired").asBoolean(false), buttons,
            value.path("clickables").asInt(), value.path("writing").asBoolean(true), value.path("textInput").asBoolean(true));
    }


    /** 누르기 식의 답이다. {@code ok} 이면 {@code x}, {@code y} 가 누를 좌표다. */
    record Pressed(ApprovalScreen screen, boolean ok, double x, double y) {
    }


    /** 누르기 식의 답을 읽는다. 좌표가 없으면 누르지 않는다. */
    static Pressed pressed(JsonNode result) {
        ApprovalScreen screen = parse(result);
        JsonNode value = LoginFormScript.value(result);
        boolean ok = value.path("ok").asBoolean(false) && value.path("x").isNumber() && value.path("y").isNumber();
        return new Pressed(screen, ok, value.path("x").asDouble(), value.path("y").asDouble());
    }


    /** 간편 로그인 단추를 찾는 식이다(설계 「PR7 간편 로그인 단추 알아보기」). */
    static final String PROVIDERS = command(Map.of("op", "providers"));


    /** 같은 글의 간편 로그인 단추를 화면 안으로 옮기고, 그 가운데가 맨 위 요소일 때 좌표를 돌려주는 식이다. */
    static String provider(String label) {
        return command(Map.of("op", "provider", "label", label));
    }


    /**
     * 간편 로그인 단추 찾기의 답을 읽는다. 글이 상한을 넘거나 이름이 비었거나 글에 이름이 없는 줄은 버린다.
     *
     * @throws IllegalStateException 식이 예외로 끝났거나, 최상위 문서가 아니거나, 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static List<ProviderButton> providers(JsonNode result) {
        JsonNode value = LoginFormScript.value(result);
        if (!value.path("top").asBoolean(false) || !value.path("providers").isArray()) {
            throw new IllegalStateException("login screen script answered an unexpected shape");
        }
        List<ProviderButton> found = new ArrayList<>();
        for (JsonNode row : value.path("providers")) {
            String label = row.path("label").asString("").strip();
            String name = row.path("name").asString("").strip();
            if (row.path("n").isInt() && !name.isEmpty() && label.length() <= ProviderButton.LABEL_LENGTH && label.contains(name)
                && found.size() < ProviderButton.MAX && found.stream().noneMatch(each -> each.name().equals(name))) {
                found.add(new ProviderButton(row.path("n").asInt(), label, name));
            }
        }
        return found;
    }


    private static String cut(String text, int length) {
        String trimmed = text.strip();
        return trimmed.length() <= length ? trimmed : trimmed.substring(0, length);
    }
}
