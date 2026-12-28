package com.bifos.assistant.connector.connection.infra.repository;

import com.bifos.assistant.connector.connection.domain.entity.DetachedCompanion;
import com.bifos.assistant.connector.connection.domain.entity.DetachedCompanionId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DetachedCompanionRepository extends JpaRepository<DetachedCompanion, DetachedCompanionId> {

    void deleteByIdAgentId(Long agentId);
}
