package com.bifos.assistant.mcp.infra;

import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 기억 출처를 가리기 위해 파일 읽기 도구의 시작 인자를 조회한다. */
public interface McpPastedTextReadRepository extends Repository<ExecutionEvent, Long> {
    @Query("""
            select event from ExecutionEvent event, AgentExecution e
            where event.executionId = e.id and e.conversationId = :conversationId
                and (:since is null or e.startedAt >= :since)
                and event.eventType = 'TOOL_STARTED' and event.toolName in :tools
            """)
    List<ExecutionEvent> readsIn(
        @Param("conversationId") Long conversationId, @Param("since") Instant since, @Param("tools") Set<String> tools);
}
