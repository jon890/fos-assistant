package com.bifos.assistant.testsupport;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

/**
 * 한 클래스의 로거가 남긴 줄을 DEBUG 부터 모은다.
 *
 * <p>운영 설정은 INFO 부터라 DEBUG 로 낮춘 줄은 그대로는 붙인 appender 에도 오지 않는다. 그래서 모으는 동안만 로거 수준을
 * DEBUG 로 내리고, 닫을 때 원래 수준과 appender 를 되돌린다.
 */
public final class CapturedLogs implements AutoCloseable {

    private final Logger logger;
    private final Level previous;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();


    private CapturedLogs(Class<?> owner) {
        this.logger = (Logger)LoggerFactory.getLogger(owner);
        this.previous = logger.getLevel();
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
    }


    public static CapturedLogs of(Class<?> owner) {
        return new CapturedLogs(owner);
    }


    public List<ILoggingEvent> events() {
        return List.copyOf(appender.list);
    }


    /** {@code level} 로 남은 줄의 완성된 글이다. */
    public List<String> messages(Level level) {
        return events().stream()
            .filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }


    @Override
    public void close() {
        logger.detachAppender(appender);
        logger.setLevel(previous);
    }
}
