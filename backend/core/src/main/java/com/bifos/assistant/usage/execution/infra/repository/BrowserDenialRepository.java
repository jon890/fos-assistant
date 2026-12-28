package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.infra.projection.BrowserDenialRow;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 실패한 화면 도구의 완료 줄을 센다. 실행 기록을 바꾸지 않는다. */
public interface BrowserDenialRepository extends Repository<ExecutionEvent, Long> {

    /**
     * 그 시각부터 시작한 실행의 화면 도구 완료 줄 가운데 실패했고 오류 요약이 있는 것을 요약과 도구 이름마다 센다. 평가 전용 사용자의 실행과
     * Control Plane 이 플러그인 도구를 막은 줄은 뺀다. 사건 표에는 시각 색인이 없어 사용자마다 실행의 {@code (user_id, started_at)} 색인으로 실행을
     * 좁힌 뒤 {@code (execution_id, sequence)} 색인으로 그 실행의 사건만 읽는다.
     */
    @Query("select new com.bifos.assistant.usage.execution.infra.projection.BrowserDenialRow(" + """
                v.errorSummary, coalesce(v.calledToolName, v.toolName), count(v))
              from AppUser u, AgentExecution e, ExecutionEvent v
             where e.userId = u.id and u.evaluation = false and e.startedAt >= :since and v.executionId = e.id
               and v.eventType = 'TOOL_COMPLETED' and v.failed = true and v.errorSummary is not null
               and (v.errorType is null or v.errorType <> 'policy_blocked')
               and (v.toolName in :names or v.calledToolName in :names)
             group by v.errorSummary, coalesce(v.calledToolName, v.toolName)
            """)
    List<BrowserDenialRow> failedSince(@Param("since") Instant since, @Param("names") Collection<String> names);
}
