package com.bifos.assistant.browser.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.service.domain.ScreenCipher;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ScreenCipherTest {
    private final JsonNode sample = ServiceFixtures.stream();
    private final byte[] key = Base64.getDecoder().decode(ServiceFixtures.signing().path("key").asString());
    private final JsonNode request = sample.path("request");
    private final String nonce = request.path("nonce").asString();


    @Test
    @DisplayName("화면의 빈 본문 서명과 열기, 수락의 봉인을 이미지 견본과 바이트 단위로 대조한다")
    void matchesImage() {
        assertThat(ServiceSignature.request(ServiceKeys.authKey(key), "GET", ServiceOperation.SCREEN_STREAM.path(), "screen",
            request.path("time").asString(), request.path("deadline").asString(), nonce, new byte[0]))
                .isEqualTo(request.path("signature").asString());
        byte[] open = new ScreenCipher(key, nonce, "request").seal(sample.path("open").path("json").asString().getBytes(StandardCharsets.UTF_8));
        assertThat(HexFormat.of().formatHex(open)).isEqualTo(sample.path("open").path("hex").asString());
        byte[] accepted = HexFormat.of().parseHex(sample.path("accepted").path("hex").asString());
        assertThat(new String(new ScreenCipher(key, nonce, "response").open(accepted), StandardCharsets.UTF_8))
            .isEqualTo(sample.path("accepted").path("json").asString());
    }


    @Test
    @DisplayName("같은 컨테이너와 nonce여도 로그인 감지와 원격 화면의 사건은 서로 열 수 없다")
    void separatesLoginWatchFromScreen() {
        byte[] event = new ScreenCipher(key, nonce, "response", ServiceOperation.LOGIN_WATCH).seal(new byte[10]);
        assertThatThrownBy(() -> new ScreenCipher(key, nonce, "response").open(event)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new ScreenCipher(key, nonce, "response", ServiceOperation.LOGIN_WATCH).open(event)).hasSize(10);
    }


    @Test
    @DisplayName("바뀐 방향과 열쇠, 변조, 순번 건너뛰기와 재사용을 거절한다")
    void refusesInvalidSequenceOrTag() {
        ScreenCipher out = new ScreenCipher(key, nonce, "response");
        ScreenCipher in = new ScreenCipher(key, nonce, "response");
        byte[] first = out.seal(new byte[1]);
        byte[] second = out.seal(new byte[2]);
        assertThatThrownBy(() -> in.open(second)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScreenCipher(key, nonce, "request").open(first)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ScreenCipher(new byte[32], nonce, "response").open(first)).isInstanceOf(IllegalArgumentException.class);
        assertThat(in.open(first)).hasSize(1);
        assertThatThrownBy(() -> in.open(first)).isInstanceOf(IllegalArgumentException.class);
        second[8] ^= 1;
        assertThatThrownBy(() -> in.open(second)).isInstanceOf(IllegalArgumentException.class);
    }
}
