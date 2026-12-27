package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface ExecutionObservationRepository extends Repository<AgentExecution, Long> {
    /** 결과를 먼저 확정한 성공 실행의 관측 상태만 갱신한다. */
    @Modifying
    @Query("""
            update AgentExecution e set e.eventObservation = 'OBSERVED'
             where e.id = :id and e.status = 'SUCCEEDED' and e.eventObservation = 'INCOMPLETE'
            """)
    int completeLateEventObservation(@Param("id") Long id);


    /** 사건을 받던 프로세스가 사라진 실행이다. 다시 붙어도 그동안의 도구 사건은 받지 못한다. */
    @Modifying
    @Query("""
            update AgentExecution e set e.eventObservation = 'INCOMPLETE'
             where e.id = :id and e.status = 'RUNNING' and e.eventObservation = 'OBSERVING'
            """)
    int interruptEventObservation(@Param("id") Long id);
}
