package com.bifos.assistant.admin.quality.application;

import com.bifos.assistant.admin.quality.application.dto.BrowserGuideReportView;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookChangeDates;
import com.bifos.assistant.quality.browserguide.application.BrowserGuideReads;
import com.bifos.assistant.quality.browserguide.application.dto.JudgedRun;
import com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 화면 도구를 쓴 실행을 주별로 묶어 공통 요령을 먼저 읽은 비율을 낸다. 판정은 {@code quality.browserguide} 가 하고 여기는 묶기만 한다. 일이 한 번에 끝난
 * 비율({@link TaskOutcomeReport})과 같은 주 나눔을 쓴다.
 */
@Service
@RequiredArgsConstructor
public class BrowserGuideReport {

    private final BrowserGuideReads reads;
    private final PlaybookChangeDates playbookChanges;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /** 이번 주를 포함한 최근 {@code weeks} 주의 값이다. 실행 시작 시각으로 주를 나눈다. */
    public BrowserGuideReportView report(int weeks) {
        ZoneId zone = serviceTime.zone();
        LocalDate thisWeek = clock.instant().atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate firstWeek = thisWeek.minusWeeks(weeks - 1L);
        Instant since = firstWeek.atStartOfDay(zone).toInstant();
        Map<LocalDate, Map<BrowserGuideVerdict, Long>> tallies = new HashMap<>();
        for (JudgedRun run : reads.judgedSince(since)) {
            LocalDate week = run.startedAt().atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            tallies.computeIfAbsent(week, key -> new HashMap<>()).merge(run.verdict(), 1L, Long::sum);
        }
        List<LocalDate> changes = playbookChanges.commonSince(since).stream().map(at -> at.atZone(zone).toLocalDate()).toList();
        List<BrowserGuideReportView.Week> rows = new ArrayList<>();
        for (LocalDate week = thisWeek; !week.isBefore(firstWeek); week = week.minusWeeks(1)) {
            LocalDate rowWeek = week;
            Map<BrowserGuideVerdict, Long> counts = tallies.getOrDefault(week, Map.of());
            long readFirst = counts.getOrDefault(BrowserGuideVerdict.READ_FIRST, 0L);
            long runs = readFirst + counts.getOrDefault(BrowserGuideVerdict.SKIPPED, 0L);
            List<String> dates = changes.stream().filter(date -> !date.isBefore(rowWeek) && date.isBefore(rowWeek.plusWeeks(1)))
                .distinct().sorted().map(LocalDate::toString).toList();
            rows.add(new BrowserGuideReportView.Week(week.toString(), runs, readFirst, counts.getOrDefault(BrowserGuideVerdict.UNDECIDED, 0L),
                runs == 0 ? null : (double)readFirst / runs, dates));
        }
        return new BrowserGuideReportView(List.copyOf(rows));
    }
}
