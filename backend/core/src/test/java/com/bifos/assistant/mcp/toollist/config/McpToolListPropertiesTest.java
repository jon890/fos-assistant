package com.bifos.assistant.mcp.toollist.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

class McpToolListPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Bind.class)
        .withInitializer(context -> {
            try {
                new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"))
                    .forEach(context.getEnvironment().getPropertySources()::addLast);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        });


    @Test
    @DisplayName("설정을 바꾸지 않으면 알림의 답을 60초 기다리고 연결 1000개를 기억한다")
    void bindsDefaults() {
        runner.run(context -> assertThat(context.getBean(McpToolListProperties.class))
            .isEqualTo(new McpToolListProperties(Duration.ofSeconds(60), 1000)));
    }


    @Test
    @DisplayName("keepalive 간격보다 1초 짧게 기다리는 설정으로는 기동한다")
    void startsJustBelowKeepalive() {
        runner.withPropertyValues("assistant.mcp-tool-list.refresh-wait=179s").run(context -> assertThat(context).hasNotFailed());
    }


    @ParameterizedTest
    @ValueSource(strings = {"refresh-wait=180s", "refresh-wait=0s", "refresh-wait=-1s", "refresh-wait=", "max-remembered=0"})
    @DisplayName("기다리는 시간이 keepalive 간격 이상이거나 값이 비거나 0 이하이면 기동이 멈춘다")
    void stopsStartupOnInvalidValue(String setting) {
        String key = "assistant.mcp-tool-list." + setting.substring(0, setting.indexOf('='));
        runner.withPropertyValues("assistant.mcp-tool-list." + setting).run(context -> assertThat(context).getFailure()
            .hasRootCauseInstanceOf(IllegalStateException.class).rootCause().hasMessageStartingWith(key));
    }


    @EnableConfigurationProperties(McpToolListProperties.class)
    static class Bind {
    }
}
