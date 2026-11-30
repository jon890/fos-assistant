package com.bifos.assistant.connector.connection.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 설치와 확인 단계의 실패 로그가 대시보드 실패의 까닭을 남기고 다른 예외의 메시지는 남기지 않는지 본다. */
@ExtendWith(OutputCaptureExtension.class)
class ConnectorFailureLogTest {
    private static final String SECRET = "MY_SECRET_ENV";


    @DisplayName("설치 단계 로그에 대시보드 실패의 HTTP 상태가 남는다")
    @Test
    void installLogCarriesDashboardStatus(CapturedOutput output) {
        ConnectorBindingInstalls.warn("install", "demo-notes", DashboardCallFailed.httpStatus(503));
        ConnectorBindingInstalls.warn("install", "demo-notes", new IllegalArgumentException(SECRET));

        assertThat(output).contains("connector demo-notes failed at install: DashboardCallFailed reason=http_status status=503")
            .contains("connector demo-notes failed at install: IllegalArgumentException")
            .doesNotContain(SECRET);
    }


    @DisplayName("확인 단계 로그에 대시보드 실패의 시간 초과가 남는다")
    @Test
    void verifyLogCarriesDashboardTimeout(CapturedOutput output) {
        ConnectorVerifier.warn("tool-list", "demo-notes", DashboardCallFailed.timeout());

        assertThat(output).contains("connector demo-notes failed at tool-list: DashboardCallFailed reason=timeout");
    }
}
