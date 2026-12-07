package com.bifos.assistant.admin.quality.application;

import com.bifos.assistant.admin.quality.application.dto.TaskOutcomeReportView;
import com.bifos.assistant.connector.offer.application.PurchaseTaskFacts;
import com.bifos.assistant.quality.taskoutcome.application.TaskOutcomeTasks;
import com.bifos.assistant.quality.taskoutcome.application.dto.JudgedTask;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Clock;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookChangeDates;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 판정한 구매 일을 플러그인과 주로 묶어 관리자에게 보인다(docs/features/memory/task-knowledge/spec.md 의 REQ9). 모든 그룹을 합치고
 * 사용자, 그룹, 대화, 본문은 내지 않는다. 같은 판정 규칙 버전끼리만 센다. 판정은 {@code quality.taskoutcome} 이 하고 여기는 묶기만 한다.
 */
@Service
@RequiredArgsConstructor
public class TaskOutcomeReport {

    static final String ONE_SHOT = "ONE_SHOT";
    static final String ABANDONED = "ABANDONED";
    static final String UNDECIDED = "UNDECIDED";

    private final TaskOutcomeTasks tasks;
    private final PurchaseTaskFacts facts;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;
    private final PlaybookChangeDates playbookChanges;


    /**
     * 이번 주를 포함한 최근 {@code weeks} 주의 값이다.
     *
     * @param connector 있으면 그 플러그인만 낸다
     */
    public TaskOutcomeReportView report(int weeks, String connector) {
        ZoneId zone = serviceTime.zone();
        Instant now = clock.instant();
        LocalDate thisWeek = now.atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate firstWeek = thisWeek.minusWeeks(weeks - 1L);
        Map<String, Map<LocalDate, Tally>> tallies = new HashMap<>();
        Map<String, Map<String, LocalDate>> playbookFirstWeeks = new HashMap<>();
        for (JudgedTask judged : tasks.judgedSince(firstWeek.atStartOfDay(zone).toInstant())) {
            if (connector != null && !connector.equals(judged.connector())) {
                continue;
            }
            LocalDate week = judged.endedAt().atZone(zone).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            tallies.computeIfAbsent(judged.connector(), key -> new HashMap<>()).computeIfAbsent(week, key -> new Tally())
                .add(judged.outcome(), judged.tokens());
            if (judged.playbook() != null) {
                playbookFirstWeeks.computeIfAbsent(judged.connector(), key -> new HashMap<>())
                    .merge(judged.playbook(), week, (first, next) -> first.isBefore(next) ? first : next);
            }
        }
        Map<String, Long> pending = new HashMap<>(tasks.pendingByConnector(now));
        if (connector != null) {
            pending.keySet().retainAll(List.of(connector));
        }
        Map<String, List<Instant>> changes = playbookChanges.since(firstWeek.atStartOfDay(zone).toInstant());
        var ids = new TreeSet<String>();
        ids.addAll(tallies.keySet());
        ids.addAll(pending.keySet());
        ids.addAll(changes.keySet());
        if (connector != null) {
            ids.retainAll(List.of(connector));
        }
        List<TaskOutcomeReportView.Connector> connectors = new ArrayList<>();
        for (String id : ids) {
            List<TaskOutcomeReportView.Week> rows = new ArrayList<>();
            for (LocalDate week = thisWeek; !week.isBefore(firstWeek); week = week.minusWeeks(1)) {
                LocalDate rowWeek = week;
                List<String> versions = playbookFirstWeeks.getOrDefault(id, Map.of()).entrySet().stream()
                    .filter(entry -> entry.getValue().equals(rowWeek)).map(Map.Entry::getKey).sorted().toList();
                List<String> dates = changes.getOrDefault(id, List.of()).stream()
                    .map(at -> at.atZone(zone).toLocalDate())
                    .filter(date -> !date.isBefore(rowWeek) && date.isBefore(rowWeek.plusWeeks(1)))
                    .distinct().sorted().map(LocalDate::toString).toList();
                rows.add(tallies.getOrDefault(id, Map.of()).getOrDefault(week, new Tally()).view(week, versions, dates));
            }
            connectors.add(new TaskOutcomeReportView.Connector(id, facts.titleOf(id).orElse(id), TaskOutcomeTasks.RULE_VERSION,
                pending.getOrDefault(id, 0L), List.copyOf(rows)));
        }
        return new TaskOutcomeReportView(weeks, List.copyOf(connectors));
    }


    /** 한 주의 결과별 수와 token 합이다. */
    private static final class Tally {
        private final Map<String, Long> counts = new HashMap<>();
        private long tokens;


        void add(String kind, long used) {
            counts.merge(kind, 1L, Long::sum);
            if (!UNDECIDED.equals(kind)) {
                tokens += used;
            }
        }


        TaskOutcomeReportView.Week view(LocalDate week, List<String> playbookVersions, List<String> playbookChangeDates) {
            long total = counts.values().stream().mapToLong(Long::longValue).sum();
            long undecided = count(UNDECIDED);
            long rated = total - undecided - count(ABANDONED);
            long decided = total - undecided;
            return new TaskOutcomeReportView.Week(week.toString(), total, count(ONE_SHOT), count("RETRIED"), count("HANDED_OFF"),
                count("FAILED"), count(ABANDONED), undecided, rated == 0 ? null : (double)count(ONE_SHOT) / rated,
                decided == 0 ? null : tokens / decided, playbookVersions, playbookChangeDates);
        }


        private long count(String kind) {
            return counts.getOrDefault(kind, 0L);
        }
    }
}
