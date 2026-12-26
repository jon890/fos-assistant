package com.bifos.assistant.worklog.domain.entity;

import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * 에이전트가 실행한 동작 하나의 작업 기록이다(ADR-20261203 / work-log).
 *
 * <p>칸의 뜻과 쓰는 자리는 {@code docs/features/agent/open-agent-tools/design.md} 의 「PR5 작업 기록」 이 갖는다. 이 객체에는 값을 바꾸는 메서드가 없다. 결과 채우기, 원문 지우기, 줄 지우기는
 * {@code WorkLogRepository} 의 조건부 질의로만 한다.
 */
@Entity
@Table(name = "work_log")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WorkLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "public_id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
    private UUID publicId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "agent_id", updatable = false)
    private Long agentId;

    @Column(name = "agent_name", updatable = false)
    private String agentName;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "conversation_public_id", updatable = false, columnDefinition = "BINARY(16)")
    private UUID conversationPublicId;

    @Column(name = "execution_id", updatable = false)
    private Long executionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private WorkLogKind kind;

    @Column(name = "target", nullable = false, updatable = false)
    private String target;

    @Column(name = "summary", nullable = false, updatable = false, length = 500)
    private String summary;

    @Column(name = "source_key", nullable = false, updatable = false, length = 128)
    private String sourceKey;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "result", updatable = false, length = 16)
    private WorkLogResult result;

    @Column(name = "result_at", updatable = false)
    private Instant resultAt;

    @Column(name = "raw_sealed", updatable = false, columnDefinition = "MEDIUMTEXT")
    private String rawSealed;

    @Column(name = "raw_key_id", updatable = false)
    private Long rawKeyId;

    @Column(name = "raw_erased_at", updatable = false)
    private Instant rawErasedAt;


    /** 새 줄이다. 결과는 비어 있고 원문은 이미 봉인한 값이다. */
    public static WorkLog started(Long userId, Long agentId, String agentName, UUID conversationPublicId, Long executionId,
        WorkLogKind kind, String target, String summary, String sourceKey, Instant occurredAt, String rawSealed, Long rawKeyId) {
        WorkLog log = new WorkLog();
        log.userId = userId;
        log.agentId = agentId;
        log.agentName = agentName;
        log.conversationPublicId = conversationPublicId;
        log.executionId = executionId;
        log.kind = kind;
        log.target = target;
        log.summary = summary;
        log.sourceKey = sourceKey;
        log.occurredAt = occurredAt;
        log.rawSealed = rawSealed;
        log.rawKeyId = rawKeyId;
        return log;
    }
}
