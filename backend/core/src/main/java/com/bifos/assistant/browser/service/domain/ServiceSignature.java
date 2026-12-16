package com.bifos.assistant.browser.service.domain;

import com.bifos.assistant.shared.util.Sha256;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 요청과 응답의 서명이다. 이미지의 {@code protocol.ts} 의 {@code requestString}, {@code responseString} 과 같은 글을 만든다
 * (docs/features/browser/browser-service/design.md 의 「인증」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ServiceSignature {

    /** 요청과 응답의 머리 이름이다. */
    public static final String TIME = "x-fos-time";
    public static final String NONCE = "x-fos-nonce";
    public static final String CALLER = "x-fos-caller";
    public static final String DEADLINE = "x-fos-deadline";
    public static final String SIGNATURE = "x-fos-signature";

    private static final String VERSION = "v1";
    private static final Pattern HEX = Pattern.compile("^[0-9a-f]{64}$");


    /** 요청 서명이다. 시각과 마감은 밀리초의 십진수 글이다. */
    public static String request(
        byte[] authKey, String method, String path, String caller, String time, String deadline, String nonce, byte[] body) {
        return sign(authKey, requestText(method, path, caller, time, deadline, nonce, sha256Hex(body)));
    }


    static String requestText(String method, String path, String caller, String time, String deadline, String nonce, String last) {
        return String.join("\n", VERSION, method, path, caller, time, deadline, nonce, last);
    }


    /** 응답 서명이다. 요청의 한 번만 쓰는 값이 들어가 다른 요청의 응답을 다시 쓸 수 없다. */
    public static String response(byte[] authKey, String nonce, int status, byte[] body) {
        return sign(authKey, String.join("\n", VERSION, nonce, Integer.toString(status), sha256Hex(body)));
    }


    /** 두 hex 서명이 같은지 시간을 고르게 들여 본다. 모양이 맞지 않으면 거짓이다. */
    public static boolean matches(String expected, String actual) {
        if (actual == null || !HEX.matcher(actual).matches()) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), actual.getBytes(StandardCharsets.US_ASCII));
    }


    private static String sign(byte[] key, String text) {
        return HexFormat.of().formatHex(ServiceKeys.hmac(key, text.getBytes(StandardCharsets.UTF_8)));
    }


    private static String sha256Hex(byte[] body) {
        return HexFormat.of().formatHex(Sha256.newDigest().digest(body));
    }
}
