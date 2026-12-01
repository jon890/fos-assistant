package com.bifos.assistant.acp.infra;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

/** 테스트가 한 클래스의 로그를 DEBUG 까지 붙잡는다. 끝나면 {@link #close()} 로 떼고 수준을 되돌린다. */
final class AcpObservationLogs implements AutoCloseable {

    private final Logger logger;
    private final Level previous;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();


    AcpObservationLogs(Class<?> owner) {
        logger = (Logger)LoggerFactory.getLogger(owner);
        previous = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        appender.start();
        logger.addAppender(appender);
    }


    List<ILoggingEvent> at(Level level) {
        synchronized (appender) {
            return appender.list.stream().filter(event -> event.getLevel() == level).toList();
        }
    }


    List<String> messages(Level level) {
        return at(level).stream().map(ILoggingEvent::getFormattedMessage).toList();
    }


    @Override
    public void close() {
        logger.detachAppender(appender);
        logger.setLevel(previous);
    }
}
