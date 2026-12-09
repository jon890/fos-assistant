package com.bifos.assistant.browser.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.service.domain.ServiceKeys;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ServiceKeysTest {

    private static final byte[] SECRET = new byte[ServiceKeys.KEY_BYTES];
    static {
        for (int i = 0; i < SECRET.length; i++) {
            SECRET[i] = (byte)(i * 7);
        }
    }


    @Test
    @DisplayName("컨테이너 번호가 다르면 열쇠가 다르고, 서버 비밀값이 같으면 다시 만든 열쇠가 같다")
    void containerKeyDependsOnContainerAndSecret() {
        byte[] first = ServiceKeys.containerKey(SECRET, "container-a");

        assertThat(first).hasSize(ServiceKeys.KEY_BYTES);
        assertThat(ServiceKeys.containerKey(SECRET.clone(), "container-a")).as("다시 만든 열쇠").isEqualTo(first);
        assertThat(ServiceKeys.containerKey(SECRET, "container-b")).as("다른 컨테이너").isNotEqualTo(first);
        byte[] otherSecret = SECRET.clone();
        otherSecret[0] ^= 1;
        assertThat(ServiceKeys.containerKey(otherSecret, "container-a")).as("다른 서버 비밀값").isNotEqualTo(first);
    }


    @Test
    @DisplayName("열쇠 파일의 한 줄은 이미지가 읽는 32바이트 base64 다")
    void keyLineIsBase64OfThirtyTwoBytes() {
        byte[] key = ServiceKeys.containerKey(SECRET, "container-a");
        String line = ServiceKeys.keyLine(key);

        assertThat(line).endsWith("\n").matches("[A-Za-z0-9+/]+={0,2}\n");
        assertThat(Base64.getDecoder().decode(line.trim())).isEqualTo(key);
    }
}
