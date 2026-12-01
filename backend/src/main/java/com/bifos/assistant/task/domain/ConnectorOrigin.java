package com.bifos.assistant.task.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * 플러그인이 선언한 정기 작업으로 만든 작업이 그 선언을 가리키는 칸이다(docs/features/proactive/spending-review/design.md 의 「task 의 새 컬럼」).
 * 사람이 만든 작업은 세 칸이 모두 비어 이 값이 없다.
 *
 * @param connectorId 그 정기 작업을 선언한 플러그인 id
 * @param taskKey 그 선언의 {@code id}
 * @param pausedAt 연결 해제가 이 작업을 멈춘 시각. 다시 연결할 때 다시 켤 작업을 알아본다. 사람이 상태를 바꾸면 비운다
 */
@Embeddable
public record ConnectorOrigin(
    @Column(name = "connector_id", length = 64) String connectorId,
    @Column(name = "connector_task_key", length = 40) String taskKey,
    @Column(name = "connector_paused_at") Instant pausedAt) {

    public ConnectorOrigin {
        Objects.requireNonNull(connectorId, "connectorId");
        Objects.requireNonNull(taskKey, "taskKey");
        pausedAt = pausedAt == null ? null : pausedAt.truncatedTo(ChronoUnit.MICROS);
    }


    ConnectorOrigin pausedAt(Instant at) {
        return new ConnectorOrigin(connectorId, taskKey, Objects.requireNonNull(at, "at"));
    }


    ConnectorOrigin withoutPause() {
        return pausedAt == null ? this : new ConnectorOrigin(connectorId, taskKey, null);
    }
}
