package com.bifos.assistant.runtime.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** JSON 으로 다시 쓴 실패 인자 글에서 주소에 실린 비밀값을 가린다. 사용자 정보의 값과 비밀 이름이 붙은 질의 값이다. 다른 규칙과의 순서는 부르는 쪽이 정한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class UrlSecrets {
    /** 주소의 사용자 정보 {@code 방식://사용자:값@} 의 값이다. 방식을 가리지 않는다. */
    private static final Pattern URL_USER_INFO = Pattern.compile(
        "(?i)((?<![a-z0-9+.-])[a-z][a-z0-9+.-]{0,31}://[^\\s/@:\"'\\\\]+:)[^\\s/@\"'\\\\]+(?=@)");

    /** 주소 질의의 이름과 값이다. 값은 다음 {@code &}, {@code #}, 공백, 따옴표에서 끝난다. */
    private static final Pattern QUERY_PARAMETER = Pattern.compile("([?&;])([A-Za-z0-9_.-]+)=([^&#\\s\"'\\\\]*)");


    /** 주소의 사용자 정보 {@code 방식://사용자:값@} 에서 값만 가린다. */
    static String maskUserInfo(String text) {
        return URL_USER_INFO.matcher(text).replaceAll(match -> Matcher.quoteReplacement(match.group(1) + ToolDetailRedactor.HIDDEN));
    }


    /** 주소 질의에서 비밀 이름이 붙은 값을 가린다. 빈 값은 그대로 둔다. */
    static String maskQueryValues(String text) {
        return QUERY_PARAMETER.matcher(text).replaceAll(match -> Matcher.quoteReplacement(
            SecretKeyNames.isQuerySecretName(match.group(2)) && !match.group(3).isEmpty()
                ? match.group(1) + match.group(2) + "=" + ToolDetailRedactor.HIDDEN
                : match.group()));
    }
}
