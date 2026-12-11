package com.bifos.assistant.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.RandomValuePropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * 검사 설정이 Spring 컨텍스트마다 다른 H2 DB 를 주는지 본다.
 *
 * <p>컨텍스트 둘을 실제로 띄워 번호 겹침을 재현하면 검사 하나에 컨텍스트 기동 두 번이 든다. 겹침의 원인은 DB 이름이 같다는 것 하나이므로, 컨텍스트가
 * 기동할 때와 같은 방식(새 환경에 {@link RandomValuePropertySource} 를 넣고 {@code spring.datasource.url} 을 묶기)으로 주소를 두 번 만들어
 * 이름이 다른지 본다.
 */
class TestDatabaseNameTest {

    @Test
    @DisplayName("검사 설정으로 컨텍스트 둘을 띄우면 H2 DB 이름이 서로 달라, 한 컨텍스트의 create-drop 이 다른 컨텍스트의 스키마와 자동 번호를 처음부터 다시 만들지 않는다")
    void eachContextGetsItsOwnDatabase() throws IOException {
        String first = datasourceUrl();
        String second = datasourceUrl();

        assertThat(first).startsWith("jdbc:h2:mem:assistant-").contains(";MODE=MySQL");
        assertThat(databaseName(first)).isNotEqualTo(databaseName(second));
    }


    private static String datasourceUrl() throws IOException {
        return Binder.get(testEnvironment()).bind("spring.datasource.url", String.class).get();
    }


    private static StandardEnvironment testEnvironment() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        RandomValuePropertySource.addToEnvironment(environment);
        new YamlPropertySourceLoader().load("test", new ClassPathResource("application-test.yml"))
            .forEach(environment.getPropertySources()::addLast);
        return environment;
    }


    private static String databaseName(String url) {
        String withoutPrefix = url.substring("jdbc:h2:mem:".length());
        return withoutPrefix.substring(0, withoutPrefix.indexOf(';'));
    }
}
