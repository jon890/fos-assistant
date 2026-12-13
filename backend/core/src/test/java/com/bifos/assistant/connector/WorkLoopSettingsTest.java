package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.handoff.config.WorkLoopSettings;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class WorkLoopSettingsTest {
    @Test
    @DisplayName("설정이 없으면 사이트 변경과 로그인 만료 처리를 켠다")
    void enabledByDefault() {
        assertThat(bind(Map.of()).enabled()).isTrue();
    }


    @Test
    @DisplayName("설정에서 새 로그인 전이를 명시적으로 끌 수 있다")
    void canDisable() {
        assertThat(bind(Map.of("assistant.work-loop.enabled", "false")).enabled()).isFalse();
    }


    private static WorkLoopSettings bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
            .bindOrCreate("assistant.work-loop", WorkLoopSettings.class);
    }
}
