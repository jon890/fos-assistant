package com.bifos.assistant.worklog.infra.repository;

import com.bifos.assistant.worklog.application.dto.WorkLogPage.AgentOption;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 화면용 조회는 모든 질의에서 요청자의 사용자 번호를 확인한다. */
public interface WorkLogReadRepository extends Repository<WorkLog, Long> {

    /** 에이전트가 지워져도 고를 수 있게 그 에이전트의 마지막 기록 이름을 쓴다. */
    @Query("SELECT new com.bifos.assistant.worklog.application.dto.WorkLogPage$AgentOption(w.agentId, w.agentName)\n" + """
        FROM WorkLog w
        WHERE w.userId = :userId AND w.id IN (
            SELECT MAX(latest.id) FROM WorkLog latest
            WHERE latest.userId = :userId AND latest.agentId IS NOT NULL GROUP BY latest.agentId)
        ORDER BY w.agentName, w.agentId
        """)
    List<AgentOption> agents(@Param("userId") Long userId);


    Optional<WorkLog> findByUserIdAndPublicIdAndRawErasedAtIsNull(Long userId, UUID publicId);
}
