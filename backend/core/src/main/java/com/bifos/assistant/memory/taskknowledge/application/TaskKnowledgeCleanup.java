package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookCleanupCandidate;
import com.bifos.assistant.memory.taskknowledge.application.dto.TaskKnowledgeCleanupReason;
import com.bifos.assistant.memory.taskknowledge.config.TaskKnowledgeCleanupProperties;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 목록의 사용 날짜와 실패 기록에서 정리 후보를 계산한다. */
@Service
@RequiredArgsConstructor
public class TaskKnowledgeCleanup {

    private final TaskKnowledgeRepository entries;
    private final TaskKnowledgeCleanupProperties rules;
    private final Clock clock;
    private final ServiceTimeProperties serviceTime;


    public Map<Long, List<TaskKnowledgeCleanupReason>> personalCandidates(List<Memory> owned) {
        List<Memory> active = owned.stream().filter(item -> item.retrieval() != MemoryRetrieval.ARCHIVE && item.readable()).toList();
        var bySite = active.stream().map(TaskKnowledge::siteOf).filter(Objects::nonNull)
            .collect(Collectors.groupingBy(site -> site, Collectors.counting()));
        LocalDate cutoff = today().minusDays(rules.staleDays());
        Map<Long, List<TaskKnowledgeCleanupReason>> result = new LinkedHashMap<>();
        for (Memory item : active) {
            boolean overlap = bySite.getOrDefault(TaskKnowledge.siteOf(item), 0L) > rules.overlapLimit();
            List<TaskKnowledgeCleanupReason> reasons = reasons(item, cutoff, overlap);
            if (!reasons.isEmpty()) {
                result.put(item.id(), reasons);
            }
        }
        return result;
    }


    @Transactional(readOnly = true)
    public Map<String, List<PlaybookCleanupCandidate>> publicCandidates() {
        LocalDate cutoff = today().minusDays(rules.staleDays());
        Map<String, List<PlaybookCleanupCandidate>> result = new LinkedHashMap<>();
        for (Memory file : entries.publicFiles()) {
            String path = PlaybookFormat.pathOf(file.documentKey());
            List<TaskKnowledgeCleanupReason> reasons = new ArrayList<>(reasons(file, cutoff, false));
            List<String> overlap = file.taskCommonOverlap() == null ? List.of() : List.copyOf(file.taskCommonOverlap());
            if (!overlap.isEmpty()) {
                reasons.add(TaskKnowledgeCleanupReason.COMMON_OVERLAP);
            }
            if (path != null && !reasons.isEmpty()) {
                result.computeIfAbsent(PlaybookFormat.siteOf(file.documentKey()), unused -> new ArrayList<>())
                    .add(new PlaybookCleanupCandidate(path, List.copyOf(reasons), overlap));
            }
        }
        return result;
    }


    @Transactional
    public void keepPublic(String site, String path, int expectedRevision) {
        String key = ServicePlaybookEdits.fileKey(site, path);
        Memory file = entries.lockPublicFile(key).orElseThrow(ServicePlaybookEdits::notFound);
        TaskKnowledge.requireRevision(file, expectedRevision);
        keep(file);
        // 관리자가 남은 겹친 줄을 보고 그대로 두기로 정했다. 같은 본문을 다시 저장하지 않아도 표시가 사라진다(브라우저 공통 요령 설계 DECISION10)
        entries.clearCommonOverlap(file.id());
    }


    void keep(Memory item) {
        entries.keep(item.id(), item.revision(), today());
    }


    private List<TaskKnowledgeCleanupReason> reasons(Memory item, LocalDate cutoff, boolean overlap) {
        LocalDate revisedOn = item.updatedAt().atZone(serviceTime.zone()).toLocalDate();
        LocalDate reviewedOn = item.taskCleanupReviewedOn();
        boolean recentlyReviewed = reviewedOn != null && !reviewedOn.isBefore(cutoff);
        List<TaskKnowledgeCleanupReason> reasons = new ArrayList<>();
        if (revisedOn.isBefore(cutoff) && (item.lastUsedOn() == null || item.lastUsedOn().isBefore(cutoff)) && !recentlyReviewed) {
            reasons.add(TaskKnowledgeCleanupReason.STALE);
        }
        if (overlap && !recentlyReviewed) {
            reasons.add(TaskKnowledgeCleanupReason.OVERLAP);
        }
        if (item.failureCount() >= rules.failureThreshold()) {
            reasons.add(TaskKnowledgeCleanupReason.FAILED);
        }
        return reasons;
    }


    private LocalDate today() {
        return LocalDate.now(clock.withZone(serviceTime.zone()));
    }
}
