package com.bifos.assistant.usage.responsetime.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 실행 줄({@code agent_execution})의 응답 시간 칸만 보는 읽기 전용 모양이다. 새 테이블이 아니다.
 *
 * <p>쓰기는 {@code ResponseTimeRepository} 의 조건부 UPDATE 로만 한다. 실행 엔티티에 칸을 두지 않아 다른 흐름의 엔티티 저장이 이 값을 덮지 않는다.
 * 칸의 뜻은 {@code backend/docs/data-schema.md} 의 「agent_execution」 이, 쓰는 때는 응답 시간 추이 설계가 갖는다.
 */
@Entity
@Immutable
@Table(name = "agent_execution")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class ResponseTimeRecord {

    @Id
    private Long id;

    /** {@code CHAT} 이나 {@code EVAL}. 비면 재지 않은 실행이다. */
    @Column(name = "response_scope", length = 8, insertable = false, updatable = false)
    private String scope;

    @Column(name = "response_time_version", insertable = false, updatable = false)
    private Integer version;

    @Column(name = "response_started_at", insertable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "response_first_display_at", insertable = false, updatable = false)
    private Instant firstDisplayAt;

    @Column(name = "response_first_answer_at", insertable = false, updatable = false)
    private Instant firstAnswerAt;

    @Column(name = "response_answered_at", insertable = false, updatable = false)
    private Instant answeredAt;

    @Column(name = "response_done_at", insertable = false, updatable = false)
    private Instant doneAt;

    @Column(name = "response_outcome", length = 16, insertable = false, updatable = false)
    private String outcome;

    @Column(name = "response_kind", length = 16, insertable = false, updatable = false)
    private String kind;

    /** 제출까지의 준비 시간 칸이다. 적지 않았으면 null 이다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_prep_json", columnDefinition = "VARCHAR(512)", insertable = false, updatable = false)
    private PrepBreakdown prep;

    @Column(name = "response_seq_all", insertable = false, updatable = false)
    private Integer seqAll;

    @Column(name = "response_seq_tier", insertable = false, updatable = false)
    private Integer seqTier;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_time_all_model_calls_json", columnDefinition = "VARCHAR(512)", insertable = false, updatable = false)
    private RoundTripSummary allModelCalls;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_time_tier_model_calls_json", columnDefinition = "VARCHAR(512)", insertable = false, updatable = false)
    private RoundTripSummary tierModelCalls;
}
