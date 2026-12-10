package com.bifos.assistant.connector.financial.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class ConnectorFinancialPropertiesTest {

    @Test
    @DisplayName("지운 최종 결제 설정 키가 운영 환경 변수나 설정 파일에 남아 있어도 기동이 실패하지 않고 무시된다")
    void ignoresRemovedFinalPurchaseKey() {
        new ApplicationContextRunner().withUserConfiguration(Bind.class)
            .withPropertyValues("assistant.connector.financial.final-purchase-enabled=false")
            .withInitializer(context -> {
                var sources = context.getEnvironment().getPropertySources();
                sources.replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                    new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        Map.<String, Object>of("ASSISTANT_FINAL_PURCHASE_ENABLED", "false")));
                try {
                    new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml")).forEach(sources::addLast);
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }).run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(ConnectorFinancialProperties.class).allowedAccounts()).isEmpty();
            });
    }


    @EnableConfigurationProperties(ConnectorFinancialProperties.class)
    static class Bind {
    }
}
