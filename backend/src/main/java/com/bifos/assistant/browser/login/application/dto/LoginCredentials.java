package com.bifos.assistant.browser.login.application.dto;

import java.util.Arrays;
import java.util.Objects;

/**
 * 사람이 넣은 아이디와 비밀번호의 UTF-8 바이트다. 글로 만들지 않고 바이트로만 건넨다(스펙 REQ7).
 *
 * <p>{@link #toString()} 은 값을 내지 않는다. 받은 쪽은 쓴 뒤 {@link #wipe()} 로 지운다.
 *
 * @param username 아이디. 비어 있으면 아이디를 모르는 흐름이다
 * @param password 비밀번호
 */
public record LoginCredentials(byte[] username, byte[] password) {

    public LoginCredentials {
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(password, "password");
    }


    /** 두 값을 0 으로 덮는다. */
    public void wipe() {
        Arrays.fill(username, (byte)0);
        Arrays.fill(password, (byte)0);
    }


    @Override
    public boolean equals(Object other) {
        return this == other;
    }


    @Override
    public int hashCode() {
        return System.identityHashCode(this);
    }


    @Override
    public String toString() {
        return "LoginCredentials[값 숨김]";
    }
}
