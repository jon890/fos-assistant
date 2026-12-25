package com.bifos.assistant.memory.maintenance.application;

import com.bifos.assistant.feedback.application.MaintenanceEventLog;
import com.bifos.assistant.memory.config.MemoryMaintenanceProperties;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.maintenance.application.MemoryMaintenanceRules.Proposal;
import com.bifos.assistant.memory.maintenance.domain.type.MaintenanceAction;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.usage.execution.application.ExecutionMemoryRefs;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

/**
 * 하루에 한 번 정해진 규칙에 걸린 개인 맥락 주제 문서를 바로 보관한다(ADR-20261015 / memory-maintenance 의 2026-12-04 개정). 규칙은
 * {@code docs/features/memory/memory-capture-rules/design.md} 의 「자동 보관(PR3)」 이 갖는다.
 *
 * <p>보관은 꺼내는 방식을 {@code ARCHIVE} 로 바꾸는 버전 하나이고 {@code /memory} 에서 되살릴 수 있다. 보관마다 {@code decision_feedback_event} 에
 * {@code MAINTENANCE_APPLIED} 를 남기고, 그날의 하루 정리 알림이 그 수를 센다. 그룹 기억과 작업 맥락 층은 보지 않는다. 보관했다가 사람이 되살린 그대로인 문서는
 * 다시 보관하지 않는다. 하루 한 번 여는 일은 {@code proactive} 의 {@code MemoryMaintenanceSchedule} 이 하루 정리 스위치를 보고 한다. 로그에는 동작별 수만 남긴다.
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
    private final MemoryExecutionReads executionReads;


    /**
     * 모든 사용자의 문서에 규칙을 돌려 보관한다.
     *
     * @return 동작별로 보관한 문서 수
     */
    public Map<MaintenanceAction, Integer> run(Instant now) {
        return runFor(now, null);
    }


    /**
     * 정한 사용자의 문서에만 규칙을 돌린다. 다른 사용자의 문서를 건드리지 않고 정비 작업을 확인하는 검사가 쓴다.
     *
     * @param ownerUserIds 문서의 주인. null 이면 모든 사용자다
     * @return 동작별로 보관한 문서 수
     */
    public Map<MaintenanceAction, Integer> runFor(Instant now, Collection<Long> ownerUserIds) {
        // 가림이 있는 기억은 보지 않는다. 실행에서 빠진 기억이 쓰이지 않은 것으로 세어져 보관되지 않게 한다(user-profile 설계 「가린 글로 읽기」)
        // 이어서 할 일 습관 문서는 규칙에서 뺀다. 오래 안 쓰여도 멈춤 기록이 남아야 하고, 요약만 다른 문서를 사본으로 볼 수 있다(next-step-habit 설계)
        // 묶음도 뺀다. 몇 달 뒤의 예매가 끝나기 전에 치워질 수 있다. 끝난 묶음은 하루 정리의 모델이 보관한다(linked-change 설계)
        List<Memory> active = executionReads.withoutHeld(memories.findAll(MemoryQueries.activePersonalTopicsOf(ownerUserIds, null), Sort.by("id")))
            .stream()
            .filter(memory -> !MemoryTopics.guarded(memory.documentKey()))
            .toList();
        Instant idleSince = now.minus(Duration.ofDays(properties.archiveIdleDays()));
        Map<MaintenanceAction, Integer> applied = new EnumMap<>(MaintenanceAction.class);
        applied.put(MaintenanceAction.ARCHIVE, 0);
        applied.put(MaintenanceAction.DEDUP, 0);
        Set<Long> archived = new HashSet<>();
        for (Proposal proposal : MemoryMaintenanceRules.archive(
            active, refs.loadedSince(idleSince), events.unwantedCounts(), properties.archiveIdleDays(), now)) {
            apply(proposal, now, applied, archived);
        }
        // 같은 글은 앞 규칙이 보관하고 남은 문서로 센다. 남길 쪽이 이미 보관됐는데 사본까지 보관하면 쓸 사본이 하나도 남지 않는다
        List<Memory> remaining = active.stream().filter(memory -> !archived.contains(memory.id())).toList();
        for (Proposal proposal : MemoryMaintenanceRules.dedup(remaining)) {
            apply(proposal, now, applied, archived);
        }
        log.info(
            "memory maintenance archived archive={} dedup={}",
            applied.get(MaintenanceAction.ARCHIVE),
            applied.get(MaintenanceAction.DEDUP));
        return applied;
    }


    /** 문서 하나를 보관한다. 실패하면 그 문서만 남기고 다음 문서로 간다. */
    private void apply(Proposal proposal, Instant now, Map<MaintenanceAction, Integer> applied, Set<Long> archived) {
        try {
            if (applier.apply(proposal, now)) {
                applied.merge(proposal.action(), 1, Integer::sum);
                archived.add(proposal.memory().id());
            }
        } catch (RuntimeException ex) {
            log.warn("memory maintenance failed memoryId={} action={}", proposal.memory().id(), proposal.action(), ex);
        }
    }
}
