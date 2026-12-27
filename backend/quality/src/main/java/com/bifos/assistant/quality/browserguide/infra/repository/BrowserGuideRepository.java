package com.bifos.assistant.quality.browserguide.infra.repository;

import com.bifos.assistant.quality.browserguide.infra.projection.FirstTurnReadRow;
import com.bifos.assistant.quality.browserguide.infra.projection.GuideReadRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 브라우저 공통 요령을 먼저 읽었는지 셀 실행과 읽기 줄을 읽는다. 실행 기록을 바꾸지 않는다. */
public interface BrowserGuideRepository extends Repository<AgentExecution, Long> {

    /**
     * 기간 안에 시작한 실행 가운데 화면 도구 이름이 적힌 사건이 있는 것이다. 평가 전용 사용자의 실행은 뺀다. 사용자마다 {@code (user_id, started_at)} 색인으로
     * 찾는다. 중계 호출은 완료 사건의 실제 이름으로 찾는다.
     */
    @Query("""
            select e from AppUser u, AgentExecution e
             where e.userId = u.id and u.evaluation = false and e.startedAt >= :since
               and exists (select v.id from ExecutionEvent v where v.executionId = e.id
                    and (v.toolName in :names or v.calledToolName in :names))
            """)
    List<AgentExecution> screenRunsSince(@Param("since") Instant since, @Param("names") Collection<String> names);


    /** 그 실행들이 공통 요령 본문을 읽은 줄이다. */
    @Query("select new com.bifos.assistant.quality.browserguide.infra.projection.GuideReadRow(s.id.executionId, s.toolCallId, s.createdAt) " + """
              from ExecutionContextSource s
             where s.id.executionId in :ids and s.source = 'TASK_KNOWLEDGE_READ' and s.sourceRef like :prefix
            """)
    List<GuideReadRow> guideReads(@Param("ids") Collection<Long> ids, @Param("prefix") String prefix);


    /**
     * 그 대화들에서 공통 요령 본문을 처음 읽은 루트 turn 의 시작 시각이다. 맡긴 하위 작업과 사람 없는 실행은 turn 이 아니라 뺀다.
     */
    @Query("select new com.bifos.assistant.quality.browserguide.infra.projection.FirstTurnReadRow(e.conversationId, min(e.startedAt)) " + """
              from AgentExecution e
             where e.conversationId in :conversationIds and e.rootExecutionId is null and e.subtaskId is null and e.unattended = false
               and exists (select s.id.position from ExecutionContextSource s where s.id.executionId = e.id
                    and s.source = 'TASK_KNOWLEDGE_READ' and s.sourceRef like :prefix)
             group by e.conversationId
            """)
    List<FirstTurnReadRow> firstTurnReads(@Param("conversationIds") Collection<Long> conversationIds, @Param("prefix") String prefix);
}
