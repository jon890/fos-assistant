package com.bifos.assistant.shared.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * 관리 포트가 앱 포트와 같아 인증 없는 지표가 앱 포트로 나가는 설정을 기동 단계에서 막는지 본다. 포트 값은 실제로 열지 않는 아무 숫자다.
 */
class SecurityConfigManagementPortTest {

    @Test
    @DisplayName("관리 포트를 앱 포트와 같은 값으로 주면 기동을 멈춘다")
    void rejectsManagementPortEqualToServerPort() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("server.port", "1001")
            .withProperty("management.server.port", "1001");

        assertThatThrownBy(() -> SecurityConfig.requireSeparateManagementPort(environment))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("management.server.port");
    }


    @Test
    @DisplayName("관리 포트를 주지 않아 actuator 가 앱 포트에 붙으면 기동을 멈춘다")
    void rejectsMissingManagementPort() {
        MockEnvironment environment = new MockEnvironment().withProperty("server.port", "1001");

        assertThatThrownBy(() -> SecurityConfig.requireSeparateManagementPort(environment))
            .isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("관리 포트가 앱 포트와 다르거나, 빈 포트(0)를 고르거나, 꺼져 있으면 기동한다")
    void acceptsSeparateRandomOrDisabledManagementPort() {
        for (String managementPort : new String[] {"1002", "0", "-1"}) {
            MockEnvironment environment = new MockEnvironment()
                .withProperty("server.port", "1001")
                .withProperty("management.server.port", managementPort);

            assertThatCode(() -> SecurityConfig.requireSeparateManagementPort(environment))
                .as("management.server.port=" + managementPort)
                .doesNotThrowAnyException();
        }
    }
}
