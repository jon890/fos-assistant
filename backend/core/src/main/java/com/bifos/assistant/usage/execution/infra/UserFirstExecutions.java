package com.bifos.assistant.usage.execution.infra;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 사용자의 가장 이른 실행 시작 시각을 묻는 저장소다. 완료한 일이 더 거슬러 볼 기록이 있는지 본다(docs/features/agent/work-tree/design.md 의
 * 「완료 열 넓히기(PR1)」). {@code AgentExecutionRepository} 가 파일 길이 상한에 닿아 따로 둔다.
 */
public interface UserFirstExecutions extends Repository<AgentExecution, Long> {

    /** 그 사용자의 가장 이른 실행 시작 시각이다. 실행이 없으면 null 이다. 색인 {@code ix_execution_user_started} 의 앞쪽만 읽는다. */
    @Query("select min(e.startedAt) from AgentExecution e where e.userId = :userId")
    Instant findFirstStartedAt(@Param("userId") Long userId);
}
