package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.taskknowledge.application.dto.PlaybookCleanupCandidate;
import com.bifos.assistant.shared.contract.memory.PersonalTaskKnowledgeCleanupReason;
import com.bifos.assistant.shared.contract.memory.TaskKnowledgeCleanupReason;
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
import java.util.Set;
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


    /**
     * 요청자의 요령에서 고른 정리 후보다.
     *
     * @param unplaced 붙을 공용 절이 없는 overlay 의 번호
     */
    public Map<Long, List<PersonalTaskKnowledgeCleanupReason>> personalCandidates(List<Memory> owned, Set<Long> unplaced) {
        LocalDate cutoff = today().minusDays(rules.staleDays());
        Map<Long, List<PersonalTaskKnowledgeCleanupReason>> result = new LinkedHashMap<>();
        for (Memory item : owned) {
            if (item.retrieval() == MemoryRetrieval.ARCHIVE || !item.readable()) {
                continue;
            }
            List<PersonalTaskKnowledgeCleanupReason> reasons = new ArrayList<>();
            if (stale(item, cutoff)) {
                reasons.add(PersonalTaskKnowledgeCleanupReason.STALE);
            }
            if (failing(item)) {
                reasons.add(PersonalTaskKnowledgeCleanupReason.FAILED);
            }
            if (unplaced.contains(item.id()) && !recentlyReviewed(item, cutoff)) {
                reasons.add(PersonalTaskKnowledgeCleanupReason.UNPLACED);
            }
            if (!reasons.isEmpty()) {
                result.put(item.id(), List.copyOf(reasons));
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
            List<TaskKnowledgeCleanupReason> reasons = new ArrayList<>();
            if (stale(file, cutoff)) {
                reasons.add(TaskKnowledgeCleanupReason.STALE);
            }
            if (failing(file)) {
                reasons.add(TaskKnowledgeCleanupReason.FAILED);
            }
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


    private boolean stale(Memory item, LocalDate cutoff) {
        LocalDate revisedOn = item.updatedAt().atZone(serviceTime.zone()).toLocalDate();
        return revisedOn.isBefore(cutoff) && (item.lastUsedOn() == null || item.lastUsedOn().isBefore(cutoff)) && !recentlyReviewed(item, cutoff);
    }


    private boolean failing(Memory item) {
        return item.failureCount() >= rules.failureThreshold();
    }


    private static boolean recentlyReviewed(Memory item, LocalDate cutoff) {
        LocalDate reviewedOn = item.taskCleanupReviewedOn();
        return reviewedOn != null && !reviewedOn.isBefore(cutoff);
    }


    private LocalDate today() {
        return LocalDate.now(clock.withZone(serviceTime.zone()));
    }
}
