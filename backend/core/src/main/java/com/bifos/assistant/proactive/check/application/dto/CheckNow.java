package com.bifos.assistant.proactive.check.application.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.Locale;

/**
 * 입력을 만드는 시각과 서비스 시간대다. 종류마다 입력의 지금 시각을 이 값으로 적는다.
 *
 * @param zoneName 입력에 적는 시간대 이름
 */
public record CheckNow(Instant instant, ZoneId zone, String zoneName) {

    public ZonedDateTime localTime() {
        return instant.atZone(zone);
    }


    /** 지금 시각 줄의 값이다. 사용자 지침이 요일을 적을 수 있어 서비스 시간대의 요일을 늘 붙인다(예: {@code 2026-12-11T07:00 (<시간대>, 금요일)}). */
    public String text() {
        return textOf(instant);
    }


    /** 다른 시각을 {@link #text} 와 같은 꼴로 적는다. */
    public String textOf(Instant at) {
        ZonedDateTime local = at.atZone(zone);
        return local.toLocalDateTime().withNano(0) + " (" + zoneName + ", "
            + local.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.KOREAN) + ")";
    }


    /** 날짜만 적는 줄의 값이다. 그 시각이 든 서비스 시간대의 날이다. */
    public LocalDate dateOf(Instant at) {
        return LocalDate.ofInstant(at, zone);
    }
}
