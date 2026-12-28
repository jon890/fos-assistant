package com.bifos.assistant.connector.connection.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;

@Embeddable
public record DetachedCompanionId(
    @Column(name = "connection_id", nullable = false) Long connectionId,
    @Column(name = "agent_id", nullable = false) Long agentId) implements Serializable {
}
