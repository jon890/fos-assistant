package com.bifos.assistant.usage.responsetime.infra;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * native 조회가 돌려준 시각 값을 {@link Instant} 로 바꾼다.
 *
 * <p>저장은 UTC 로 한다({@code hibernate.jdbc.time_zone}). Hibernate 는 native 조회의 {@code DATETIME} 을 그 UTC 달력으로 읽어 저장한 순간을 가리키는
 * {@link Timestamp} 를 만들고, Hibernate 7 은 이를 JVM 기본 시간대의 벽시계({@link LocalDateTime})로 바꿔 준다. 그래서 {@link LocalDateTime} 은
 * JVM 기본 시간대로 읽는다. UTC 로 읽으면 JVM 기본 시간대가 UTC 가 아닌 운영에서 모든 시각이 9시간 늦어진다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SqlInstants {

    public static Instant of(Object value) {
        return switch (value) {
            case null -> null;
            case Instant instant -> instant;
            case OffsetDateTime offset -> offset.toInstant();
            case ZonedDateTime zoned -> zoned.toInstant();
            case LocalDateTime local -> local.atZone(ZoneId.systemDefault()).toInstant();
            case Timestamp timestamp -> timestamp.toInstant();
            default -> throw new IllegalArgumentException("시각으로 읽을 수 없는 값이다: " + value.getClass().getSimpleName());
        };
    }
}
