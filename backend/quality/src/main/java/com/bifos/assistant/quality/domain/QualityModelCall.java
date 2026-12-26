package com.bifos.assistant.quality.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 집계가 끝날 때까지만 비서 DB 에 보관하는 호출 순번 또는 턴 종료 기록이다. 실행 줄은 평가 DB 에 있어 공개 번호로만 가리킨다. */
@Entity
@Table(name = "quality_model_call")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class QualityModelCall {

    @EmbeddedId
    private Key key;

    @Column(name = "execution_id", nullable = false, updatable = false)
    private Long executionId;

    @Column(name = "expected_count", updatable = false)
    private Integer expectedCount;


    public QualityModelCall(Key key, Long executionId, Integer expectedCount) {
        this.key = key;
        this.executionId = executionId;
        this.expectedCount = expectedCount;
    }


    @Embeddable
    public record Key(
        @JdbcTypeCode(SqlTypes.BINARY) @Column(name = "run_public_id", nullable = false, columnDefinition = "BINARY(16)") UUID runPublicId,
        @Column(name = "session_id", nullable = false, length = 128) String sessionId,
        @Column(name = "turn_key", nullable = false, columnDefinition = "CHAR(64)") String turnKey,
        @Column(name = "sequence_no", nullable = false) Integer sequenceNo) implements Serializable {
    }
}
