package com.bifos.assistant.runtime.domain;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 칸 이름만 보고 값을 가릴지 정한다. 서비스마다 쓰는 비밀 이름이 늘면 이 목록을 고친다. 값의 모양은 보지 않는다.
 *
 * <p>모든 경로가 쓰는 기본 이름, 실패한 인자에만 쓰는 넓은 이름, 주소 질의에만 쓰는 이름을 나눠 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SecretKeyNames {
    /** 대시보드 plugin 의 {@code SECRET_ARGUMENT_NAMES} 와 같다. 한쪽을 바꾸면 다른 쪽도 바꾼다. */
    private static final Set<String> SECRET_KEYS = Set.of(
        "token",
        "secret",
        "password",
        "passwd",
        "apikey",
        "authorization",
        "cookie",
        "credential",
        "credentials",
        "privatekey",
        "accesskey",
        "clientsecret");

    /**
     * 실패한 인자에서 칸 이름에 들어 있으면 값을 통째로 가리는 조각이다. {@link #SECRET_KEYS} 보다 넓다. 실패한 인자는 원인을 보려고 남기는 것이라
     * 덜 가려 비밀이 남는 것보다 더 가려 단서를 잃는 편을 고른다. 대시보드 plugin 의 {@code SECRET_ARGUMENT_NAMES} 에 든 이름은 이 조각이나
     * {@link #SECRET_KEYS} 에 모두 걸린다.
     */
    private static final List<String> FAILED_SECRET_FRAGMENTS = List.of(
        "pass", "pwd", "secret", "token", "cookie", "apikey", "credential", "account", "acct", "계좌", "card", "카드", "비밀번호",
        "암호", "패스워드");

    /** 실패한 인자에서 칸 이름의 낱말 하나가 이 모양이면 값을 가린다. {@code pin}, {@code otp} 는 짧아 다른 낱말 안에 든 것은 보지 않는다. */
    private static final Pattern FAILED_SECRET_WORD = Pattern.compile("(?:pin|otp|totp|hotp|pw)(?:code|number|num|no)?");

    /** 칸 이름을 낱말로 나눈다. 밑줄, 하이픈, 숫자 아닌 기호와 camelCase 경계에서 나눈다. */
    private static final Pattern KEY_WORD_BOUNDARY = Pattern.compile("[^\\p{L}\\p{N}]+|(?<=\\p{Ll})(?=\\p{Lu})");

    /** 주소 질의에서 칸 이름 규칙 밖으로 더 가릴 낱말이다. 서명, 인가 코드, 세션 값이 붙는다. */
    private static final Set<String> QUERY_SECRET_WORDS = Set.of(
        "sig", "signature", "code", "sid", "session", "sessionid", "auth", "key", "ticket");


    static boolean isSecretKey(String key) {
        String normalized = key.replaceAll("[_-]", "").toLowerCase(Locale.ROOT);
        return SECRET_KEYS.contains(normalized)
            || normalized.endsWith("token")
            || normalized.endsWith("secret")
            || normalized.endsWith("password")
            || normalized.endsWith("privatekey");
    }


    /** 실패한 인자의 칸 이름이 값을 가릴 이름인가. 기본 규칙에 더해 넓은 조각과 짧은 낱말을 본다. */
    static boolean isFailedSecretKey(String key) {
        if (isSecretKey(key)) {
            return true;
        }
        String normalized = key.replaceAll("[_-]", "").toLowerCase(Locale.ROOT);
        if (FAILED_SECRET_FRAGMENTS.stream().anyMatch(normalized::contains)) {
            return true;
        }
        for (String word : KEY_WORD_BOUNDARY.split(key)) {
            if (FAILED_SECRET_WORD.matcher(word.toLowerCase(Locale.ROOT)).matches()) {
                return true;
            }
        }
        return false;
    }


    /** 주소 질의의 이름이 값을 가릴 이름인가. 칸 이름 규칙에 더해 서명, 코드, 세션 낱말을 본다. */
    static boolean isQuerySecretName(String name) {
        if (isFailedSecretKey(name)) {
            return true;
        }
        for (String word : KEY_WORD_BOUNDARY.split(name)) {
            if (QUERY_SECRET_WORDS.contains(word.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }
}
