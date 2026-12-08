package com.bifos.assistant.usage.responsetime.infra;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * native 조회가 돌려준 시각 값을 {@link Instant} 로 바꾼다.
 *
 * <p>같은 칸이 H2 에서는 시간대가 있는 값({@link OffsetDateTime}), MySQL 에서는 시간대가 없는 값({@link LocalDateTime} 이나 {@link Timestamp})으로 온다.
 * 저장은 UTC 로 하므로({@code hibernate.jdbc.time_zone}) 시간대가 없는 값은 UTC 로 읽는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SqlInstants {

    public static Instant of(Object value) {
        return switch (value) {
            case null -> null;
            case Instant instant -> instant;
            case OffsetDateTime offset -> offset.toInstant();
            case ZonedDateTime zoned -> zoned.toInstant();
            case LocalDateTime local -> local.toInstant(ZoneOffset.UTC);
            case Timestamp timestamp -> timestamp.toLocalDateTime().toInstant(ZoneOffset.UTC);
            default -> throw new IllegalArgumentException("시각으로 읽을 수 없는 값이다: " + value.getClass().getSimpleName());
        };
    }
}
