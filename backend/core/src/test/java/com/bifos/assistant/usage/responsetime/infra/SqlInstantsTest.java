package com.bifos.assistant.usage.responsetime.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 운영 JVM 처럼 기본 시간대를 서비스 시간대(Asia/Seoul)로 두고 native 조회의 시각 값을 읽는다. */
class SqlInstantsTest {

    private static final Instant STORED = Instant.parse("2026-12-10T01:00:00Z");

    private TimeZone before;


    @BeforeEach
    void useServiceZone() {
        before = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }


    @AfterEach
    void restoreZone() {
        TimeZone.setDefault(before);
    }


    @Test
    @DisplayName("JVM 이 한국 시간대여도 Hibernate 7 이 준 LocalDateTime 을 저장한 순간으로 읽는다(완료 시간이 9시간 크게 나오던 문제)")
    void readsHibernateLocalDateTimeAsStoredInstant() {
        // Hibernate 는 DATETIME 을 hibernate.jdbc.time_zone(UTC) 달력으로 읽은 Timestamp 를 JVM 기본 시간대의 벽시계로 바꿔 준다
        Object fromHibernate = Timestamp.from(STORED).toLocalDateTime();

        assertThat(SqlInstants.of(fromHibernate)).isEqualTo(STORED);
    }


    @Test
    @DisplayName("JVM 이 한국 시간대여도 Timestamp 는 가리키는 순간 그대로 읽는다")
    void readsTimestampAsItsInstant() {
        assertThat(SqlInstants.of(Timestamp.from(STORED))).isEqualTo(STORED);
    }
}
