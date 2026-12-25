package com.bifos.assistant.memory.maintenance.application;

import com.bifos.assistant.feedback.application.MaintenanceEventLog;
import com.bifos.assistant.feedback.domain.MaintenanceDetail;
import com.bifos.assistant.memory.application.MemoryArchiving;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.maintenance.application.MemoryMaintenanceRules.Proposal;
import java.time.Instant;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 규칙이 고른 문서 하나를 보관하고 보관 사건을 남긴다. 문서마다 트랜잭션을 나눠 한 문서의 실패가 그날의 다른 보관을 되돌리지 않게 한다.
 */
@Component
@RequiredArgsConstructor
class MemoryMaintenanceApplier {

    /** 규칙 보관 버전의 바뀐 까닭의 앞부분이다. 하루 정리의 {@code organize:} 와 겹치지 않아 그 알림의 "정리" 로 세지 않는다. */
    static final String REASON_PREFIX = "maintenance:";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MemoryRepository memories;
    private final MemoryArchiving archiving;
    private final MaintenanceEventLog events;


    /**
     * 문서를 잠가 다시 보고 보관한다. 규칙이 읽은 뒤 바뀌었거나(버전), 이미 보관했거나, 사람이 되살린 그대로면 그대로 둔다.
     *
     * @return 보관했으면 참
     */
    @Transactional
    public boolean apply(Proposal proposal, Instant now) {
        Memory seen = proposal.memory();
        Memory locked = memories.findByIdForUpdate(seen.id()).orElse(null);
        if (locked == null || locked.revision() != seen.revision() || archiving.restoredUnchanged(locked)) {
            return false;
        }
        int before = locked.revision();
        if (!archiving.archiveByRule(locked, REASON_PREFIX + proposal.action().toLowerCase(Locale.ROOT))) {
            return false;
        }
        events.applied(
            locked.ownerUserId(),
            locked.id(),
            proposal.action(),
            before,
            MaintenanceDetail.applied(MemoryMaintenanceRules.RULE_VERSION, JSON.valueToTree(proposal.evidence())),
            now);
        return true;
    }
}
