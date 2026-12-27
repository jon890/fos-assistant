package com.bifos.assistant.task.infra.repository;

import com.bifos.assistant.task.infra.projection.StopActionRow;
import com.bifos.assistant.task.infra.projection.ToolSiteRow;
import com.bifos.assistant.task.infra.projection.ToolStartRow;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 아침 브리핑이 멈춘 일을 모으는 질의다(docs/features/proactive/resume-yesterday/design.md 의 「멈춘 일 모으기」).
 *
 * <p>{@code AgentExecutionRepository} 가 파일 길이 상한에 가까워 따로 둔다.
 */
public interface BriefingStopQueries extends Repository<AgentExecution, Long> {

    /**
     * 그 사용자의 대화에서 그 시각 뒤에 만든 판정 줄과 그 시각 뒤에 넘긴 줄이다. 멈춤을 고르고, 실행 트리마다 쓴 플러그인을 알고, 만료 승인 뒤 새 줄이 있는지
     * 보려고 함께 읽는다.
     */
    @Query("select new com.bifos.assistant.task.infra.projection.StopActionRow(a.publicId, a.conversationId, a.originExecutionId,"
        + " a.connectorId, a.status, a.handoff.need, a.handoff.at, a.handoff.closedAt, a.acknowledgedAt, a.createdAt, a.decidedAt,"
        + " a.handoff.outcome)"
        + " from ConnectorAction a"
        + " where a.userId = :userId and a.conversationId is not null and a.originExecutionId is not null"
        + " and (a.createdAt >= :since or a.handoff.at >= :since)"
        + " order by a.createdAt, a.id")
    List<StopActionRow> findActionRows(@Param("userId") Long userId, @Param("since") Instant since);


    /**
     * 그 사용자가 그 시각 뒤에 시작한 실행이 시작한 도구 가운데 이름에 {@code browser} 나 {@code service_connect} 가 든 것이다. 「내 브라우저」 도구인지는
     * 부르는 쪽이 정확히 가린다.
     */
    @Query("select new com.bifos.assistant.task.infra.projection.ToolStartRow(event.executionId, event.toolName, event.calledToolName)"
        + " from ExecutionEvent event, AgentExecution e"
        + " where event.executionId = e.id and e.userId = :userId and e.startedAt >= :since and event.eventType = 'TOOL_STARTED'"
        + " and (event.toolName like '%browser%' or event.toolName like '%service_connect%'"
        + " or event.calledToolName like '%browser%' or event.calledToolName like '%service_connect%')")
    List<ToolStartRow> findBrowserToolStarts(@Param("userId") Long userId, @Param("since") Instant since);


    /**
     * 그 사용자가 그 시각 뒤에 시작한 실행이 끝낸 도구 가운데 이름에 {@code browser} 나 {@code service_connect} 가 들고 {@code detail} 이 있는 것이다.
     * 브라우저 도구의 끝 줄 {@code detail} 은 서버가 본 사이트 이름이다. 「내 브라우저」 도구인지와 사이트인지는 부르는 쪽이 가린다.
     */
    @Query("select new com.bifos.assistant.task.infra.projection.ToolSiteRow(event.executionId, event.toolName, event.detail)"
        + " from ExecutionEvent event, AgentExecution e"
        + " where event.executionId = e.id and e.userId = :userId and e.startedAt >= :since and event.eventType = 'TOOL_COMPLETED'"
        + " and event.detail is not null"
        + " and (event.toolName like '%browser%' or event.toolName like '%service_connect%')")
    List<ToolSiteRow> findBrowserToolSites(@Param("userId") Long userId, @Param("since") Instant since);


    List<AgentExecution> findByIdIn(Collection<Long> ids);


    /** 그 루트들과 그 아래 실행이다. */
    List<AgentExecution> findByIdInOrRootExecutionIdIn(Collection<Long> ids, Collection<Long> roots);


    /** 그 대화에서 그 질문 메시지로 돈 실행이다. 대화 번호로 대화 색인을 탄다. */
    List<AgentExecution> findByConversationIdAndQuestionMessageIdIn(Long conversationId, Collection<Long> messageIds);


    /** 그 대화에서 그 시각부터 내 글로 돈 루트 실행이다. 이른 것부터다. 예약 작업이나 브리핑처럼 사람이 없는 실행은 뺀다. */
    @Query("select e from AgentExecution e where e.conversationId = :conversationId and e.startedAt >= :since"
        + " and e.parentExecutionId is null and e.questionMessageId is not null and e.unattended = false"
        + " order by e.startedAt, e.id")
    List<AgentExecution> findOwnTurnsSince(@Param("conversationId") Long conversationId, @Param("since") Instant since, Pageable page);


    /** 그 사용자가 그 시각 뒤에 올리고 아직 답하지 않은 맡은 에이전트의 질문이 있는 대화다. */
    @Query("select distinct e.conversationId from AgentExecution e"
        + " where e.userId = :userId and e.conversationId is not null and e.ask.askedAt >= :since and e.ask.answeredAt is null")
    List<Long> findOpenQuestionConversations(@Param("userId") Long userId, @Param("since") Instant since);
}
