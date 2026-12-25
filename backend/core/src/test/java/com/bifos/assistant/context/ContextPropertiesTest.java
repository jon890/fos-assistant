package com.bifos.assistant.context;

import com.bifos.assistant.context.config.ContextProperties;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.ApplicationSettings;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** Memory 신선도 설정의 값과 바인딩을 확인한다. */
class ContextPropertiesTest {

    @Test
    @DisplayName("application.yml 의 Memory 신선도 기준은 양수 기간이고 collection 기준은 비어 있다")
    void usesDefaultsWhenMemoryFreshnessSettingsAreMissing() {
        ContextProperties properties = ApplicationSettings.of(ContextProperties.class);

        assertThat(properties.memoryStaleAfter()).isPositive();
        assertThat(properties.memoryCollectionStaleAfter()).isEmpty();
    }


    @Test
    @DisplayName("collection 기준은 원본 맵을 바꿔도 함께 바뀌지 않는다")
    void defensivelyCopiesCollectionStaleAfter() {
        Map<String, Duration> source = new HashMap<>();
        source.put("career", Duration.ofDays(30));

        ContextProperties properties = new ContextProperties(4, Duration.ofHours(6), Duration.ofDays(180), source);
        source.put("career", Duration.ofDays(90));
        source.put("home", Duration.ofDays(7));

        assertThat(properties.memoryCollectionStaleAfter()).containsExactly(Map.entry("career", Duration.ofDays(30)));
    }


    @Test
    @DisplayName("Spring Binder가 기본 기준과 collection별 기간을 Duration으로 묶는다")
    void bindsMemoryFreshnessDurations() {
        ContextProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(
            "assistant.context.index-budget-ratio", "4",
            "assistant.context.result-stale-after", "6h",
            "assistant.context.memory-stale-after", "180d",
            "assistant.context.memory-collection-stale-after.career", "30d")))
                .bind("assistant.context", Bindable.of(ContextProperties.class))
                .orElseThrow(() -> new IllegalStateException("context properties did not bind"));

        assertThat(properties.memoryStaleAfter()).isPositive();
        assertThat(properties.memoryCollectionStaleAfter()).containsExactly(Map.entry("career", Duration.ofDays(30)));
    }
}
