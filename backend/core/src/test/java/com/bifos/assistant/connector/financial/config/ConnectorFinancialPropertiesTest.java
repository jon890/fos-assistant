package com.bifos.assistant.connector.financial.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class ConnectorFinancialPropertiesTest {

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("애플리케이션 설정은 환경 변수가 없으면 최종 결제를 닫고 true를 넣으면 연다")
    void bindsFinalPurchaseFromApplicationConfig(boolean enabled) {
        new ApplicationContextRunner().withUserConfiguration(Bind.class)
            .withInitializer(context -> {
                var sources = context.getEnvironment().getPropertySources();
                var env = enabled ? Map.<String, Object>of("ASSISTANT_FINAL_PURCHASE_ENABLED", "true") : Map.<String, Object>of();
                sources.replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                    new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, env));
                try {
                    new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }).run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(ConnectorFinancialProperties.class).finalPurchaseEnabled()).isEqualTo(enabled);
            });
    }


    @EnableConfigurationProperties(ConnectorFinancialProperties.class)
    static class Bind {
    }
}
