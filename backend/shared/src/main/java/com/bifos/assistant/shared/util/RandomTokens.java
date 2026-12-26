package com.bifos.assistant.shared.util;

import java.security.SecureRandom;
import java.util.Base64;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 추측할 수 없는 무작위 글자를 만든다. 암호화의 nonce, salt, 데이터 키는 여기서 만들지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RandomTokens {

    private static final SecureRandom RANDOM = new SecureRandom();


    /** 무작위 {@code bytes} 바이트를 URL 과 HTTP 헤더에 그대로 쓸 수 있는 Base64 글자로 적는다. 끝의 {@code =} 는 붙이지 않는다. */
    public static String url(int bytes) {
        byte[] raw = new byte[bytes];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }


    /** {@code alphabet} 의 글자를 고르게 뽑아 {@code length} 글자로 잇는다. */
    public static String of(String alphabet, int length) {
        StringBuilder text = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            text.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return text.toString();
    }
}
