package com.bifos.assistant.quality.store.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.store.config.EvalDbProperties;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** 평가 DB 가 비서 DB 를 쓰는 코드의 자동 선택에 들지 않고, 설정이 없는 설치를 바꾸지 않는지 본다. */
@BackendIntegrationTest
class EvalDbIsolationTest {

    @Autowired
    ApplicationContext context;

    @Autowired
    EvalDatabase database;

    @Autowired
    JdbcTemplate assistant;


    @Test
    @DisplayName("평가 DB 에 붙어도 DataSource 와 트랜잭션 빈은 비서 DB 의 것 하나뿐이고 평가 DB 의 Flyway 는 빈이 아니며 평가 표는 비서 DB 에 없다")
    void hidesEvalDatabase() {
        assertThat(database.open()).isTrue();
        assertThat(context.getBeansOfType(DataSource.class)).hasSize(1);
        assertThat(context.getBeansOfType(PlatformTransactionManager.class)).hasSize(1);
        // 검사는 비서 DB 의 Flyway 를 끄고 돈다. 있으면 평가 DB 의 것이다
        assertThat(context.getBeansOfType(Flyway.class)).isEmpty();
        assertThat(assistant.queryForObject("select count(*) from information_schema.tables where lower(table_name) in ('eval_run', 'eval_item')", Integer.class))
            .isZero();
    }


    @Test
    @DisplayName("환경 변수를 하나도 주지 않은 기본 설정이면 접속 값 없이 뜨고 평가 DB 는 닫혀 있다")
    void startsWithoutSettings() {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(EvalDbOnly.class)
            .run(started -> {
                assertThat(started).hasNotFailed();
                assertThat(started.getBean(EvalDatabase.class).configured()).isFalse();
                assertThat(started.getBean(EvalDatabase.class).open()).isFalse();
                assertThat(started).doesNotHaveBean(DataSource.class);
            });
    }


    /** 검사 컨텍스트의 설정으로 읽히지 않게 {@code @Configuration} 을 붙이지 않는다. */
    @EnableConfigurationProperties(EvalDbProperties.class)
    @Import(EvalDatabase.class)
    static class EvalDbOnly {
    }
}
