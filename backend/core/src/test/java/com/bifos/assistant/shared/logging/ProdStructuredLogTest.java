package com.bifos.assistant.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.OutputStreamAppender;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ProdStructuredLogTest {

    @Test
    @DisplayName("운영 profile 만 표준 출력 로그를 logstash JSON 으로 고른다")
    void prodProfileSelectsLogstashConsoleFormat() throws Exception {
        var sources = new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml"));
        var base = new YamlPropertySourceLoader().load("base", new ClassPathResource("application.yml"));

        assertThat(sources.getFirst().getProperty("logging.structured.format.console")).isEqualTo("logstash");
        assertThat(base.getFirst().getProperty("logging.structured.format.console")).isNull();
    }


    @Test
    @DisplayName("예외 로그를 스택 트레이스까지 JSON 한 줄로 내고 추적 번호와 수준과 로거를 칸으로 둔다")
    void writesExceptionAsSingleJsonLine() throws Exception {
        var out = new ByteArrayOutputStream();
        var context = new LoggerContext();
        var mdc = new LogbackMDCAdapter();
        context.setMDCAdapter(mdc);
        var environment = new StandardEnvironment();
        new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml"))
            .forEach(environment.getPropertySources()::addFirst);
        context.putObject(Environment.class.getName(), environment);
        var encoder = new StructuredLogEncoder();
        encoder.setContext(context);
        encoder.setFormat(environment.getProperty("logging.structured.format.console"));
        encoder.start();
        var appender = new OutputStreamAppender<ILoggingEvent>();
        appender.setContext(context);
        appender.setEncoder(encoder);
        appender.setOutputStream(out);
        appender.start();
        Logger logger = context.getLogger("com.bifos.assistant.Sample");
        logger.addAppender(appender);

        mdc.put(RequestIdFilter.MDC_KEY, "req-1");
        logger.error("실패했다", new IllegalStateException("깨졌다"));
        appender.stop();

        var lines = out.toString(StandardCharsets.UTF_8).strip().split("\n");
        assertThat(lines).hasSize(1);
        JsonNode line = JsonMapper.builder().build().readTree(lines[0]);
        assertThat(line.path("level").asString()).isEqualTo("ERROR");
        assertThat(line.path("logger_name").asString()).isEqualTo("com.bifos.assistant.Sample");
        assertThat(line.path("request_id").asString()).isEqualTo("req-1");
        assertThat(line.path("message").asString()).isEqualTo("실패했다");
        assertThat(line.path("stack_trace").asString()).contains("IllegalStateException: 깨졌다", "\tat ");
    }


    @Test
    @DisplayName("로그에 붙인 key-value 와 MDC 칸이 JSON 한 줄의 칸으로 나간다")
    void writesKeyValuePairsAsFields() throws Exception {
        var out = new ByteArrayOutputStream();
        var context = new LoggerContext();
        var mdc = new LogbackMDCAdapter();
        context.setMDCAdapter(mdc);
        var environment = new StandardEnvironment();
        new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml"))
            .forEach(environment.getPropertySources()::addFirst);
        context.putObject(Environment.class.getName(), environment);
        var encoder = new StructuredLogEncoder();
        encoder.setContext(context);
        encoder.setFormat(environment.getProperty("logging.structured.format.console"));
        encoder.start();
        var appender = new OutputStreamAppender<ILoggingEvent>();
        appender.setContext(context);
        appender.setEncoder(encoder);
        appender.setOutputStream(out);
        appender.start();
        Logger logger = context.getLogger("com.bifos.assistant.Sample");
        logger.addAppender(appender);

        mdc.put("execution_id", "10100");
        logger.atWarn().addKeyValue("argument_keys", "purpose,focus").log("거절했다");
        appender.stop();

        JsonNode line = JsonMapper.builder().build().readTree(out.toString(StandardCharsets.UTF_8).strip());
        assertThat(line.path("execution_id").asString()).isEqualTo("10100");
        assertThat(line.path("argument_keys").asString()).isEqualTo("purpose,focus");
    }
}
