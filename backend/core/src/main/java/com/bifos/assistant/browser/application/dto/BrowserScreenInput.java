package com.bifos.assistant.browser.application.dto;

import static java.util.Map.entry;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.Locale;

/**
 * 화면에 보내는 입력 하나다. 종류는 {@link Kind} 가, 받는 특수 키는 {@link #KEYS} 가 갖는다.
 *
 * <p>칸과 범위는 받는 쪽({@code UserBrowserDtos.ScreenInputRequest})이 이미 검사했다.
 */
public record BrowserScreenInput(
    Kind kind,
    String action,
    double x,
    double y,
    int deltaY,
    String key,
    String text,
    String url,
    int width,
    int height) {


    /** 받는 특수 키와 그 CDP {@code windowsVirtualKeyCode} 다. 글자는 {@code text} 로 넣는다. */
    public static final Map<String, Integer> KEYS = Map.ofEntries(
        entry("Enter", 13),
        entry("Backspace", 8),
        entry("Tab", 9),
        entry("Escape", 27),
        entry("ArrowLeft", 37),
        entry("ArrowUp", 38),
        entry("ArrowRight", 39),
        entry("ArrowDown", 40),
        entry("Delete", 46),
        entry("PageUp", 33),
        entry("PageDown", 34),
        entry("Home", 36),
        entry("End", 35),
        entry("Space", 32));

    /** 주소의 길이 상한이다. */
    private static final int MAX_URL = 2048;

    /** 입력 종류다. */
    public enum Kind {
        MOUSE,
        WHEEL,
        SCROLL,
        KEY,
        TEXT,
        NAVIGATE,
        BACK,
        RELOAD,
        RESIZE,
        DIALOG
    }


    /** 판정을 마친 종류에 필요한 칸만 전송한다. */
    public Map<String, ?> message() {
        String type = kind.name().toLowerCase(Locale.ROOT);
        return switch (kind) {
            case MOUSE -> Map.of("type", type, "action", action, "x", x, "y", y);
            case WHEEL -> Map.of("type", type, "x", x, "y", y, "deltaY", deltaY);
            case SCROLL, DIALOG -> Map.of("type", type, "action", action);
            case KEY -> Map.of("type", type, "key", key);
            case TEXT -> Map.of("type", type, "text", text);
            case NAVIGATE -> Map.of("type", type, "url", url);
            case RESIZE -> Map.of("type", type, "width", width, "height", height);
            case BACK, RELOAD -> Map.of("type", type);
        };
    }


    /** 화면이 열 수 있는 주소인가. {@code http} 와 {@code https} 이고 host 가 있어야 한다. */
    public static boolean webUrl(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_URL) {
            return false;
        }
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                && uri.getHost() != null
                && !uri.getHost().isBlank();
        } catch (URISyntaxException ex) {
            return false;
        }
    }
}
