package com.bifos.assistant.browser.login.domain;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 누르는 것이 곧 동의가 되는 글인지 보는 낱말 목록이다(docs/features/browser/login-keep/design.md 의 「켜고 누르는 경계」, 설계 DECISION3).
 *
 * <p>서버가 유지 선택, 유지 질문 단추, 판단이 고른 이어 가기 단추를 누르기 직전에 그 요소의 글에 동의, 약관, 마케팅 같은 낱말이 들었으면 누르지 않는다. 누르기를 막는 쪽으로만
 * 쓰므로 낱말이 많아 잘못 걸려도 켜지 않는 손해뿐이다. 목록은 {@code browser/consent-words.txt} 가 갖고 사이트 이름을 두지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ConsentWords {

    private static final List<String> WORDS = load();


    /** 글에 동의 낱말이 하나라도 들었는가. 대소문자와 공백을 무시한다. 글이 없으면 거짓이다. */
    public static boolean mentions(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String compact = compact(text);
        return WORDS.stream().anyMatch(compact::contains);
    }


    private static String compact(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }


    private static List<String> load() {
        try (InputStream in = ConsentWords.class.getResourceAsStream("/browser/consent-words.txt")) {
            if (in == null) {
                throw new IllegalStateException("browser/consent-words.txt 가 없다");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                .filter(line -> !line.isEmpty() && !line.startsWith("#")).map(ConsentWords::compact).distinct().toList();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
