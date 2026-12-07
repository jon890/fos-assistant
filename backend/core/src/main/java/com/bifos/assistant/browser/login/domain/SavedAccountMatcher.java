package com.bifos.assistant.browser.login.domain;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** 글에 계정이 들어 있는지 ASCII 대소문자를 무시하고 확인한다. 비교에 쓴 평문 바이트를 지운다. */
public final class SavedAccountMatcher implements AutoCloseable {

    private final byte[] source;


    public SavedAccountMatcher(String text) {
        source = text.getBytes(StandardCharsets.UTF_8);
        foldAscii(source);
    }


    public boolean containsAndWipe(byte[] username) {
        try {
            foldAscii(username);
            for (int offset = 0; offset <= source.length - username.length; offset++) {
                if (Arrays.equals(source, offset, offset + username.length, username, 0, username.length)) {
                    return true;
                }
            }
            return false;
        } finally {
            Arrays.fill(username, (byte)0);
        }
    }


    @Override
    public void close() {
        Arrays.fill(source, (byte)0);
    }


    private static void foldAscii(byte[] bytes) {
        for (int index = 0; index < bytes.length; index++) {
            if (bytes[index] >= 'A' && bytes[index] <= 'Z') {
                bytes[index] += 'a' - 'A';
            }
        }
    }
}
