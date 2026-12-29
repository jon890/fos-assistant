package com.bifos.assistant.orchestration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.config.SubtaskReportProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;

/** 위임 한도가 비었거나 0 이하이면 기동에서 멈추고, {@code application.yml} 이 갖는 값으로 뜨는 것을 고정한다. */
class DelegationPropertiesTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final Duration WAIT = Duration.ofSeconds(20);

    /** 기본값은 {@code application.yml} 한 곳에만 있어 운영과 같은 파일을 읽어 띄운다. */
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(Bind.class)
        .withInitializer(context -> {
            var sources = context.getEnvironment().getPropertySources();
            // 돌리는 기계의 환경 변수가 yml 의 값을 덮지 않게 비운다.
            sources.replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of()));
            try {
                new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        });


    @Test
    @DisplayName("모든 값이 1 이상이면 그대로 쓴다")
    void usesValuesAsIsWhenAllAreAtLeastOne() {
        DelegationProperties properties = new DelegationProperties(1, 1, 1, Duration.ofMillis(1), 1, Duration.ofMillis(1), Duration.ZERO);

        assertThat(properties.maxDepth()).isEqualTo(1);
        assertThat(properties.submitTimeout()).isEqualTo(Duration.ofMillis(1));
        assertThat(properties.statusWaitMax()).isEqualTo(Duration.ofMillis(1));
    }


    @Test
    @DisplayName("정수 한도가 0 이면 어느 값인지 알리며 멈춘다")
    void stopsNamingWhichValueWhenIntegerLimitIsZero() {
        assertThatThrownBy(() -> new DelegationProperties(0, 4, 16, TIMEOUT, 100, WAIT, Duration.ZERO))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("max-depth");
        assertThatThrownBy(() -> new DelegationProperties(2, 0, 16, TIMEOUT, 100, WAIT, Duration.ZERO))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("max-concurrent-children");
        assertThatThrownBy(() -> new DelegationProperties(2, 4, 0, TIMEOUT, 100, WAIT, Duration.ZERO))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("max-active");
        assertThatThrownBy(() -> new DelegationProperties(2, 4, 16, TIMEOUT, 0, WAIT, Duration.ZERO))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("output-max-chars");
        assertThatThrownBy(() -> new DelegationProperties(2, 4, -1, TIMEOUT, 100, WAIT, Duration.ZERO))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("max-active");
    }


    @Test
    @DisplayName("제출 대기 시간이 없거나 0 이하이면 멈춘다")
    void stopsWhenSubmitWaitTimeIsMissingOrNotPositive() {
        for (Duration invalid : new Duration[] {null, Duration.ZERO, Duration.ofMillis(-1)}) {
            assertThatThrownBy(() -> new DelegationProperties(2, 4, 16, invalid, 100, WAIT, Duration.ZERO))
                .as("submit-timeout=%s", invalid)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("submit-timeout");
        }
    }


    @Test
    @DisplayName("상태 대기 상한이 없거나 0 이하이면 멈춘다")
    void stopsWhenStatusWaitMaxIsMissingOrNotPositive() {
        for (Duration invalid : new Duration[] {null, Duration.ZERO, Duration.ofMillis(-1)}) {
            assertThatThrownBy(() -> new DelegationProperties(2, 4, 16, TIMEOUT, 100, invalid, Duration.ZERO))
                .as("status-wait-max=%s", invalid)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("status-wait-max");
        }
    }


    @Test
    @DisplayName("설정 파일만으로 띄우면 위임 한도가 정한 값으로 뜬다")
    void bindsDelegationLimitsFromApplicationYml() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(DelegationProperties.class)).isEqualTo(new DelegationProperties(
                2, 4, 16, Duration.ofSeconds(30), 100_000, Duration.ofSeconds(20), Duration.ofMinutes(2), Duration.ofSeconds(30),
                4, 20_000, true, 1, 1));
        });
    }


    @Test
    @DisplayName("설정 파일만으로 띄우면 보고의 글 길이와 칸 수 상한이 정한 값으로 뜬다")
    void bindsReportLimitsFromApplicationYml() {
        runner.run(context -> assertThat(context.getBean(SubtaskReportProperties.class))
            .isEqualTo(new SubtaskReportProperties(200, 120, 200, 40, 300, 20, 30, 2048, 12)));
    }


    @Test
    @DisplayName("상태 대기 상한을 0 으로 적으면 기동이 실패한다")
    void failsToStartWhenStatusWaitMaxIsZero() {
        runner.withPropertyValues("assistant.delegation.status-wait-max=0s")
            .run(context -> assertThat(context)
                .getFailure()
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("status-wait-max"));
    }


    @Test
    @DisplayName("맡김 대기 상한은 정해 둔 환경 변수 이름으로 덮고 0 도 받는다")
    void overridesDelegateWaitMaxByEnvironmentName() {
        runner.withPropertyValues("ASSISTANT_DELEGATION_DELEGATE_WAIT_MAX=0s")
            .run(context -> assertThat(context.getBean(DelegationProperties.class).delegateWaitMax()).isZero());
    }


    @Test
    @DisplayName("맡김 대기 상한이 없거나 음수이면 멈춘다")
    void stopsWhenDelegateWaitMaxIsMissingOrNegative() {
        for (Duration invalid : new Duration[] {null, Duration.ofMillis(-1)}) {
            assertThatThrownBy(() -> new DelegationProperties(2, 4, 16, TIMEOUT, 100, WAIT, invalid))
                .as("delegate-wait-max=%s", invalid)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("delegate-wait-max");
        }
    }


    @EnableConfigurationProperties({DelegationProperties.class, SubtaskReportProperties.class})
    static class Bind {
    }
}
