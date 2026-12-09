package com.bifos.assistant.browser.service.domain;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 컨테이너마다의 열쇠를 만든다(docs/features/browser/browser-service/design.md 의 「열쇠」).
 *
 * <p>컨테이너 열쇠는 서버 비밀값과 컨테이너 번호로 만들어 보관하지 않는다. 번호는 켤 때마다 새로 생기므로 열쇠도 새로 생기고, Control Plane 이 다시
 * 떠도 같은 값을 다시 만든다. 서명 열쇠와 봉인 열쇠는 이미지의 {@code protocol.ts} 와 같은 계산이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ServiceKeys {

    /** 서버 비밀값과 컨테이너 열쇠의 바이트 수다. */
    public static final int KEY_BYTES = 32;

    private static final String HMAC = "HmacSHA256";


    public static byte[] containerKey(byte[] secret, String containerId) {
        return hmac(secret, ("container:" + containerId).getBytes(StandardCharsets.UTF_8));
    }


    public static byte[] authKey(byte[] containerKey) {
        return hmac(containerKey, "auth".getBytes(StandardCharsets.UTF_8));
    }


    /** 6단계의 로그인 값 암호화가 쓴다. */
    public static byte[] sealKey(byte[] containerKey) {
        return hmac(containerKey, "seal".getBytes(StandardCharsets.UTF_8));
    }


    /** 열쇠 파일에 쓰는 한 줄이다. */
    public static String keyLine(byte[] containerKey) {
        return Base64.getEncoder().encodeToString(containerKey) + "\n";
    }


    static byte[] hmac(byte[] key, byte[] text) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            return mac.doFinal(text);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("browser service key derivation failed", ex);
        }
    }
}
