package com.bifos.assistant.notification.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * 한 사용자의 조용한 시간이다. 이 시간에는 알림을 기기로 보내지 않는다(알림 스펙 REQ11). 시각을 판단하는 규칙은 이 타입만 갖는다.
 *
 * <p>시작 시각부터 끝 시각 전까지 조용하다. 끝이 시작보다 이르면 다음 날 끝난다.
 *
 * @param enabled 조용한 시간을 쓰는가. 꺼도 정해 둔 시각은 남긴다
 * @param start 조용해지는 시각
 * @param end 다시 보내는 시각
 */
public record QuietHours(boolean enabled, LocalTime start, LocalTime end) {


    /** 정하지 않은 사용자의 조용한 시간이다. */
    public static final QuietHours DEFAULT = new QuietHours(true, LocalTime.of(22, 0), LocalTime.of(7, 0));

    public QuietHours {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (enabled && start.equals(end)) {
            throw new IllegalArgumentException("quiet hours start and end must differ");
        }
    }


    /** 그 시각이 조용한 시간인가. */
    public boolean quietAt(Instant now, ZoneId zone) {
        if (!enabled) {
            return false;
        }
        LocalTime time = now.atZone(zone).toLocalTime();
        boolean started = !time.isBefore(start);
        boolean notEnded = time.isBefore(end);
        return overnight() ? started || notEnded : started && notEnded;
    }


    /** 그 시각이 든 조용한 시간이 끝나는 때다. 조용한 시간이 아니면 {@code now} 다. */
    public Instant endAfter(Instant now, ZoneId zone) {
        if (!quietAt(now, zone)) {
            return now;
        }
        ZonedDateTime local = now.atZone(zone);
        LocalDate day = local.toLocalTime().isBefore(end) ? local.toLocalDate() : local.toLocalDate().plusDays(1);
        return day.atTime(end).atZone(zone).toInstant();
    }


    /** 자정을 넘겨 다음 날 끝나는가. 모아 보내는 알림이 「밤사이」 라고 말해도 되는지 정한다. */
    public boolean overnight() {
        return end.isBefore(start);
    }
}
