package com.bifos.assistant.feedback.application;

import com.bifos.assistant.feedback.domain.entity.FeedbackEvent;
import com.bifos.assistant.feedback.domain.MaintenanceDetail;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.feedback.infra.FeedbackEventRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 기억 정비 사건을 남기고 읽는다(ADR-20261015 / memory-maintenance).
 *
 * <p>{@link DecisionFeedbackRecorder} 와 달리 부르는 쪽의 트랜잭션 안에서 바로 저장한다. 보관과 사건이 함께 남거나 함께 빠져야 하고, 이 사건은
 * 관측용이 아니라 정비 규칙과 하루 정리 알림이 읽는 상태이기 때문이다. 제목과 본문은 받지 않는다.
 */
@Component
@RequiredArgsConstructor
public class MaintenanceEventLog {

    private static final List<FeedbackEventType> UNWANTED = List.of(FeedbackEventType.MARKED_IRRELEVANT, FeedbackEventType.MARKED_WRONG);

    private final FeedbackEventRepository events;


    /**
     * 정비 작업이 문서를 바로 보관한 사건을 남긴다. 주체는 시스템이다.
     *
     * @param revision 보관하기 전의 버전
     */
    @Transactional
    public FeedbackEvent applied(Long userId, Long memoryId, String action, int revision, MaintenanceDetail detail, Instant at) {
        return events.save(FeedbackEvent.maintenance(
            userId, memoryId, FeedbackEventType.MAINTENANCE_APPLIED, FeedbackActor.SYSTEM, revision, action, detail, at));
    }


    /** 그 사용자의 그때 뒤 정비 작업이 보관한 수다. 하루 정리 알림이 규칙 보관을 함께 센다. */
    @Transactional(readOnly = true)
    public long appliedSince(Long userId, Instant since) {
        return events.countByUserIdAndEventTypeAndOccurredAtGreaterThanEqual(userId, FeedbackEventType.MAINTENANCE_APPLIED, since);
    }


    /** 「관련 없음」 이나 「틀림」 단추 사건이 있는 기억의 번호와 그 수다. 누른 사람은 묻지 않는다. */
    @Transactional(readOnly = true)
    public Map<Long, Long> unwantedCounts() {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : events.countSubjectKeysOfTypes(UNWANTED)) {
            String key = (String)row[0];
            if (FeedbackSubjectType.ofKey(key) == FeedbackSubjectType.MEMORY) {
                counts.put(Long.parseLong(key.substring(FeedbackSubjectType.MEMORY.key("").length())), ((Number)row[1]).longValue());
            }
        }
        return counts;
    }
}
