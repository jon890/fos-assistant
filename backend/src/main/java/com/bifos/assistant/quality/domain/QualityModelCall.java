package com.bifos.assistant.quality.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 집계가 끝날 때까지만 보관하는 호출 순번 또는 턴 종료 기록이다. */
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
        @Column(name = "quality_run_id", nullable = false) Long qualityRunId,
        @Column(name = "session_id", nullable = false, length = 128) String sessionId,
        @Column(name = "turn_key", nullable = false, columnDefinition = "CHAR(64)") String turnKey,
        @Column(name = "sequence_no", nullable = false) Integer sequenceNo) implements Serializable {
    }
}
