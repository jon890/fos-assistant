package com.bifos.assistant.browser.login.domain;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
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

    /** 동의가 아니라 화면을 가린 안내 창의 이름에도 쓰이는 낱말 앞에 붙은 표시다. */
    private static final String NOTICE = "~";
    /** 창을 닫는 말 앞에 붙은 표시다. */
    private static final String CLOSING = "+";
    /**
     * 닫는 말이 있어도 다른 일을 함께 하겠다는 글이다("이벤트 참여하고 닫기", "쿠폰 다운로드 후 닫기", "Accept offers and close"). 하는 일의 낱말은 끝이 없어 두 일을
     * 이어 주는 말로 가린다. "광고", "최고", "보지 않고 닫기" 의 "고" 는 다른 일을 잇는 말이 아니다.
     */
    private static final Pattern ANOTHER_ACT = Pattern.compile("(?<![광최])(?!(?<=않)고\\s*(창\\s*)?닫)고(\\s|닫|다시|보지|오늘)|[후뒤]에?(\\s|닫)|다음\\s|면서|며\\s|및\\s|받|참여|\\b(and|then)\\b|&|\\+", Pattern.CASE_INSENSITIVE);
    private static final List<String> LINES = load();
    private static final List<String> BESIDES_NOTICE = LINES.stream().filter(line -> !line.startsWith(NOTICE) && !line.startsWith(CLOSING)).toList();
    private static final List<String> NOTICES = marked(NOTICE);
    private static final List<String> CLOSINGS = marked(CLOSING);


    /** 글에 동의 낱말이 하나라도 들었는가. 대소문자와 공백을 무시한다. 글이 없으면 거짓이다. */
    public static boolean mentions(String text) {
        return contains(BESIDES_NOTICE, text) || contains(NOTICES, text);
    }


    /**
     * {@link #mentions} 와 같되 "광고 닫기" 처럼 창을 닫는 글이면 광고나 이벤트 같은 안내 창의 이름은 보지 않는다. "혜택 소식 받기" 처럼 닫는 말이 없는 글은
     * 똑같이 막는다. 로그인 입구를 가린 창을 닫을 때 쓴다.
     */
    public static boolean mentionsUnlessClosing(String text) {
        return contains(BESIDES_NOTICE, text) || contains(NOTICES, text) && !closes(text);
    }


    private static boolean closes(String text) {
        return contains(CLOSINGS, text) && !ANOTHER_ACT.matcher(text).find();
    }


    private static List<String> marked(String mark) {
        return LINES.stream().filter(line -> line.startsWith(mark)).map(line -> line.substring(mark.length())).toList();
    }


    private static boolean contains(List<String> words, String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String compact = compact(text);
        return words.stream().anyMatch(compact::contains);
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
