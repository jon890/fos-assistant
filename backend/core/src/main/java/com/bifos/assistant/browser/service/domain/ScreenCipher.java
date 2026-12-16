package com.bifos.assistant.browser.service.domain;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 연결 방향마다 한 개씩 쓴다. 순번은 봉인과 검증이 끝난 뒤에만 올린다. */
public final class ScreenCipher {
    private final SecretKeySpec key;
    private long next;


    public ScreenCipher(byte[] containerKey, String nonce, String direction) {
        this(containerKey, nonce, direction, ServiceOperation.SCREEN_STREAM);
    }


    public ScreenCipher(byte[] containerKey, String nonce, String direction, ServiceOperation operation) {
        // HKDF-SHA256 의 추출과 확장이다. 필요한 32바이트는 첫 블록 하나다.
        byte[] extracted = ServiceKeys.hmac(nonce.getBytes(StandardCharsets.UTF_8), containerKey);
        byte[] info = (operation.operationName() + "/v1/" + direction + (char)1).getBytes(StandardCharsets.UTF_8);
        key = new SecretKeySpec(ServiceKeys.hmac(extracted, info), "AES");
    }


    public byte[] seal(byte[] json) {
        byte[] encrypted = apply(Cipher.ENCRYPT_MODE, json, 0, json.length);
        return ByteBuffer.allocate(Long.BYTES + encrypted.length).putLong(next++).put(encrypted).array();
    }


    public byte[] open(byte[] message) {
        return open(message, message.length);
    }


    /** 수신 버퍼의 이번 메시지 구간만 검증한다. 남은 공간에 앞 메시지가 있어도 읽지 않는다. */
    public byte[] open(byte[] message, int length) {
        if (length < Long.BYTES + 16 || length > message.length || ByteBuffer.wrap(message).getLong() != next) {
            throw new IllegalArgumentException("invalid screen sequence");
        }
        byte[] plain = apply(Cipher.DECRYPT_MODE, message, Long.BYTES, length - Long.BYTES);
        next++;
        return plain;
    }


    private byte[] apply(int mode, byte[] bytes, int offset, int length) {
        if (next == -1L) {
            throw new IllegalStateException("screen sequence exhausted");
        }
        byte[] iv = ByteBuffer.allocate(12).putInt(0).putLong(next).array();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(iv, 4, Long.BYTES);
            return cipher.doFinal(bytes, offset, length);
        } catch (GeneralSecurityException ex) {
            throw new IllegalArgumentException("invalid screen message");
        }
    }
}
