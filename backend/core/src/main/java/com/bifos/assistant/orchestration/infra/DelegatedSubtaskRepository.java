package com.bifos.assistant.orchestration.infra;

import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.type.SubtaskStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 하위 작업 줄의 저장과 조건부 전이다(docs/features/agent/multi-task-card/design.md 의 「하위 작업의 상태」).
 *
 * <p>상태를 바꾸는 쿼리는 모두 지금 상태를 조건으로 건다(rule-68). 바꾼 줄 수가 0 이면 다른 쪽이 먼저 바꿨다. 시각 칸은 auditing 을 거치지
 * 않으므로 부르는 쪽이 준 시각을 적는다(rule-1).
 */
public interface DelegatedSubtaskRepository extends JpaRepository<DelegatedSubtask, Long> {
    List<DelegatedSubtask> findByStatusAndStartRequestedAtIsNotNull(SubtaskStatus status);


    @Query("""
        select s from DelegatedSubtask s where s.userId = :userId and s.status = PAUSED
        and s.loginWaitHandoffId = :handoffId and s.loginWaitExecutionId = :executionId
        """)
    List<DelegatedSubtask> loginFollowers(@Param("userId") Long userId, @Param("handoffId") UUID handoffId,
        @Param("executionId") Long executionId);


    /** 다른 실행이 띄운 그 로그인 카드를 기다리다 만료로 끝난 줄이다. */
    @Query("""
        select s from DelegatedSubtask s where s.userId = :userId and s.status = LOGIN_EXPIRED
        and s.loginWaitHandoffId = :handoffId and s.loginWaitExecutionId = :executionId
        """)
    List<DelegatedSubtask> loginExpiredFollowers(@Param("userId") Long userId, @Param("handoffId") UUID handoffId,
        @Param("executionId") Long executionId);


    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from DelegatedSubtask s where s.id = :id and s.userId = :userId")
    Optional<DelegatedSubtask> lockForPurchase(@Param("id") Long id, @Param("userId") Long userId);


    /** 그 실행이 결과를 받아 간 하위 작업이다. */
    @Query("""
        select s from DelegatedSubtask s where exists (
            select 1 from AgentExecution e where e.subtaskId = s.id and e.resultReceivedByExecutionId = :receiverId)
        """)
    List<DelegatedSubtask> findReceivedBy(@Param("receiverId") Long receiverId);


    /** 그 대화에서 그 사이에 마지막으로 바뀐 하위 작업이다. */
    @Query("""
        select s from DelegatedSubtask s where s.userId = :userId and s.conversationId = :conversationId
        and s.updatedAt >= :from and s.updatedAt < :until
        """)
    List<DelegatedSubtask> findUpdatedBetween(@Param("userId") Long userId, @Param("conversationId") Long conversationId,
        @Param("from") Instant from, @Param("until") Instant until);


    Optional<DelegatedSubtask> findByCreateKey(String createKey);


    List<DelegatedSubtask> findByWorkIdOrderBySeqAsc(Long workId);


    /** 그 사용자의 그 대화의 줄이다. 카드 조회가 읽는다. */
    List<DelegatedSubtask> findByUserIdAndConversationIdOrderByWorkIdAscSeqAsc(Long userId, Long conversationId);


    /** 그 대화의 줄이다. 대화의 주인을 따로 확인한 품질 평가가 읽는다. */
    List<DelegatedSubtask> findByConversationIdOrderByWorkIdAscSeqAsc(Long conversationId);


    List<DelegatedSubtask> findByUserIdAndStatus(Long userId, SubtaskStatus status);


    boolean existsByUserIdAndStatus(Long userId, SubtaskStatus status);


    /** 마무리하지 않은 일의 줄이다. 훑기가 일마다 정리한다. */
    List<DelegatedSubtask> findByUserIdAndWorkFinishedAtIsNull(Long userId);


    /** 끝나지 않은 줄이 있거나 마무리하지 않은 일이 있는 사용자다. 훑기가 돈다. */
    @Query("""
            select distinct s.userId from DelegatedSubtask s
            where s.status not in :terminal or s.workFinishedAt is null
            """)
    List<Long> findUsersWithOpenWork(@Param("terminal") Collection<SubtaskStatus> terminal);


    /** 차례 대기 줄을 실행 중으로 바꾼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'RUNNING', s.updatedAt = :now
            where s.id = :id and s.status = 'WAITING'
            """)
    int start(@Param("id") Long id, @Param("now") Instant now);


    /** 그 시도({@code updated_at})가 아직 실행 중이면 다시 줄 세운다. 다시 줄 선 줄은 먼저 맡긴 줄보다 앞에 선다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.resumedAt = :now, s.updatedAt = :now
            where s.id = :id and s.status = 'RUNNING' and s.updatedAt = :startedAt
            """)
    int requeue(@Param("id") Long id, @Param("startedAt") Instant startedAt, @Param("now") Instant now);


    /**
     * 실패하거나 목표를 이루지 못한 그 시도({@code updated_at})를 다시 줄 세우고 다시 한 횟수를 올린다. 횟수가 상한에 닿았으면 바꾸지 않아 부르는 쪽이
     * 실패로 끝낸다. 상한 판정과 전이가 한 update 라 겹친 두 전이가 함께 상한을 넘지 않는다(rule-68).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.resumedAt = :now, s.updatedAt = :now, s.retryCount = s.retryCount + 1
            where s.id = :id and s.status = 'RUNNING' and s.updatedAt = :startedAt and s.retryCount < :max
            """)
    int retry(@Param("id") Long id, @Param("startedAt") Instant startedAt, @Param("now") Instant now, @Param("max") int max);


    /** 시작하려던 줄을 차례 대기로 되돌린다. 서버 전체 자리를 얻지 못했을 때 쓰고, 다시 줄 선 것으로 보지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.updatedAt = :now
            where s.id = :id and s.status = 'RUNNING'
            """)
    int unstart(@Param("id") Long id, @Param("now") Instant now);


    /**
     * 그 시도가 아직 실행 중일 때만 지금 실행을 적는다. 시도는 줄을 {@code RUNNING} 으로 바꾼 {@code updated_at} 으로 가린다. 훑기가 다시 줄
     * 세우고 새 시도를 시작했으면 앞 시도의 늦은 실행은 붙지 않는다. 훑기가 이 시도의 실행인지 보는 {@code updated_at} 은 바꾸지 않는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.currentExecutionId = :executionId, s.loginWaitHandoffId = null, s.loginWaitExecutionId = null
            where s.id = :id and s.status = 'RUNNING' and s.updatedAt = :startedAt
            """)
    int attachExecution(@Param("id") Long id, @Param("executionId") Long executionId, @Param("startedAt") Instant startedAt);


    /** 실행 중인 줄을 그 실행의 결과로 끝낸다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'SUCCEEDED', s.resultExecutionId = :executionId,
                s.updatedAt = :now, s.endedAt = :now
            where s.id = :id and s.status = 'RUNNING'
            """)
    int succeed(@Param("id") Long id, @Param("executionId") Long executionId, @Param("now") Instant now);


    /** 그 시도의 실행이 끝났는데 사람 손을 기다린다. 4자리에서 빠진다. 카드를 맨 아래로 옮길 기준 시각({@code moved_at})도 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'PAUSED', s.pausedAt = :now, s.movedAt = :now, s.updatedAt = :now
            where s.id = :id and s.status = 'RUNNING' and s.updatedAt = :startedAt
            """)
    int pause(@Param("id") Long id, @Param("startedAt") Instant startedAt, @Param("now") Instant now);


    /** 그 시도의 실행이 브라우저 차례에 막혀 끝났다. 4자리에서 빠지고 차례가 오면 다시 줄 선다(설계 「브라우저 차례(PR3)」). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'BROWSER_WAIT', s.pausedAt = :now, s.updatedAt = :now
            where s.id = :id and s.status = 'RUNNING' and s.updatedAt = :startedAt
            """)
    int waitBrowser(@Param("id") Long id, @Param("startedAt") Instant startedAt, @Param("now") Instant now);


    /** 브라우저 차례가 온 줄을 앞에 다시 줄 세운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.resumedAt = :now, s.updatedAt = :now
            where s.id = :id and s.status = 'BROWSER_WAIT'
            """)
    int resumeBrowserWait(@Param("id") Long id, @Param("now") Instant now);


    /** 기다림이 모두 끝난 멈춘 줄을 앞에 다시 줄 세운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.resumedAt = :now, s.updatedAt = :now
            where s.id = :id and s.status = 'PAUSED'
            """)
    int resumePaused(@Param("id") Long id, @Param("now") Instant now);


    /** 그 상태와 시도({@code updated_at})인 줄을 끝 상태({@code FAILED}, {@code SKIPPED}, {@code STOPPED})로 바꾼다. 새 시도는 바꾸지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = :to, s.updatedAt = :now, s.endedAt = :now
            where s.id = :id and s.status = :from and s.updatedAt = :startedAt
            """)
    int end(@Param("id") Long id, @Param("from") SubtaskStatus from, @Param("to") SubtaskStatus to,
        @Param("startedAt") Instant startedAt, @Param("now") Instant now);


    /** 관측한 멈춤 시도가 아직 로그인만 기다리면 만료로 끝낸다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'LOGIN_EXPIRED', s.loginExpiredSubtaskId = s.id,
                s.updatedAt = :now, s.endedAt = :now
            where s.id = :id and s.userId = :userId and s.currentExecutionId = :executionId and s.status = 'PAUSED' and s.updatedAt = :observedAt
            """)
    int expireLoginWait(@Param("id") Long id, @Param("userId") Long userId, @Param("executionId") Long executionId, @Param("observedAt") Instant observedAt, @Param("now") Instant now);


    /** 로그인 만료 결과가 필요한 대기 줄만 못 함으로 끝내고 원인 줄을 남긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'SKIPPED', s.loginExpiredSubtaskId = :expiredSubtaskId,
                s.updatedAt = :now, s.endedAt = :now
            where s.id = :id and s.status = 'WAITING' and s.updatedAt = :observedAt
            """)
    int skipForLoginExpiry(@Param("id") Long id, @Param("observedAt") Instant observedAt,
        @Param("expiredSubtaskId") Long expiredSubtaskId, @Param("now") Instant now);


    /**
     * 로그인 만료로 끝난 줄을 앞에 다시 줄 세운다. 세션과 보고, 구매를 맡긴 범위, 기다리던 로그인 카드 번호는 둔다. 카드 번호는 이어 가는 글을 찾는 데 쓰고 새 실행이
     * 붙을 때 비운다. 일을 그만뒀으면 바꾸지 않는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.resumedAt = :now, s.updatedAt = :now, s.endedAt = null,
                s.loginExpiredSubtaskId = null
            where s.id = :id and s.userId = :userId and s.status = 'LOGIN_EXPIRED' and s.workStoppedAt is null
            """)
    int reopenLoginExpired(@Param("id") Long id, @Param("userId") Long userId, @Param("now") Instant now);


    /** 그 줄의 로그인 만료 때문에 못 함으로 끝난 뒤 줄만 다시 기다리게 한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.updatedAt = :now, s.endedAt = null, s.loginExpiredSubtaskId = null
            where s.workId = :workId and s.status = 'SKIPPED' and s.loginExpiredSubtaskId = :expiredSubtaskId
            """)
    int restoreSkippedByLoginExpiry(@Param("workId") Long workId, @Param("expiredSubtaskId") Long expiredSubtaskId, @Param("now") Instant now);


    /** 되살린 줄이 있는 일의 마무리를 지운다. 모두 끝나면 마무리와 결과 답을 다시 정한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.workFinishedAt = null, s.workFinishReason = null, s.startFailurePending = false
            where s.workId = :workId and s.workFinishedAt is not null
            """)
    int clearWorkFinished(@Param("workId") Long workId);


    /** 같은 사이트의 새 로그인 카드가 현재 기다림을 이어 받을 때만 참조를 옮긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.loginWaitHandoffId = :nextHandoffId, s.loginWaitExecutionId = :nextExecutionId
            where s.id = :id and s.userId = :userId and s.status = 'PAUSED' and s.currentExecutionId = :expectedExecutionId
              and s.updatedAt = :observedAt
              and (s.loginWaitHandoffId is null or s.loginWaitHandoffId = :previousHandoffId)
            """)
    int moveLoginWait(@Param("id") Long id, @Param("userId") Long userId, @Param("expectedExecutionId") Long expectedExecutionId,
        @Param("observedAt") Instant observedAt, @Param("previousHandoffId") UUID previousHandoffId, @Param("nextHandoffId") UUID nextHandoffId,
        @Param("nextExecutionId") Long nextExecutionId);


    /**
     * 끝나지 않은 줄을 그만둔다. 이미 끝 상태면 바꾸지 않는다.
     *
     * @param continueDependents 뒤에 이어지는 줄이 이 줄을 끝난 앞 작업으로 보고 시작할지. 로그인 넘기기의 「그만할래요」 만 참이다
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'STOPPED', s.continueDependents = :continueDependents, s.updatedAt = :now, s.endedAt = :now,
                s.loginWaitHandoffId = null, s.loginWaitExecutionId = null
            where s.id = :id and s.status in ('WAITING', 'RUNNING', 'PAUSED', 'BROWSER_WAIT')
            """)
    int stopOpen(@Param("id") Long id, @Param("continueDependents") boolean continueDependents, @Param("now") Instant now);


    /** 현재 버전의 계획에 시작 요청을 한 번만 기록한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.startRequestedAt = :now, s.updatedAt = :now
            where s.workId = :workId and s.status = 'PLANNED' and s.startRequestedAt is null
              and s.plannedAt = :plannedAt and s.plannedAt > :cutoff
            """)
    int requestPlanStart(@Param("workId") Long workId, @Param("plannedAt") Instant plannedAt,
        @Param("cutoff") Instant cutoff, @Param("now") Instant now);


    /** 같은 시작 요청이 남아 있는 줄만 함께 대기 상태로 바꾼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.queuedAt = :now, s.updatedAt = :now
            where s.workId = :workId and s.status = 'PLANNED'
              and s.startRequestedAt = :requestedAt and s.startRequestedAt > :cutoff
            """)
    int queuePlan(@Param("workId") Long workId, @Param("requestedAt") Instant requestedAt,
        @Param("cutoff") Instant cutoff, @Param("now") Instant now);


    /** 시작한 turn 이 끝났는데 작업이 아직 시작되지 않았으면 다시 누를 수 있게 한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.startRequestedAt = null, s.updatedAt = :now
            where s.workId = :workId and s.status = 'PLANNED' and s.startRequestedAt = :requestedAt
            """)
    int resetPlanStart(@Param("workId") Long workId, @Param("requestedAt") Instant requestedAt, @Param("now") Instant now);


    /** 고친 계획의 시각을 그 일의 모든 줄에 새로 적는다. 시작을 누른 계획은 바꾸지 않는다(설계 「계획 고치기」). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.plannedAt = :now, s.updatedAt = :now
            where s.workId = :workId and s.status = 'PLANNED' and s.startRequestedAt is null
            """)
    int replan(@Param("workId") Long workId, @Param("now") Instant now);


    /** 시작하지 않은 계획을 접는다. 실행이 없어 일의 마무리를 거치지 않고 마무리 시각을 함께 적는다(설계 「접기」). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'UNSTARTED', s.updatedAt = :now, s.endedAt = :now, s.workFinishedAt = :now
            where s.workId = :workId and s.status = 'PLANNED'
            """)
    int foldPlan(@Param("workId") Long workId, @Param("now") Instant now);


    /**
     * 기한이 지난 그 사용자의 계획을 접는다. 「시작 중」 이면 누른 때, 아니면 마지막으로 만들거나 고친 때가 {@code cutoff} 이전이다. 그 사이 시작한 줄은
     * {@code PLANNED} 가 아니라 바뀌지 않는다(설계 「기한」).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'UNSTARTED', s.updatedAt = :now, s.endedAt = :now, s.workFinishedAt = :now
            where s.userId = :userId and s.status = 'PLANNED'
              and (s.startRequestedAt is null and s.plannedAt <= :cutoff or s.startRequestedAt <= :cutoff)
            """)
    int expirePlans(@Param("userId") Long userId, @Param("cutoff") Instant cutoff, @Param("now") Instant now);


    /**
     * 그 대화에 {@code since} 부터 만들거나 고친, 아직 접히지 않은 계획이 있는가. 기한은 {@link #expirePlans} 와 같은 {@code cutoff} 로 본다. 기본 대화의
     * 날을 미리 넘길지 정할 때 쓴다.
     */
    @Query("""
            select count(s) > 0 from DelegatedSubtask s
            where s.userId = :userId and s.conversationId = :conversationId and s.status = 'PLANNED'
              and s.plannedAt >= :since and coalesce(s.startRequestedAt, s.plannedAt) > :cutoff
            """)
    boolean existsOpenPlan(@Param("userId") Long userId, @Param("conversationId") Long conversationId, @Param("since") Instant since,
        @Param("cutoff") Instant cutoff);


    /** 고친 계획에서 남는 단계를 지운다. 실행이 없는 계획 줄만 지운다(설계 DECISION11). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DelegatedSubtask s where s.id in :ids and s.status = 'PLANNED'")
    int deletePlanned(@Param("ids") Collection<Long> ids);


    /** 다음에 보낼 Hermes session 을 바꾼다. 지금 값이 {@code previous} 일 때만 바꾼다. 상관 session 은 바꾸지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.runtimeSessionId = :next
            where s.id = :id and s.runtimeSessionId = :previous
            """)
    int replaceRuntimeSession(@Param("id") Long id, @Param("previous") String previous, @Param("next") String next);


    /**
     * 사람의 고침으로 줄을 처음 시작처럼 다시 줄 세운다(docs/features/agent/multi-task-card/spec.md 의 DECISION32). 끝난 줄도 받고 그만둔 줄은 바꾸지
     * 않는다. 줄 선 시각을 새로 적어 그 앞의 실행은 옛 지시의 것으로 본다. 옛 지시로 남긴 보고는 비우고 다시 한 횟수는 유지한다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.status = 'WAITING', s.queuedAt = :now, s.resumedAt = null, s.pausedAt = null, s.purchaseScope = null,
                s.loginExpiredSubtaskId = null, s.loginWaitHandoffId = null, s.loginWaitExecutionId = null, s.workFinishReason = null,
                s.resultExecutionId = null, s.endedAt = null, s.reportText = null, s.reportKeyId = null, s.updatedAt = :now
            where s.id = :id and s.status <> 'STOPPED'
            """)
    int requeueAsNew(@Param("id") Long id, @Param("now") Instant now);


    /** 사람이 시작하지 않은 실행이 더하거나 다시 하게 하거나 질문에 대신 답한 줄에 적는다. 되돌리는 길은 없다(docs/features/proactive/next-step-habit/design.md). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DelegatedSubtask s set s.unattendedEdit = true where s.id in :ids")
    int markUnattendedEdit(@Param("ids") Collection<Long> ids);


    /** 바깥 서비스를 보기만 하는 실행이 더하거나 다시 하게 하거나 질문에 대신 답한 줄에 적는다. 되돌리는 길은 없다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DelegatedSubtask s set s.viewOnlyEdit = true where s.id in :ids")
    int markViewOnlyEdit(@Param("ids") Collection<Long> ids);


    /**
     * 맡은 에이전트의 보고를 적는다. 부른 실행이 그 줄의 지금 실행이고 줄이 돌고 있을 때만 바뀐다. 손자와 끝난 실행의 호출은 0줄이다
     * (docs/features/agent/multi-task-card/spec.md 의 DECISION55).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.reportText = :text, s.reportKeyId = :keyId
            where s.id = :id and s.currentExecutionId = :executionId and s.status = 'RUNNING'
            """)
    int recordReport(@Param("id") Long id, @Param("executionId") Long executionId, @Param("text") String text,
        @Param("keyId") Long keyId);


    /** 실행을 만들기 전에 실패한 서버 판정의 까닭을 적는다. 상태를 바꾼 트랜잭션 안에서 부른다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.reportText = :text, s.reportKeyId = :keyId
            where s.id = :id and s.status = 'FAILED'
            """)
    int recordStartFailure(@Param("id") Long id, @Param("text") String text, @Param("keyId") Long keyId);


    /** 다시 하는 줄의 맡은 에이전트를 바꾼다. 다른 에이전트라 앞 session 을 이어 쓰지 않고 새 session 을 두 칸에 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.agentId = :agentId, s.runtimeSessionId = :sessionId, s.correlationSessionId = :sessionId
            where s.id = :id
            """)
    int changeAgent(@Param("id") Long id, @Param("agentId") Long agentId, @Param("sessionId") String sessionId);


    /** 일 전체를 그만둔 시각을 그 일의 모든 줄에 적는다. 이미 적혔으면 바꾸지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.workStoppedAt = :now
            where s.workId = :workId and s.workStoppedAt is null
            """)
    int markWorkStopped(@Param("workId") Long workId, @Param("now") Instant now);


    /** 그 대화에서 마무리하지도 그만두지도 않은 일의 줄이다. 맡긴 답이 멈췄을 때 그 답이 만든 일을 찾는다. */
    List<DelegatedSubtask> findByConversationIdAndWorkFinishedAtIsNullAndWorkStoppedAtIsNull(Long conversationId);


    /** 일의 모든 줄에 마무리 시각을 적는다. 바꾼 줄이 있으면 이 호출이 마무리한 쪽이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.workFinishedAt = :now,
                s.startFailurePending = case when s.seq = 0 then :startFailure else false end
            where s.workId = :workId and s.workFinishedAt is null
            """)
    int markWorkFinished(@Param("workId") Long workId, @Param("now") Instant now, @Param("startFailure") boolean startFailure);


    /** 전달할 실행 없이 시작에 실패한 줄을 처음 받아 간 쪽만 한 줄을 바꾼다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.startFailurePending = false, s.startFailureReceiverId = :receiverId
            where s.id = :workId and s.startFailurePending = true
            """)
    int claimStartFailure(@Param("workId") Long workId, @Param("receiverId") Long receiverId);


    boolean existsByIdAndStartFailureReceiverId(Long id, Long receiverId);


    /** 로그인 만료가 마지막 전이면 모든 줄에 마무리 시각과 첫 줄의 이유를 함께 남긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DelegatedSubtask s set s.workFinishedAt = :now,
                s.workFinishReason = case when s.seq = 0 then 'LOGIN_EXPIRED' else s.workFinishReason end
            where s.workId = :workId and s.workFinishedAt is null
            """)
    int markWorkFinishedForLoginExpiry(@Param("workId") Long workId, @Param("now") Instant now);


    /**
     * 그 사용자의 하위 작업 4자리에 드는 수다. 하위 작업에 딸린 {@code RUNNING} 실행 줄(하위 작업 자신과 그 아래)과, {@code RUNNING} 인데 그
     * 아래 도는 실행 줄이 아직 없는 하위 작업을 더한다.
     */
    @Query(value = """
            select (select count(*) from agent_execution e
                    where e.user_id = :userId and e.status = 'RUNNING' and e.subtask_id is not null)
                 + (select count(*) from delegated_subtask s
                    where s.user_id = :userId and s.status = 'RUNNING'
                      and not exists (select 1 from agent_execution e
                                      where e.subtask_id = s.id and e.status = 'RUNNING'))
            """, nativeQuery = true)
    long countRunningSlots(@Param("userId") Long userId);


    /**
     * 그 대화에서 결과 답을 아직 전하지 않은 일이다. 마무리했고 그만두지 않았고 끝남이나 실패가 있으며, 실행 기록이나 첫 줄에 전할 결과가 남아 있다.
     * 마무리 순이다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」).
     */
    @Query(value = """
            select s.work_id from delegated_subtask s
            where s.conversation_id = :conversationId and s.seq = 0
              and s.work_finished_at is not null and s.work_stopped_at is null
              and (s.work_finish_reason is null or s.work_finish_reason <> 'LOGIN_EXPIRED')
              and exists (select 1 from delegated_subtask d where d.work_id = s.work_id
                          and d.status in ('SUCCEEDED', 'FAILED'))
              and (s.start_failure_pending = true or exists (select 1 from agent_execution e join delegated_subtask x on x.id = e.subtask_id
                          where x.work_id = s.work_id and e.result_delivered_at is null))
            order by s.work_finished_at, s.work_id
            """, nativeQuery = true)
    List<Long> findUndeliveredWorkIds(@Param("conversationId") Long conversationId);


    /** 그 실행이 맡긴 일 가운데 처음 실패한 줄이 끝난 시각이다. 다른 줄은 아직 돌고 있을 수 있다. */
    @Query("""
            select min(s.endedAt) from DelegatedSubtask s
            where s.originExecutionId = :originExecutionId and s.status = 'FAILED'
            """)
    Instant firstFailureOfOrigin(@Param("originExecutionId") Long originExecutionId);


    /** 실패를 받은 뒤 만든 새 일의 첫 줄만 센다. */
    @Query("""
            select count(s) from DelegatedSubtask s
            where s.originExecutionId in :origins and s.seq = 0 and s.createdAt >= :since
            """)
    long countWorksSince(@Param("origins") Collection<Long> origins, @Param("since") Instant since);


    /** {@code since} 뒤에 마무리했는데 하위 작업 실행 줄 가운데 전했다는 표시가 빈 것이 남은 일의 첫 줄이다. 결과 답이 없는 일도 든다. 훑기가 다시 본다. */
    @Query(value = """
            select s.* from delegated_subtask s
            where s.seq = 0 and s.work_finished_at > :since
              and s.work_finish_reason is null
              and (s.start_failure_pending = true or exists (select 1 from agent_execution e join delegated_subtask x on x.id = e.subtask_id
                          where x.work_id = s.work_id and e.result_delivered_at is null))
            order by s.work_finished_at, s.work_id
            """, nativeQuery = true)
    List<DelegatedSubtask> findFinishedWithUndeliveredRuns(@Param("since") Instant since);


    /** 대화를 정리할 때 그 대화의 줄을 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from DelegatedSubtask s where s.conversationId = :conversationId")
    int deleteByConversation(@Param("conversationId") Long conversationId);
}
