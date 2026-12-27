package com.bifos.assistant.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.status.Status;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/** 서버가 쓰는 logback-spring.xml 을 그대로 읽어 표준 출력에 남는 줄을 본다. */
class OutOfOrderNoticeFilterTest {

    private static final String DB_MIGRATE = "org.flywaydb.core.internal.command.DbMigrate";
    private static final String NOTICE = "outOfOrder mode is active. Migration of schema `sample` may not be reproducible.";


    @ParameterizedTest(name = "형식 \"{0}\"")
    @ValueSource(strings = {"", "logstash"})
    @DisplayName("평문과 JSON 모두 Flyway 의 outOfOrder 안내만 버리고 같은 로거의 다른 경고와 다른 로거의 같은 문장은 남긴다")
    void dropsOnlyOutOfOrderNotice(String format) throws Exception {
        var context = new LoggerContext();
        context.setMDCAdapter(new LogbackMDCAdapter());
        context.putObject(Environment.class.getName(), new StandardEnvironment());
        if (!format.isEmpty()) {
            context.putProperty("CONSOLE_LOG_STRUCTURED_FORMAT", format);
        }
        var configurator = new JoranConfigurator();
        configurator.setContext(context);
        configurator.doConfigure(new ClassPathResource("logback-spring.xml").getInputStream());
        assertThat(context.getStatusManager().getCopyOfStatusList()).noneMatch(status -> status.getEffectiveLevel() >= Status.WARN);
        var out = new ByteArrayOutputStream();
        var console = (ConsoleAppender<ILoggingEvent>)context.getLogger("ROOT").getAppender("CONSOLE");
        console.setOutputStream(out);

        context.getLogger(DB_MIGRATE).warn(NOTICE);
        context.getLogger(DB_MIGRATE).warn("다른 경고");
        context.getLogger("com.bifos.assistant.Sample").warn(NOTICE);
        context.stop();

        List<String> lines = out.toString(StandardCharsets.UTF_8).lines().toList();
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).contains("다른 경고");
        assertThat(lines.get(1)).contains(NOTICE).contains("Sample");
        if (!format.isEmpty()) {
            var line = JsonMapper.builder().build().readTree(lines.get(0));
            assertThat(line.path("logger_name").asString()).isEqualTo(DB_MIGRATE);
            assertThat(line.path("message").asString()).isEqualTo("다른 경고");
        }
    }
}
