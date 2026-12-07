package com.bifos.assistant.memory.maintenance.application;

import com.bifos.assistant.feedback.application.MaintenanceEventLog;
import com.bifos.assistant.memory.config.MemoryMaintenanceProperties;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.maintenance.application.MemoryMaintenanceRules.Proposal;
import com.bifos.assistant.usage.execution.application.ExecutionMemoryRefs;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 하루에 한 번 정해진 규칙에 걸린 개인 맥락 주제 문서를 바로 보관한다(ADR-20261015 / memory-maintenance 의 2026-12-04 개정). 규칙은
 * {@code docs/features/memory/memory-capture-rules/design.md} 의 「자동 보관(PR3)」 이 갖는다.
 *
 * <p>보관은 꺼내는 방식을 {@code ARCHIVE} 로 바꾸는 버전 하나이고 {@code /memory} 에서 되살릴 수 있다. 보관마다 {@code decision_feedback_event} 에
 * {@code MAINTENANCE_APPLIED} 를 남기고, 그날의 하루 정리 알림이 그 수를 센다. 그룹 기억과 작업 맥락 층은 보지 않는다. 보관했다가 사람이 되살린 문서는
 * 다시 보관하지 않는다. 로그에는 동작별 수만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryMaintenanceJob {

    private final MemoryRepository memories;
    private final ExecutionMemoryRefs refs;
    private final MaintenanceEventLog events;
    private final MemoryMaintenanceApplier applier;
    private final MemoryMaintenanceProperties properties;
    private final Clock clock;


    /** 하루에 한 번 돈다. 하루 정리가 하루를 나누는 서비스 시간대로 그날 하루 정리보다 앞선 시각이다. 검사에서는 {@code -} 로 끈다. */
    @Scheduled(cron = "${assistant.memory.maintenance.cron}", zone = "${assistant.service-time.zone}")
    public void runScheduled() {
        run(clock.instant());
    }


    /**
     * 모든 사용자의 문서에 규칙을 돌려 보관한다.
     *
     * @return 동작별로 보관한 문서 수
     */
    public Map<String, Integer> run(Instant now) {
        return runFor(now, null);
    }


    /**
     * 정한 사용자의 문서에만 규칙을 돌린다. 다른 사용자의 문서를 건드리지 않고 정비 작업을 확인하는 검사가 쓴다.
     *
     * @param ownerUserIds 문서의 주인. null 이면 모든 사용자다
     * @return 동작별로 보관한 문서 수
     */
    public Map<String, Integer> runFor(Instant now, Collection<Long> ownerUserIds) {
        List<Memory> active = memories.findAll(MemoryQueries.activePersonalTopicsOf(ownerUserIds, null), Sort.by("id"));
        Instant idleSince = now.minus(Duration.ofDays(properties.archiveIdleDays()));
        List<Proposal> proposals = new ArrayList<>(MemoryMaintenanceRules.archive(
            active, refs.loadedSince(idleSince), events.unwantedCounts(), properties.archiveIdleDays(), now));
        proposals.addAll(MemoryMaintenanceRules.dedup(active));
        Map<String, Integer> applied = new LinkedHashMap<>();
        applied.put(MemoryMaintenanceRules.ARCHIVE, 0);
        applied.put(MemoryMaintenanceRules.DEDUP, 0);
        Set<Long> seen = new HashSet<>();
        for (Proposal proposal : proposals) {
            // 두 규칙에 함께 걸린 문서는 앞 규칙 하나로 보관한다
            if (!seen.add(proposal.memory().id())) {
                continue;
            }
            try {
                if (applier.apply(proposal, now)) {
                    applied.merge(proposal.action(), 1, Integer::sum);
                }
            } catch (RuntimeException ex) {
                log.warn("memory maintenance failed memoryId={} action={}", proposal.memory().id(), proposal.action(), ex);
            }
        }
        log.info(
            "memory maintenance archived archive={} dedup={}",
            applied.get(MemoryMaintenanceRules.ARCHIVE),
            applied.get(MemoryMaintenanceRules.DEDUP));
        return applied;
    }
}
