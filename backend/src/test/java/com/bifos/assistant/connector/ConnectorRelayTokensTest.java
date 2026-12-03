package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.connection.infra.ConnectorRelayTokens;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 원격 중계 주소의 표식을 본다(docs/features/platform/user-secret-store/design.md 의 「PR3 원격 중계」, 설계 DECISION14). */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.gateway-base-url=http://cp.example.test/internal/browser-gateway")
class ConnectorRelayTokensTest {

    @Autowired
    ConnectorRelayTokens tokens;


    @Test
    @DisplayName("바인딩마다 같은 중계 주소를 만들고, 그 표식만 그 바인딩 번호로 확인되며 고치거나 다른 번호를 붙이면 거절한다")
    void relayTokenRoundTrip() {
        String url = tokens.relayUrl(7).orElseThrow();

        assertThat(url).matches("http://cp\\.example\\.test/internal/connector-relay/r7\\.[A-Za-z0-9_-]{43}");
        assertThat(tokens.relayUrl(7)).contains(url);
        String token = url.substring(url.lastIndexOf('/') + 1);
        assertThat(tokens.verify(token)).contains(7L);
        String signature = token.substring(token.indexOf('.') + 1);
        assertThat(tokens.verify("r8." + signature)).isEmpty();
        assertThat(tokens.verify("r7." + (signature.charAt(0) == 'A' ? "B" : "A") + signature.substring(1))).isEmpty();
        assertThat(tokens.verify("b7." + signature)).isEmpty();
        assertThat(tokens.verify(null)).isEmpty();
    }
}
