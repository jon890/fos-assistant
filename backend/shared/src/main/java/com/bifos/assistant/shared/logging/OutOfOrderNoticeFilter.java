package com.bifos.assistant.shared.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import org.slf4j.Marker;

/**
 * Flyway 가 마이그레이션 때마다 남기는 {@code outOfOrder} 안내 한 문장만 버린다. {@code logback-spring.xml} 이 붙인다.
 *
 * <p>로거 이름과 메시지 앞부분이 모두 맞을 때만 버리므로 같은 로거의 다른 경고는 남는다.
 */
public class OutOfOrderNoticeFilter extends TurboFilter {

    private static final String LOGGER = "org.flywaydb.core.internal.command.DbMigrate";
    private static final String MESSAGE_PREFIX = "outOfOrder mode is active. Migration of schema ";


    /** {@code format} 은 {@code isWarnEnabled} 같은 등급 확인에서 비어 있다. */
    @Override
    public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable thrown) {
        if (format != null && format.startsWith(MESSAGE_PREFIX) && LOGGER.equals(logger.getName())) {
            return FilterReply.DENY;
        }
        return FilterReply.NEUTRAL;
    }
}
