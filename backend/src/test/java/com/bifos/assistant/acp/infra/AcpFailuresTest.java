package com.bifos.assistant.acp.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AcpFailuresTest {

    @Test
    @DisplayName("요약은 원인 사슬의 클래스와 첫 앱 프레임을 남기고 메시지는 남기지 않는다")
    void summarizesChainWithoutMessages() {
        AcpException failure = new AcpException("session/new failed", new IOException("token=secret"));

        String summary = AcpFailures.summary(failure);

        assertThat(summary).startsWith("AcpException@AcpFailuresTest.java:").contains(" <- IOException@AcpFailuresTest.java:");
        assertThat(summary).doesNotContain("secret").doesNotContain("session/new failed");
    }


    @Test
    @DisplayName("런타임이 JSON-RPC 오류로 답한 실패는 코드를 붙이고 런타임이 쓴 글은 남기지 않는다")
    void keepsAcpCodeButNotRuntimeText() {
        String summary = AcpFailures.summary(new AcpException(-32000, "login with sk-secret"));

        assertThat(summary).startsWith("AcpException(code=-32000)@");
        assertThat(summary).doesNotContain("sk-secret");
    }


    @Test
    @DisplayName("원인이 없으면 none 이다")
    void noneForNull() {
        assertThat(AcpFailures.summary(null)).isEqualTo("none");
    }
}
