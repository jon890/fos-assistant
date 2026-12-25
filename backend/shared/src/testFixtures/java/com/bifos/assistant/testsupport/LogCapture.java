package com.bifos.assistant.testsupport;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

/** 한 클래스의 로그를 테스트 동안 모은다. try-with-resources 로 닫으면 appender 를 뗀다. */
public final class LogCapture implements AutoCloseable {
    private final Logger logger;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Level previous;


    private LogCapture(Class<?> type, Level level) {
        logger = (Logger)LoggerFactory.getLogger(type);
        previous = logger.getLevel();
        if (level != null) {
            logger.setLevel(level);
        }
        appender.start();
        logger.addAppender(appender);
    }


    public static LogCapture of(Class<?> type) {
        return new LogCapture(type, null);
    }


    /** 그 등급까지 모은다. 닫으면 원래 등급으로 돌린다. 운영 설정이 남기지 않는 DEBUG 줄을 볼 때 쓴다. */
    public static LogCapture of(Class<?> type, Level level) {
        return new LogCapture(type, level);
    }


    /** 그 등급으로 남은 줄의 완성된 문구다. */
    public List<String> messages(Level level) {
        return appender.list.stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }


    @Override
    public void close() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(previous);
    }
}
