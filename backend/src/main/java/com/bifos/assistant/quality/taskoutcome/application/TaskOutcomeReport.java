package com.bifos.assistant.quality.taskoutcome.application;

import com.bifos.assistant.connector.offer.application.PurchaseTaskFacts;
import com.bifos.assistant.quality.taskoutcome.application.dto.TaskCandidate;
import com.bifos.assistant.quality.taskoutcome.application.dto.TaskOutcomeReportView;
import com.bifos.assistant.quality.taskoutcome.domain.TaskOutcomeJudge;
import com.bifos.assistant.quality.taskoutcome.domain.type.TaskOutcomeKind;
import com.bifos.assistant.quality.taskoutcome.infra.TaskOutcomeRepository;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 판정한 구매 일을 플러그인과 주로 묶어 관리자에게 보인다(docs/features/memory/task-knowledge/spec.md 의 REQ9). 모든 그룹을 합치고
 * 사용자, 그룹, 대화, 본문은 내지 않는다. 같은 판정 규칙 버전끼리만 센다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskOutcomeReport {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final TaskOutcomeRepository executions;
    private final TaskOutcomeTasks tasks;
    private final PurchaseTaskFacts facts;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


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
        for (String stored : executions.findOutcomesEndedSince(firstWeek.atStartOfDay(zone).toInstant())) {
            JsonNode outcome = read(stored);
            if (outcome == null || outcome.path("v").asInt() != TaskOutcomeJudge.VERSION || !outcome.path("connector").isString()) {
                continue;
            }
            String id = outcome.path("connector").stringValue();
            if (connector != null && !connector.equals(id)) {
                continue;
            }
            LocalDate week = Instant.parse(outcome.path("endedAt").stringValue()).atZone(zone).toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            tallies.computeIfAbsent(id, key -> new HashMap<>()).computeIfAbsent(week, key -> new Tally())
                .add(TaskOutcomeKind.valueOf(outcome.path("outcome").stringValue()), outcome.path("tokens").asLong());
        }
        Map<String, Long> pending = tasks.scope(now, false).open().stream().map(TaskCandidate::task)
            .filter(task -> connector == null || connector.equals(task.connectorId()))
            .collect(Collectors.groupingBy(task -> task.connectorId(), Collectors.counting()));
        var ids = new TreeSet<String>();
        ids.addAll(tallies.keySet());
        ids.addAll(pending.keySet());
        List<TaskOutcomeReportView.Connector> connectors = new ArrayList<>();
        for (String id : ids) {
            List<TaskOutcomeReportView.Week> rows = new ArrayList<>();
            for (LocalDate week = thisWeek; !week.isBefore(firstWeek); week = week.minusWeeks(1)) {
                rows.add(tallies.getOrDefault(id, Map.of()).getOrDefault(week, new Tally()).view(week));
            }
            connectors.add(new TaskOutcomeReportView.Connector(id, facts.titleOf(id).orElse(id), TaskOutcomeJudge.VERSION,
                pending.getOrDefault(id, 0L), List.copyOf(rows)));
        }
        return new TaskOutcomeReportView(weeks, List.copyOf(connectors));
    }


    private static JsonNode read(String stored) {
        try {
            return JSON.readTree(stored);
        } catch (RuntimeException ex) {
            log.warn("구매 일 판정 글을 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return null;
        }
    }


    /** 한 주의 결과별 수와 token 합이다. */
    private static final class Tally {
        private final Map<TaskOutcomeKind, Long> counts = new EnumMap<>(TaskOutcomeKind.class);
        private long tokens;


        void add(TaskOutcomeKind kind, long used) {
            counts.merge(kind, 1L, Long::sum);
            if (kind != TaskOutcomeKind.UNDECIDED) {
                tokens += used;
            }
        }


        TaskOutcomeReportView.Week view(LocalDate week) {
            long total = counts.values().stream().mapToLong(Long::longValue).sum();
            long undecided = count(TaskOutcomeKind.UNDECIDED);
            long rated = total - undecided - count(TaskOutcomeKind.ABANDONED);
            long decided = total - undecided;
            return new TaskOutcomeReportView.Week(week.toString(), total, count(TaskOutcomeKind.ONE_SHOT), count(TaskOutcomeKind.RETRIED),
                count(TaskOutcomeKind.HANDED_OFF), count(TaskOutcomeKind.FAILED), count(TaskOutcomeKind.ABANDONED), undecided,
                rated == 0 ? null : (double)count(TaskOutcomeKind.ONE_SHOT) / rated, decided == 0 ? null : tokens / decided);
        }


        private long count(TaskOutcomeKind kind) {
            return counts.getOrDefault(kind, 0L);
        }
    }
}
