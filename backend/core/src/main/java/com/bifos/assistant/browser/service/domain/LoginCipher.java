package com.bifos.assistant.browser.service.domain;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 로그인 요청 하나의 서명 재료로 양방향 본문을 묶는다. 재시도할 때도 새로 만든다. */
public final class LoginCipher {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TAG = 16;
    private final SecretKeySpec key;
    private final String prefix;


    public LoginCipher(byte[] containerKey, String method, String path, String caller, String time, String deadline, String nonce) {
        key = new SecretKeySpec(ServiceKeys.sealKey(containerKey), "AES");
        prefix = ServiceSignature.requestText(method, path, caller, time, deadline, nonce, "");
    }


    public byte[] request(byte[] plain) {
        byte[] iv = new byte[12];
        RANDOM.nextBytes(iv);
        return JSON.writeValueAsBytes(seal(plain, iv, "request"));
    }


    ObjectNode seal(byte[] plain, byte[] iv, String direction) {
        byte[] encrypted = apply(Cipher.ENCRYPT_MODE, iv, direction, plain);
        int split = encrypted.length - TAG;
        return JSON.createObjectNode().put("iv", encode(iv))
            .put("ciphertext", encode(Arrays.copyOf(encrypted, split)))
            .put("tag", encode(Arrays.copyOfRange(encrypted, split, encrypted.length)));
    }


    public JsonNode response(JsonNode envelope) {
        return open(envelope, "response");
    }


    JsonNode open(JsonNode envelope, String direction) {
        byte[] iv = decode(envelope.path("iv"));
        byte[] ciphertext = decode(envelope.path("ciphertext"));
        byte[] tag = decode(envelope.path("tag"));
        if (envelope.size() != 3 || iv.length != 12 || tag.length != TAG) {
            throw new IllegalArgumentException("invalid login envelope");
        }
        byte[] encrypted = Arrays.copyOf(ciphertext, ciphertext.length + TAG);
        System.arraycopy(tag, 0, encrypted, ciphertext.length, TAG);
        byte[] plain = apply(Cipher.DECRYPT_MODE, iv, direction, encrypted);
        try {
            return JSON.readTree(plain);
        } finally {
            Arrays.fill(plain, (byte)0);
        }
    }


    private byte[] apply(int mode, byte[] iv, String direction, byte[] data) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG * 8, iv));
            cipher.updateAAD((prefix + direction).getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalArgumentException("invalid login message");
        }
    }


    private static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }


    private static byte[] decode(JsonNode field) {
        String text = field.asString("");
        byte[] bytes = Base64.getDecoder().decode(text);
        if (bytes.length == 0 || !encode(bytes).equals(text)) {
            throw new IllegalArgumentException("invalid login envelope");
        }
        return bytes;
    }
}
