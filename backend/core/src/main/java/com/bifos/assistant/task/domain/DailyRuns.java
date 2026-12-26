package com.bifos.assistant.task.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.scheduling.support.CronExpression;

/**
 * 되풀이하는 작업이 하루에 몇 번 도는지 센다(docs/features/proactive/condition-watch/design.md 의 「하루 한도」). 도구와 화면이 이 계산 하나를 함께 쓴다.
 *
 * <p>내일부터 7일의 달력 하루(서비스 시간대)마다 세어 가장 많은 하루를 본다. 오늘은 이미 지난 시각이 빠져 적게 나오므로 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DailyRuns {

    private static final int DAYS = 7;


    /** 그 cron 들을 합쳐 가장 많이 도는 하루의 횟수다. */
    public static int busiest(Collection<String> crons, ZoneId zone, Clock clock) {
        LocalDate first = LocalDate.ofInstant(clock.instant(), zone).plusDays(1);
        Instant start = first.atStartOfDay(zone).toInstant();
        Instant end = first.plusDays(DAYS).atStartOfDay(zone).toInstant();
        Map<LocalDate, Integer> perDay = new HashMap<>();
        for (String expression : crons) {
            CronExpression cron = TaskSchedule.parseCron(expression);
            Instant next = TaskSchedule.nextAfter(cron, zone, start.minusNanos(1));
            while (next != null && next.isBefore(end)) {
                perDay.merge(next.atZone(zone).toLocalDate(), 1, Integer::sum);
                next = TaskSchedule.nextAfter(cron, zone, next);
            }
        }
        return perDay.values().stream().mapToInt(Integer::intValue).max().orElse(0);
    }
}
