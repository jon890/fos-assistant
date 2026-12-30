package com.bifos.assistant.usage.execution.infra;

import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExecutionEventRepository extends JpaRepository<ExecutionEvent, Long> {

    @Query("""
            select event from ExecutionEvent event, AgentExecution parent
            where event.executionId = parent.id and parent.finishedAt is not null
            and parent.finishedAt >= :since and event.eventType = 'SUBAGENT_STARTED'
            and event.hermesSessionId is not null
            and not exists (select job.id from SubagentUsageJob job
                where job.profileName = parent.profileName and job.childSessionId = event.hermesSessionId)
            order by event.id
            """)
    List<ExecutionEvent> findUnscheduledChildren(@Param("since") Instant since, Pageable pageable);


    /**
     * 한 구간에 시작한 실행에서 session 없이 온 하위 에이전트 시작 사건의 수다.
     *
     * <p>session 이 없으면 사용량을 조회할 길이 없어 그 자식의 금액은 끝내 확인하지 못한다. 부모가 RUNNING
     * 이면 세지 않는다.
     */
    @Query("""
            select count(event) from ExecutionEvent event, AgentExecution e
            where event.executionId = e.id
                and e.userId = :userId and e.startedAt >= :from and e.startedAt < :to
                and e.status <> 'RUNNING'
                and event.eventType = 'SUBAGENT_STARTED' and event.hermesSessionId is null
            """)
    long countSessionlessChildren(@Param("userId") Long userId, @Param("from") Instant from, @Param("to") Instant to);


    /**
     * 한 구간에 시작한 실행에서 session 은 있는데 원장 줄이 아직 없는 자식의 수다.
     *
     * <p>부모가 끝난 시각으로 한 번 더 거른다. {@link #findUnscheduledChildren} 이 찾는 구간 안이면 곧 줄이
     * 생길 자식이고, 그 구간이 지났으면 더는 찾지 않는 자식이다. 같은 자식의 시작 사건이 겹쳐 와도 한 번만
     * 센다.
     */
    @Query("""
            select count(distinct event.hermesSessionId) from ExecutionEvent event, AgentExecution e
            where event.executionId = e.id
                and e.userId = :userId and e.startedAt >= :from and e.startedAt < :to
                and e.status <> 'RUNNING'
                and e.finishedAt >= :finishedFrom and e.finishedAt < :finishedBefore
                and event.eventType = 'SUBAGENT_STARTED' and event.hermesSessionId is not null
                and not exists (select job.id from SubagentUsageJob job
                    where job.profileName = e.profileName and job.childSessionId = event.hermesSessionId)
            """)
    long countUnscheduledChildren(
        @Param("userId") Long userId,
        @Param("from") Instant from,
        @Param("to") Instant to,
        @Param("finishedFrom") Instant finishedFrom,
        @Param("finishedBefore") Instant finishedBefore);


    boolean existsByExecutionIdAndHermesSessionIdAndToolCallIdAndEventType(
        Long executionId, String hermesSessionId, String toolCallId, ExecutionEventType eventType);


    boolean existsByExecutionIdAndHermesSessionIdAndEventType(
        Long executionId, String hermesSessionId, ExecutionEventType eventType);


    @Query("select coalesce(max(event.sequence), 0) from ExecutionEvent event where event.executionId = :id")
    int lastSequence(@Param("id") Long id);


    /**
     * 트리에 담긴 실행들의 사건을 일어난 순서대로 한 번에 읽는다. {@code uk_execution_event_seq} 를
     * 그대로 쓴다.
     *
     * <p>노드마다 따로 읽으면 질의가 노드 수만큼 늘어난다. 실행 번호가 비어 있으면 부르지 않는다. 빈
     * {@code in} 절은 데이터베이스마다 다르게 동작한다.
     *
     * <p>플러그인이 보낸 모델 왕복 줄({@code MODEL_CALL}, {@code MODEL_TURN_END})은 빼고 읽는다. 작업 과정에 넣지 않는 관리자 측정
     * 기록이다(docs/features/admin/response-time-trends/design.md). 실행 트리는 관리자에게만 {@link #findModelTraces} 로 따로 읽어 사건 목록 밖에 싣는다. 로그인 유지를 켠 줄
     * ({@code LOGIN_KEPT})도 답 끝 안내의 재료라 빼고, 보낸 지침의 측정 줄({@code INSTRUCTIONS_SENT})과 이어 연 실행 줄({@code CONTINUED_FROM}, {@code STOPPED_FROM}),
     * 넘어온 말풍선 줄({@code CARRIED_MESSAGE}), 기다리던 일을 안내받은 줄({@code WAITING_TOLD}), 맡긴 일만 그만둔 말풍선 줄({@code WORK_STOPPED}), 할 일 완료 요청({@code FOLLOW_UP_FINISH})도 뺀다.
     */
    @Query("""
            select event from ExecutionEvent event
             where event.executionId in :executionIds and event.eventType not in ('MODEL_CALL', 'MODEL_TURN_END', 'LOGIN_KEPT', 'INSTRUCTIONS_SENT', 'CONTINUED_FROM', 'STOPPED_FROM', 'CARRIED_MESSAGE', 'WAITING_TOLD', 'WORK_STOPPED', 'FOLLOW_UP_FINISH')
             order by event.executionId asc, event.sequence asc
            """)
    List<ExecutionEvent> findByExecutionIdInOrderByExecutionIdAscSequenceAsc(
        @Param("executionIds") Collection<Long> executionIds);


    /** 실행 목록에서 지정한 종류의 사건만 실행 번호와 사건 순서대로 읽는다. 실행 번호가 비어 있으면 부르지 않는다. */
    List<ExecutionEvent> findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(
        Collection<Long> executionIds, ExecutionEventType eventType);


    /** 그 실행들에서 그 시각부터 일어난 지정한 종류의 사건이다. 순서는 정하지 않는다. 실행 번호가 비어 있으면 부르지 않는다. */
    List<ExecutionEvent> findByExecutionIdInAndEventTypeAndOccurredAtGreaterThanEqual(
        Collection<Long> executionIds, ExecutionEventType eventType, Instant since);


    /** 실행 트리에서 모델 측정 줄과 로그인 유지 줄을 뺀 마지막 사건 번호다. 사건이 없으면 0 이다. */
    @Query("""
            select coalesce(max(event.id), 0) from ExecutionEvent event
             where event.executionId in :executionIds and event.eventType not in ('MODEL_CALL', 'MODEL_TURN_END', 'LOGIN_KEPT', 'INSTRUCTIONS_SENT', 'CONTINUED_FROM', 'STOPPED_FROM', 'CARRIED_MESSAGE', 'WAITING_TOLD', 'WORK_STOPPED', 'FOLLOW_UP_FINISH')
            """)
    long lastTreeEventId(@Param("executionIds") Collection<Long> executionIds);


    /** 그 실행들에 적힌 로그인 유지 줄({@code LOGIN_KEPT})의 {@code detail} 을 적은 순서대로 읽는다. 실행 번호가 비어 있으면 부르지 않는다. */
    @Query("""
            select event.detail from ExecutionEvent event
             where event.executionId in :executionIds and event.eventType = 'LOGIN_KEPT'
             order by event.id asc
            """)
    List<String> findLoginKeptDetails(@Param("executionIds") Collection<Long> executionIds);


    /** 그 실행의 모델 왕복과 턴 종료 표식 줄을 받은 순서대로 읽는다. {@code uk_execution_event_seq} 의 앞 칸을 탄다. */
    @Query("""
            select event from ExecutionEvent event
             where event.executionId = :executionId and event.eventType in ('MODEL_CALL', 'MODEL_TURN_END')
             order by event.id asc
            """)
    List<ExecutionEvent> findModelTrace(@Param("executionId") Long executionId);


    /** {@link #findModelTrace} 를 여러 실행에 한 번에 읽는다. 실행 번호가 비어 있으면 부르지 않는다. */
    @Query("""
            select event from ExecutionEvent event
             where event.executionId in :executionIds and event.eventType in ('MODEL_CALL', 'MODEL_TURN_END')
             order by event.id asc
            """)
    List<ExecutionEvent> findModelTraces(@Param("executionIds") Collection<Long> executionIds);


    /** 같은 실행, session, 턴, 요청(종료 표식은 {@code end})의 모델 왕복 줄이 이미 있는가. {@code uk_execution_model_trace} 를 탄다. */
    boolean existsByExecutionIdAndHermesSessionIdAndModelTurnKeyAndModelRequestKey(
        Long executionId, String hermesSessionId, String modelTurnKey, String modelRequestKey);


    /**
     * 그 실행에서 가장 작은 음수 사건 번호다. 없으면 0 이다. 모델 왕복 줄은 실시간 사건이 메모리에서 매기는 양수 번호와 겹치지 않게 이 값보다 하나
     * 작은 번호를 쓴다. 실행 줄을 잠근 트랜잭션에서 부른다.
     */
    @Query("select coalesce(min(event.sequence), 0) from ExecutionEvent event where event.executionId = :id and event.sequence < 0")
    int firstNegativeSequence(@Param("id") Long id);


    /**
     * 그 실행들이 시작한 도구 가운데 이름이 {@code toolNames} 에 든 것의 수다. 도구 호출마다 시작 사건이 하나라 호출 수와 같다. 셸 사용 알림이
     * 실행 트리의 셸 계열 호출 수를 센다(스펙 open-agent-tools REQ7).
     */
    long countByExecutionIdInAndEventTypeAndToolNameIn(
        Collection<Long> executionIds, ExecutionEventType eventType, Collection<String> toolNames);


    /**
     * 그 대화의 실행 가운데 바깥 글을 읽었을 수 있는 도구나 하위 에이전트를 시작한 것이 있는가(ADR-20261204 / memory-auto-save).
     *
     * <p>Hermes session 은 대화의 앞 turn 들을 이력으로 이어 가므로 지금 실행 하나가 아니라 대화 전체를 본다.
     * {@code internalTools} 에 든 도구의 시작 사건만 빼고 센다. 이름이 없는 도구 시작 사건도 바깥 도구로 본다.
     */
    @Query("""
            select case when count(event) > 0 then true else false end from ExecutionEvent event, AgentExecution e
            where event.executionId = e.id and e.conversationId = :conversationId
                and (event.eventType = 'SUBAGENT_STARTED'
                    or (event.eventType = 'TOOL_STARTED'
                        and (event.toolName is null or event.toolName not in :internalTools)))
            """)
    boolean existsOutsideToolStartInConversation(
        @Param("conversationId") Long conversationId, @Param("internalTools") Collection<String> internalTools);


    /**
     * {@link #existsOutsideToolStartInConversation} 을 그 시각 뒤에 시작한 실행으로 좁힌다. 기본 대화는 날마다 새 Hermes session 으로
     * 바뀌어 앞 session 의 도구 결과를 이력으로 잇지 않으므로, 기억 판정이 지금 session 의 첫 실행 시각부터 본다(single-chat-ui 스펙 REQ12).
     */
    @Query("""
            select case when count(event) > 0 then true else false end from ExecutionEvent event, AgentExecution e
            where event.executionId = e.id and e.conversationId = :conversationId and e.startedAt >= :since
                and (event.eventType = 'SUBAGENT_STARTED'
                    or (event.eventType = 'TOOL_STARTED'
                        and (event.toolName is null or event.toolName not in :internalTools)))
            """)
    boolean existsOutsideToolStartInConversationSince(
        @Param("conversationId") Long conversationId,
        @Param("since") Instant since,
        @Param("internalTools") Collection<String> internalTools);


    /** 그 대화에서 그 시각 뒤에 시작한 실행 가운데 사건을 다 받지 못한 것이 있는가. 그 실행이 무슨 도구를 썼는지는 사건으로 알 수 없다. */
    @Query("""
            select case when count(e) > 0 then true else false end from AgentExecution e
            where e.conversationId = :conversationId and e.startedAt >= :since and e.eventObservation = 'INCOMPLETE'
            """)
    boolean existsMissedEventsInConversation(@Param("conversationId") Long conversationId, @Param("since") Instant since);


    /** 그 대화에서 그 시각 뒤에 시작한 실행이 그 도구를 시작한 사건이다. 같은 호출 id 가 겹쳐도 사건마다 한 줄이다. */
    @Query("""
            select event from ExecutionEvent event, AgentExecution e
            where event.executionId = e.id and e.conversationId = :conversationId and e.startedAt >= :since
                and event.eventType = 'TOOL_STARTED' and event.toolName = :toolName
            """)
    List<ExecutionEvent> toolStartsInConversation(
        @Param("conversationId") Long conversationId, @Param("since") Instant since, @Param("toolName") String toolName);


    /**
     * 그 대화의 실행이 낳은 자식 가운데 아직 사용량 작업 줄이 없는 것이 있는가. {@link #findUnscheduledChildren} 과 같은 조건을 그
     * 대화로 한정한다. 작업 줄이 생기기 전에 Hermes session 을 지우면 자식 사용량을 읽지 못한다.
     */
    @Query("""
            select case when count(event) > 0 then true else false end
              from ExecutionEvent event, AgentExecution parent
             where event.executionId = parent.id and parent.conversationId = :conversationId
               and parent.finishedAt is not null and parent.finishedAt >= :since
               and event.eventType = 'SUBAGENT_STARTED' and event.hermesSessionId is not null
               and not exists (select job.id from SubagentUsageJob job
                   where job.profileName = parent.profileName and job.childSessionId = event.hermesSessionId)
            """)
    boolean existsUnscheduledChildInConversation(
        @Param("conversationId") Long conversationId, @Param("since") Instant since);


    /**
     * plugin 의 도구 기록을 이미 저장된 도구 완료 줄 하나에 옮긴다. 바꾸는 칸만 쓴다.
     *
     * <p>엔티티를 읽어 통째로 저장하면 그 사이 대화 삭제가 비운 {@code detail} 을 다시 쓴다. 걸린 시간은 비었을 때만 채우고, 오류 두 칸과 실패한 인자는
     * 실패 표시가 참인 줄에만 쓰고, Control Plane 이 막은 줄({@code policy_blocked})은 그 칸들을 덮지 않는다. 오류 요약은 비었을 때만 채워 서버가 먼저 적은 거절한 까닭의 코드를 남긴다. 도구 이름이 다르면 바꾸지 않는다. Tool Search 의 {@code tool_call} 은 사건이 다리 이름을 보내므로
     * 이름을 보지 않고, 실제로 부른 도구 이름을 {@code calledToolName} 에 적는다(docs/features/agent/run-trace/design.md 「짝짓기 장부」).
     * {@code tool_describe} 줄에는 설명을 요청한 도구 이름의 JSON 배열 글을 {@code describedToolNames} 에 적는다.
     *
     * <p>트랜잭션은 {@code ToolTraceRows} 가 연다.
     *
     * @return 바꾼 줄 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ExecutionEvent ev
               set ev.durationMs = coalesce(ev.durationMs, :durationMs),
                   ev.errorType = case when ev.failed = true and (ev.errorType is null or ev.errorType <> 'policy_blocked')
                                  then coalesce(:errorType, ev.errorType) else ev.errorType end,
                   ev.errorSummary = case when ev.failed = true and (ev.errorType is null or ev.errorType <> 'policy_blocked')
                                     then coalesce(ev.errorSummary, :errorSummary) else ev.errorSummary end,
                   ev.failedArguments = case when ev.failed = true and (ev.errorType is null or ev.errorType <> 'policy_blocked')
                                        then coalesce(:failedArguments, ev.failedArguments) else ev.failedArguments end,
                   ev.calledToolName = case when ev.toolName = 'tool_call' then coalesce(:calledToolName, ev.calledToolName)
                                       else ev.calledToolName end,
                   ev.describedToolNames = case when ev.toolName = 'tool_describe'
                                           then coalesce(:describedToolNames, ev.describedToolNames)
                                           else ev.describedToolNames end
             where ev.id = :id and ev.eventType = 'TOOL_COMPLETED'
               and (:toolName is null or ev.toolName is null or ev.toolName = :toolName or ev.toolName = 'tool_call')
            """)
    int recordToolTrace(
        @Param("id") Long id,
        @Param("toolName") String toolName,
        @Param("calledToolName") String calledToolName,
        @Param("describedToolNames") String describedToolNames,
        @Param("durationMs") Long durationMs,
        @Param("errorType") String errorType,
        @Param("errorSummary") String errorSummary,
        @Param("failedArguments") String failedArguments);


    /**
     * 그 대화 실행의 사건에서 {@code detail} 과 오류 요약, 실패한 인자를 비운다. 사건 줄, 토큰, 오류 종류와 도구 이름 목록은 사용량 측정을 위해 남긴다.
     * 모델 왕복 줄과 보낸 지침 줄의 {@code detail} 은 수치와 지문뿐이라 함께 남긴다.
     *
     * <p>트랜잭션은 {@code ConversationExecutionPurge} 가 연다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ExecutionEvent ev set ev.detail = null, ev.errorSummary = null, ev.failedArguments = null
             where (ev.detail is not null or ev.errorSummary is not null or ev.failedArguments is not null)
               and ev.eventType not in ('MODEL_CALL', 'INSTRUCTIONS_SENT')
               and ev.executionId in (select e.id from AgentExecution e where e.conversationId = :conversationId)
            """)
    int clearDetailsOf(@Param("conversationId") Long conversationId);
}
