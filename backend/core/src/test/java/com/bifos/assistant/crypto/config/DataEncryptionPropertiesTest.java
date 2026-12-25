package com.bifos.assistant.crypto.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.crypto.application.dto.BackfillDirection;
import com.bifos.assistant.testsupport.ApplicationSettings;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 암호화 설정이 코드의 기본값 없이 {@code application.yml} 의 값만 쓰고, 빠지거나 틀린 칸을 알리며 멈추는지 본다. */
class DataEncryptionPropertiesTest {

    private static final String PREFIX = "assistant.data-encryption.";
    private static final Map<String, String> COMPLETE = Map.of(
        "kek-file", "", "active-kek-id", "", "required", "false", "dek-cache-ttl", "10m",
        "dek-cache-max-entries", "1000", "backfill", "SEAL", "backfill-batch", "200");


    @Test
    @DisplayName("application.yml 의 값은 암호화를 끄고 코드가 갖던 기본값과 같다")
    void bindsApplicationYml() {
        assertThat(ApplicationSettings.of(DataEncryptionProperties.class)).isEqualTo(
            new DataEncryptionProperties("", "", false, Duration.ofMinutes(10), 1000, BackfillDirection.SEAL, 200));
    }


    @ParameterizedTest
    @CsvSource({
        "kek-file, kekFile", "active-kek-id, activeKekId", "required, required", "dek-cache-ttl, dekCacheTtl",
        "dek-cache-max-entries, dekCacheMaxEntries", "backfill, backfill", "backfill-batch, backfillBatch"})
    @DisplayName("칸 하나가 빠지면 그 칸의 이름을 알리고 기동을 멈춘다")
    void stopsWhenMissing(String name, String field) {
        var values = new LinkedHashMap<>(COMPLETE);
        values.remove(name);
        assertStopsNaming(values, field);
    }


    @ParameterizedTest
    @CsvSource({"dek-cache-max-entries, 0, dekCacheMaxEntries", "backfill-batch, -1, backfillBatch", "backfill-batch, '', backfillBatch",
        "backfill, '', backfill", "required, '', required"})
    @DisplayName("0 이하의 수나 빈 값은 기본값으로 바꾸지 않고 칸의 이름을 알리며 기동을 멈춘다")
    void stopsWhenInvalid(String name, String value, String field) {
        var values = new LinkedHashMap<>(COMPLETE);
        values.put(name, value);
        assertStopsNaming(values, field);
    }


    @Test
    @DisplayName("KEK 파일과 id 는 앞뒤 공백을 지우고, 하나만 채우거나 필수인데 비우면 기동을 멈춘다")
    void keepsCleanupAndCrossFieldConditions() {
        var values = new LinkedHashMap<>(COMPLETE);
        values.put("kek-file", " /example/kek ");
        values.put("active-kek-id", " k1 ");
        runner(values).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(DataEncryptionProperties.class).kekFile()).isEqualTo("/example/kek");
            assertThat(context.getBean(DataEncryptionProperties.class).activeKekId()).isEqualTo("k1");
        });
        values.put("active-kek-id", "  ");
        runner(values).run(context -> assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining("함께 채우거나"));
        var required = new LinkedHashMap<>(COMPLETE);
        required.put("required", "true");
        runner(required).run(context -> assertThat(context).hasFailed().getFailure().rootCause().hasMessageContaining("required"));
    }


    private static void assertStopsNaming(Map<String, String> values, String field) {
        runner(values).run(context -> assertThat(context).hasFailed().getFailure().rootCause()
            .isInstanceOfSatisfying(BindValidationException.class, failure -> assertThat(failure.getValidationErrors().getAllErrors())
                .singleElement().asString().contains("'" + field + "'")));
    }


    private static ApplicationContextRunner runner(Map<String, String> values) {
        return new ApplicationContextRunner().withUserConfiguration(Bind.class)
            .withPropertyValues(values.entrySet().stream().map(entry -> PREFIX + entry.getKey() + "=" + entry.getValue()).toArray(String[]::new));
    }


    @EnableConfigurationProperties(DataEncryptionProperties.class)
    static class Bind {
    }
}
