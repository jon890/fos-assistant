package com.bifos.assistant.mcp.browser.domain;

import java.util.Arrays;
import java.util.Locale;

/** 비서가 화면에서 읽어 {@code login_result} 로 알리는 앞 로그인의 결과다. */
public enum LoginResult {
    SIGNED_IN,
    REJECTED;


    /** 화면 도구가 함께 받는 선택 인자의 이름이다. */
    public static final String ARGUMENT = "login_result";


    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }


    /** 정한 값인가. */
    public static boolean known(String code) {
        return Arrays.stream(values()).anyMatch(result -> result.code().equals(code));
    }
}
