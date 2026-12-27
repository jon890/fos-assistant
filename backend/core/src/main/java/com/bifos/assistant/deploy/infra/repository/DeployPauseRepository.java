package com.bifos.assistant.deploy.infra.repository;

import com.bifos.assistant.deploy.domain.entity.DeployPause;
import com.bifos.assistant.deploy.domain.type.PauseCloseReason;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeployPauseRepository extends JpaRepository<DeployPause, Long> {

    Optional<DeployPause> findByOpenSlot(String openSlot);


    /** 열린 줄에만 끊길 일이 없다고 답한 시각을 적는다. 이미 적었으면 바꾸지 않는다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update DeployPause p set p.drainedAt = :at where p.id = :id and p.closedAt is null and p.drainedAt is null")
    int markDrained(@Param("id") Long id, @Param("at") Instant at);


    /** 열린 줄만 닫는다. 이미 닫힌 줄이면 0 을 돌려줘 두 번 닫히지 않는다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update DeployPause p set p.closedAt = :at, p.closeReason = :reason, p.openSlot = null"
        + " where p.id = :id and p.closedAt is null")
    int close(@Param("id") Long id, @Param("reason") PauseCloseReason reason, @Param("at") Instant at);
}
