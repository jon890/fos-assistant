package com.bifos.assistant.browser.login.application.dto;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 사람이 로그인 카드에 넣은 칸의 UTF-8 바이트다. 칸 이름은 {@code username}, {@code password}, {@code code} 다. 글로 만들지 않고 바이트로만
 * 건네고, CDP 의 글자 넣기 인자를 만들 때만 글로 바꾼다(스펙 REQ7).
 *
 * <p>{@link #toString()} 은 값을 내지 않는다. 다 쓴 쪽이 {@link #wipe()} 로 지운다.
 */
public final class LoginValues {

    private final Map<String, byte[]> values;


    public LoginValues(Map<String, byte[]> values) {
        this.values = Map.copyOf(values);
    }


    /** 그 칸의 값이다. 넣지 않은 칸은 빈 값이다. */
    public Optional<byte[]> get(String field) {
        return Optional.ofNullable(values.get(field)).filter(value -> value.length > 0);
    }


    /** 넣은 칸 이름이다. */
    public Set<String> fields() {
        return values.keySet();
    }


    /** 모든 값을 0 으로 덮는다. */
    public void wipe() {
        values.values().forEach(value -> Arrays.fill(value, (byte)0));
    }


    @Override
    public String toString() {
        return "LoginValues[값 숨김]";
    }
}
