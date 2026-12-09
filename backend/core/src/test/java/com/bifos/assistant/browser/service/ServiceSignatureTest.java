package com.bifos.assistant.browser.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ServiceSignatureTest {

    private final JsonNode fixture = ServiceFixtures.signing();
    private final byte[] containerKey = Base64.getDecoder().decode(fixture.path("key").asString());


    @Test
    @DisplayName("이미지 서비스의 견본과 같은 입력에서 서명 열쇠와 봉인 열쇠가 같다")
    void derivedKeysMatchTheImageFixture() {
        assertThat(HexFormat.of().formatHex(ServiceKeys.authKey(containerKey))).isEqualTo(fixture.path("authKeyHex").asString());
        assertThat(HexFormat.of().formatHex(ServiceKeys.sealKey(containerKey))).isEqualTo(fixture.path("sealKeyHex").asString());
    }


    @Test
    @DisplayName("이미지 서비스의 견본과 같은 입력에서 요청 서명과 응답 서명이 같다")
    void signaturesMatchTheImageFixture() {
        byte[] authKey = ServiceKeys.authKey(containerKey);
        JsonNode request = fixture.path("request");
        JsonNode response = fixture.path("response");

        assertThat(requestSignature(authKey, request, request.path("time").asString())).isEqualTo(request.path("signature").asString());
        assertThat(ServiceSignature.response(
            authKey, response.path("nonce").asString(), response.path("status").asInt(), bytes(response.path("body").asString())))
                .isEqualTo(response.path("signature").asString());
    }


    @Test
    @DisplayName("열쇠나 시각, 본문이 다르면 서명이 달라 견본의 서명과 맞지 않는다")
    void differentKeyTimeOrBodyDoesNotMatch() {
        JsonNode request = fixture.path("request");
        String signed = request.path("signature").asString();
        byte[] otherKey = ServiceKeys.authKey(ServiceKeys.containerKey(new byte[ServiceKeys.KEY_BYTES], "other-container"));

        assertThat(ServiceSignature.matches(requestSignature(otherKey, request, request.path("time").asString()), signed))
            .as("다른 열쇠").isFalse();
        assertThat(ServiceSignature.matches(requestSignature(ServiceKeys.authKey(containerKey), request, "1765238460001"), signed))
            .as("다른 시각").isFalse();
        assertThat(ServiceSignature.matches(signed, signed)).isTrue();
        assertThat(ServiceSignature.matches(signed, null)).as("서명 없음").isFalse();
        assertThat(ServiceSignature.matches(signed, signed.toUpperCase())).as("모양이 다른 서명").isFalse();
    }


    private static String requestSignature(byte[] authKey, JsonNode request, String time) {
        return ServiceSignature.request(
            authKey,
            request.path("method").asString(),
            request.path("path").asString(),
            request.path("caller").asString(),
            time,
            request.path("deadline").asString(),
            request.path("nonce").asString(),
            bytes(request.path("body").asString()));
    }


    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
