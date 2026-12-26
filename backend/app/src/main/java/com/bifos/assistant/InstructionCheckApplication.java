package com.bifos.assistant;

import com.bifos.assistant.instruction.application.InstructionChanges;
import com.bifos.assistant.instruction.application.InstructionCheck;
import com.bifos.assistant.instruction.application.InstructionCopies;
import com.bifos.assistant.instruction.config.InstructionConfig;
import com.bifos.assistant.instruction.domain.IncompleteInstructionsException;
import com.bifos.assistant.instruction.infra.InstructionColumns;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.memory.domain.entity.Memory;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * 배포하기 전에 새 이미지가 지시문만 확인하고 끝나는 실행이다. {@link AssistantApplication} 이 {@link #OPTION} 인자를 받으면 서버 대신 띄운다.
 * 부르는 법과 종료 코드는 {@code docs/features/admin/shared-instructions/design.md} 의 "배포 전 확인 부르기" 가 갖는다.
 *
 * <p>아래에 적은 것만 뜬다. 웹 서버, Flyway, 예약 작업, 바깥 연결의 빈은 없다. 서버의 컴포넌트 스캔에 걸리지 않도록 이 클래스에 {@code @Configuration} 을 달지 않는다.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PACKAGE)
@ImportAutoConfiguration({
    DataSourceAutoConfiguration.class,
    JdbcTemplateAutoConfiguration.class,
    HibernateJpaAutoConfiguration.class,
    DataJpaRepositoriesAutoConfiguration.class
})
@EntityScan(basePackageClasses = Memory.class)
@EnableJpaRepositories(basePackageClasses = InstructionRepository.class)
@Import({InstructionConfig.class, InstructionCopies.class, InstructionChanges.class, InstructionColumns.class, InstructionCheck.class})
class InstructionCheckApplication {

    static final String OPTION = "--check-instructions";

    static final int PASSED = 0;

    /** 확인을 끝내지 못했다. JVM 이 스스로 실패할 때의 값과 같다. */
    static final int NOT_CHECKED = 1;

    /** 확인했고, 이대로 배포하면 서버가 뜨지 않는다. */
    static final int FAILED = 2;

    /** 환경 변수로도 바꾸지 못하는 값이다. 스키마를 만들거나 맞춰 보지 않고, 연결도 읽기만 하게 연다. */
    private static final Map<String, Object> READ_ONLY = Map.of(
        "spring.jpa.hibernate.ddl-auto", "none",
        "spring.datasource.hikari.read-only", "true",
        "spring.datasource.hikari.maximum-pool-size", "1");


    static boolean requested(String... args) {
        return List.of(args).contains(OPTION);
    }


    /** 확인하고 종료 코드를 돌려준다. */
    static int run(String... args) {
        try (ConfigurableApplicationContext context = start(args)) {
            context.getBean(InstructionCheck.class).run();
            return PASSED;
        } catch (IncompleteInstructionsException ex) {
            log.error("instructions check failed: {}", ex.getMessage());
            return FAILED;
        } catch (RuntimeException ex) {
            log.error("instructions check could not finish", ex);
            return NOT_CHECKED;
        }
    }


    static ConfigurableApplicationContext start(String... args) {
        SpringApplication application = new SpringApplication(InstructionCheckApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.addInitializers(context -> context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("instruction-check", READ_ONLY)));
        return application.run(args);
    }
}
