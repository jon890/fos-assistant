package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.domain.ExecutionContextSource;
import com.bifos.assistant.usage.execution.domain.ExecutionContextSourceId;
import com.bifos.assistant.usage.execution.infra.projection.TaskKnowledgeReadRow;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExecutionContextSourceRepository
    extends
        JpaRepository<ExecutionContextSource, ExecutionContextSourceId> {

    /** 실행 하나에 실은 항목을 실은 순서대로 읽는다. */
    List<ExecutionContextSource> findByIdExecutionIdOrderByIdPositionAsc(Long executionId);


    /**
     * 트리에 담긴 실행들의 항목을 한 번에 읽는다. 기본 키 순서 그대로다.
     *
     * <p>실행 번호가 비어 있으면 부르지 않는다. 빈 {@code in} 절은 데이터베이스마다 다르게 동작한다.
     */
    List<ExecutionContextSource> findByIdExecutionIdInOrderByIdExecutionIdAscIdPositionAsc(
        Collection<Long> executionIds);


    /**
     * 실행들의 항목 가운데 그 출처들이고 그 방식으로 실은 줄만 실행 번호, 실은 순서대로 읽는다. 걸러진 줄은 읽지 않는다.
     *
     * <p>실행 번호나 출처가 비어 있으면 부르지 않는다. 빈 {@code in} 절은 데이터베이스마다 다르게 동작한다.
     */
    List<ExecutionContextSource> findByIdExecutionIdInAndSourceInAndBodyModeOrderByIdExecutionIdAscIdPositionAsc(
        Collection<Long> executionIds, Collection<String> sources, String bodyMode);


    /**
     * 그때 뒤에 실린 줄의 원래 기록 참조를 중복 없이 낸다. 출처와 방식은 가리지 않는다. 정비 규칙이 기간 안에 한 번이라도 실린 기억을
     * 가려내려고 읽는다.
     */
    @Query("select distinct source.sourceRef from ExecutionContextSource source"
        + " where source.createdAt >= :since and source.sourceRef like 'memory:%'")
    List<String> findMemoryRefsLoadedSince(@Param("since") Instant since);


    /** 그 일에 포함된 실행에서 작업 지식을 읽은 참조를 읽은 순서대로 낸다. */
    @Query("select source.sourceRef from ExecutionContextSource source"
        + " where source.id.executionId in :executionIds and source.source = 'TASK_KNOWLEDGE_READ'"
        + " order by source.createdAt, source.id.executionId, source.id.position")
    List<String> taskKnowledgeRefs(@Param("executionIds") Collection<Long> executionIds);


    /** 그 대화에서 그 루트 session 으로 돈 실행이 작업 지식을 읽은 참조다. 다른 session 으로 도는 하위 작업과 하위 에이전트의 읽기는 들지 않는다. */
    @Query("select distinct new com.bifos.assistant.usage.execution.infra.projection.TaskKnowledgeReadRow(source.sourceRef, execution.status)"
        + " from ExecutionContextSource source, AgentExecution execution"
        + " where source.id.executionId = execution.id and execution.conversationId = :conversationId"
        + " and execution.hermesSessionId = :sessionId and source.source = 'TASK_KNOWLEDGE_READ'"
        + " and not exists (select child.sourceRef from ExecutionContextSource child where child.id.executionId = source.id.executionId"
        + " and child.source = 'TASK_KNOWLEDGE_SUBAGENT' and child.sourceRef = source.sourceRef and child.toolCallId = source.toolCallId)")
    List<TaskKnowledgeReadRow> taskKnowledgeReadsInSession(@Param("conversationId") Long conversationId, @Param("sessionId") String sessionId);


    /** 그 실행들 가운데 그 대화에서 그 루트 session 으로 돈 것이 작업 지식을 읽은 참조다. 다른 session 으로 도는 하위 작업과 하위 에이전트의 읽기는 들지 않는다. */
    @Query("select distinct new com.bifos.assistant.usage.execution.infra.projection.TaskKnowledgeReadRow(source.sourceRef, execution.status)"
        + " from ExecutionContextSource source, AgentExecution execution"
        + " where source.id.executionId = execution.id and execution.id in :executionIds and execution.conversationId = :conversationId"
        + " and execution.hermesSessionId = :sessionId and source.source = 'TASK_KNOWLEDGE_READ'"
        + " and not exists (select child.sourceRef from ExecutionContextSource child where child.id.executionId = source.id.executionId"
        + " and child.source = 'TASK_KNOWLEDGE_SUBAGENT' and child.sourceRef = source.sourceRef and child.toolCallId = source.toolCallId)")
    List<TaskKnowledgeReadRow> taskKnowledgeReadsOfRuns(@Param("executionIds") Collection<Long> executionIds, @Param("conversationId") Long conversationId,
        @Param("sessionId") String sessionId);


    /** 그 대화에서 그 시각 뒤에 시작한 실행이 작업 지식 읽기마다 남긴 바깥 글 여부다. */
    @Query("select source from ExecutionContextSource source, AgentExecution execution"
        + " where source.id.executionId = execution.id and execution.conversationId = :conversationId"
        + " and execution.startedAt >= :since and source.source = 'TASK_KNOWLEDGE_ORIGIN'")
    List<ExecutionContextSource> taskKnowledgeOriginsInConversation(@Param("conversationId") Long conversationId, @Param("since") Instant since);


    @Query("select distinct source.sourceRef from ExecutionContextSource source"
        + " where source.id.executionId in :executionIds and source.source = 'TASK_SITE_VISIT'")
    List<String> taskKnowledgeSites(@Param("executionIds") Collection<Long> executionIds);


    /**
     * 그 대화의 실행이 그 출처로 남긴 참조다. 하위 작업의 실행도 같은 대화에 속한다. 중지되거나 실패한 실행의 줄은 뺀다. 그 실행의 답이나 보고가 사용자에게
     * 보이지 않았을 수 있다.
     */
    @Query("select distinct source.sourceRef from ExecutionContextSource source, AgentExecution execution"
        + " where execution.id = source.id.executionId and execution.conversationId = :conversationId and source.source = :source"
        + " and execution.status not in (com.bifos.assistant.usage.execution.domain.type.ExecutionStatus.CANCELLED,"
        + " com.bifos.assistant.usage.execution.domain.type.ExecutionStatus.FAILED)")
    List<String> refsInConversation(@Param("conversationId") Long conversationId, @Param("source") String source);


    /** 그 대화에서 그 시각 뒤에 시작한 실행이 그 출처로 남긴 참조를 실행 상태와 상관없이 낸다. 중지한 뒤의 답도 앞 맥락을 이어받으므로, 읽은 글이 섞였을 수 있는지 볼 때 쓴다. */
    @Query("select distinct source.sourceRef from ExecutionContextSource source, AgentExecution execution"
        + " where execution.id = source.id.executionId and execution.conversationId = :conversationId and source.source = :source"
        + " and execution.startedAt >= :since")
    List<String> refsInConversationOfAnyStatus(@Param("conversationId") Long conversationId, @Param("source") String source,
        @Param("since") Instant since);


    /** 그 실행이 그 출처로 남긴 줄 가운데 그 참조들만 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ExecutionContextSource source"
        + " where source.id.executionId = :executionId and source.source = :source and source.sourceRef in :refs")
    int deleteRefs(@Param("executionId") Long executionId, @Param("source") String source, @Param("refs") Collection<String> refs);


    boolean existsByIdExecutionIdAndSourceAndSourceRef(Long executionId, String source, String sourceRef);


    /** 실행 하나의 마지막 순서다. 줄이 없으면 null 이다. */
    @Query("select max(source.id.position) from ExecutionContextSource source where source.id.executionId = :executionId")
    Integer lastPosition(@Param("executionId") Long executionId);
}
