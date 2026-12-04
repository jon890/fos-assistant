package com.bifos.assistant.chat.conversation.infra;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.worklog.application.dto.WorkLogPage.Entry;
import com.bifos.assistant.worklog.application.port.VisibleWorkLogEntries;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 작업 기록 목록에 대화와 실행으로 가는 주소를 붙인다. */
public interface VisibleWorkLogRepository extends VisibleWorkLogEntries, Repository<Conversation, Long> {

    /**
     * 대화와 실행의 번호는 지금도 요청자가 열 수 있을 때만 돌려준다.
     * 같은 시각의 줄은 저장 번호로 순서를 정한다.
     */
    @Override
    @Query("""
        SELECT new com.bifos.assistant.worklog.application.dto.WorkLogPage$Entry(
            w.publicId, w.agentName, c.publicId, e.id,
            CASE WHEN w.rawErasedAt IS NOT NULL OR (w.conversationPublicId IS NOT NULL AND c.id IS NULL)
                      OR (w.executionId IS NOT NULL AND e.id IS NULL)
                 THEN true ELSE false END,
            w.kind, w.target, w.summary, w.occurredAt, w.result,
            CASE WHEN w.rawErasedAt IS NOT NULL THEN true ELSE false END,
            CASE WHEN w.rawSealed IS NOT NULL AND w.rawKeyId IS NOT NULL AND w.rawErasedAt IS NULL
                 THEN true ELSE false END)
        FROM WorkLog w
        LEFT JOIN Conversation c ON c.publicId = w.conversationPublicId AND c.userId = w.userId
            AND c.deletedAt IS NULL AND w.rawErasedAt IS NULL
        LEFT JOIN AgentExecution e ON e.id = w.executionId AND e.userId = w.userId
            AND w.rawErasedAt IS NULL AND (w.conversationPublicId IS NULL OR c.id IS NOT NULL)
        LEFT JOIN WorkLog cursor ON cursor.publicId = :cursor AND cursor.userId = w.userId
        WHERE w.userId = :userId
            AND (:agentId IS NULL OR w.agentId = :agentId)
            AND (:kind IS NULL OR w.kind = :kind)
            AND (:cursor IS NULL OR w.occurredAt < cursor.occurredAt
                OR (w.occurredAt = cursor.occurredAt AND w.id < cursor.id))
        ORDER BY w.occurredAt DESC, w.id DESC
        """)
    List<Entry> page(@Param("userId") Long userId, @Param("agentId") Long agentId, @Param("kind") WorkLogKind kind,
        @Param("cursor") UUID cursor, Pageable page);
}
