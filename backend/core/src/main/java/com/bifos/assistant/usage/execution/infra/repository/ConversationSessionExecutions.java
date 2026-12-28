package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 대화의 한 Hermes session 으로 돈 실행을 묻는 저장소다. 대화방이 날짜를 넘었는지와 요약을 입력에 다시 붙일지 정할 때 쓴다
 * (docs/features/agent/agent-team/flow.md 의 「대화방」). {@code AgentExecutionRepository} 가 파일 길이 상한에 닿아 따로 둔다.
 */
public interface ConversationSessionExecutions extends Repository<AgentExecution, Long> {

    /**
     * 그 대화에서 그 session 으로 돈 루트 실행 가운데 가장 이른 시작 시각이다. 없으면 null 이다. 대화의 루트 session 으로 부른다.
     * {@code (hermes_session_id, status)} 색인을 탄다.
     */
    @Query("""
            select min(e.startedAt) from AgentExecution e
             where e.hermesSessionId = :sessionId and e.conversationId = :conversationId and e.parentExecutionId is null
            """)
    Instant findFirstRootStartedAt(@Param("conversationId") Long conversationId, @Param("sessionId") String sessionId);


    /**
     * 그 대화에서 그 session 으로 돈 실행을 맡긴 루트 실행 가운데 가장 이른 시작 시각이다. 루트가 없으면 그 실행의 시작 시각을 본다. 없으면 null 이다.
     * 맡은 실행의 session 으로도 부른다. {@code (hermes_session_id, status)} 색인을 탄다.
     */
    @Query("""
            select min(coalesce(root.startedAt, e.startedAt)) from AgentExecution e
              left join AgentExecution root on root.id = e.rootExecutionId
             where e.hermesSessionId = :sessionId and e.conversationId = :conversationId
            """)
    Instant findFirstAskedAt(@Param("conversationId") Long conversationId, @Param("sessionId") String sessionId);


    /**
     * 그 대화에서 그 session 으로 돈 루트 실행이 이은 질문 메시지 가운데 가장 작은 번호다. 없으면 null 이다. 질문은 실행보다 먼저 저장되므로
     * 기본 대화의 기억 판정이 session 의 시작을 그 질문까지 당긴다.
     */
    @Query("""
            select min(e.questionMessageId) from AgentExecution e
             where e.hermesSessionId = :sessionId and e.conversationId = :conversationId and e.parentExecutionId is null
            """)
    Long findFirstRootQuestionMessageId(@Param("conversationId") Long conversationId, @Param("sessionId") String sessionId);


    /** 그 대화에서 그 session 으로 돈 루트 실행의 상태를 최근 것부터 준다. 첫 줄이 다시 시도할 수 있는 마지막 답의 상태다. */
    @Query("""
            select e.status from AgentExecution e
             where e.hermesSessionId = :sessionId and e.conversationId = :conversationId and e.parentExecutionId is null
             order by e.id desc
            """)
    List<ExecutionStatus> findRootStatusesLatestFirst(
        @Param("conversationId") Long conversationId, @Param("sessionId") String sessionId, Pageable page);


    /**
     * 그 대화의 루트 실행 가운데 {@code before} 앞에 시작했고 {@code currentSessionId} 가 아닌 session 으로 돈 것의 session 이다. 늦게 시작한
     * 것부터 준다. 첫 줄이 기본 대화의 바로 앞 session 이다(follow-up-confirm-card 설계 「실행 나누기」). 실행 줄의 session 은 압축 교체와
     * 상관없이 대화의 루트 session 이다. 부모 없는 위임 실행({@code /} 스킬로 맡긴 일과 예약 스킬)은 위임 키가 있고 따로 새 session 으로 돌아
     * 대화의 session 이 아니므로 뺀다. {@code (conversation_id, started_at)} 색인을 탄다.
     */
    @Query("""
            select e.hermesSessionId from AgentExecution e
             where e.conversationId = :conversationId and e.parentExecutionId is null and e.delegationKey is null
               and e.hermesSessionId is not null and e.hermesSessionId <> :currentSessionId and e.startedAt < :before
             order by e.startedAt desc, e.id desc
            """)
    List<String> findRootSessionsBefore(
        @Param("conversationId") Long conversationId,
        @Param("currentSessionId") String currentSessionId,
        @Param("before") Instant before,
        Pageable page);


    /** 그 대화에서 그 session 으로 돈 루트 실행이다. 요약 요청의 날짜 단락이 이 실행들이 가져간 말풍선을 가린다. */
    List<AgentExecution> findByConversationIdAndHermesSessionIdAndParentExecutionIdIsNull(Long conversationId, String hermesSessionId);


    /** 그 대화에서 그 session 으로 그 상태인 실행이 있는지. */
    boolean existsByHermesSessionIdAndConversationIdAndStatus(
        String hermesSessionId, Long conversationId, ExecutionStatus status);
}
