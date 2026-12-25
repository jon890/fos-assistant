package com.bifos.assistant.connector.handoff.infra;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.domain.TaskActionRow;
import com.bifos.assistant.connector.handoff.domain.WaitingRow;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 판정 줄의 화면 넘기기 칸만 읽고 쓴다. 칸의 뜻은 {@code backend/docs/data-schema.md} 의 「connector_action」 이 갖는다. */
public interface ConnectorHandoffRepository extends Repository<ConnectorAction, Long> {

    /**
     * 대화를 지울 때 닫을 줄이다. 열린 넘기기, 승인 대기, 이어 가기를 기다리는 승인이다. 승인한 실행이 도는 줄과, 인증 화면이 닫혀 결제 결과를 확인하는 줄은
     * 결과를 적을 때까지 둔다.
     */
    String LEFT_FOR_HUMAN = """
            (a.status is null or a.status <> EXECUTING)
              and (a.handoff.need is not null and a.handoff.closedAt is null
                or a.status = PENDING
                or a.status = WAITING and (a.handoff.need is null or a.handoff.need <> PAYMENT_AUTH))
            """;


    Optional<ConnectorAction> findByDedupeKey(String dedupeKey);


    /**
     * 아직 넘기기가 없는 줄에만 적는다. hook 이 같은 호출을 다시 알려도 처음 것만 남는다.
     *
     * @return 적은 줄 수. 이미 적힌 줄이면 0
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.handoff.need = :need, a.handoff.tab = :tab, a.handoff.at = :now
            where a.id = :id and a.handoff.need is null
            """)
    int record(@Param("id") Long id, @Param("need") HandoffNeed need, @Param("tab") String tab, @Param("now") Instant now);


    /**
     * 열린 연결 칸 카드를 로그인 카드로 바꾼다. 확인 도구가 로그인 화면에서 멈추고 남긴 탭을 적는다.
     *
     * @return 바꾼 줄 수. 이미 닫혔거나 연결 칸 카드가 아니면 0
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.handoff.need = :to, a.handoff.tab = :tab, a.handoff.at = :now
            where a.id = :id and a.handoff.need = :from and a.handoff.closedAt is null
            """)
    int switchNeed(@Param("id") Long id, @Param("from") HandoffNeed from, @Param("to") HandoffNeed to, @Param("tab") String tab,
        @Param("now") Instant now);


    /** 그 루트 실행의 트리가 띄운 열린 사람 카드(승인 대기나 승인 뒤 실행 중인 줄, 닫히지 않은 넘기기)가 있는가. 브라우저 카드가 그림을 남길지 본다. */
    @Query("""
            select count(a) > 0 from ConnectorAction a
            where (a.status in :open or (a.handoff.need is not null and a.handoff.closedAt is null))
              and exists (
                select e.id from AgentExecution e
                where e.id = a.originExecutionId and e.userId = a.userId
                  and (e.id = :rootId or e.rootExecutionId = :rootId)
              )
            """)
    boolean existsOpenCardInTree(@Param("rootId") Long rootId, @Param("open") Collection<ActionStatus> open);


    /** 그 사용자의 그 대화에서 닫히지 않은 넘기기다. 최신 것부터다. */
    @Query("""
            select a from ConnectorAction a
            where a.conversationId = :conversationId and a.userId = :userId
              and a.handoff.need is not null and a.handoff.closedAt is null
            order by a.handoff.at desc, a.id desc
            """)
    List<ConnectorAction> findOpen(@Param("conversationId") Long conversationId, @Param("userId") Long userId);


    /** 지운 대화에 남아 닫을 줄이다({@link #LEFT_FOR_HUMAN}). 번호 순이다. */
    @Query("select a from ConnectorAction a where a.conversationId = :conversationId and " + LEFT_FOR_HUMAN + " order by a.id")
    List<ConnectorAction> findLeftForHuman(@Param("conversationId") Long conversationId);


    /** 그 카드가 이 하위 작업의 대화가 아닌 다른 대화를 지워 닫혔는가. 두 대화가 같은 사이트의 로그인 카드를 함께 기다릴 때다. 지우기 전에 그만둔 카드는 거짓이다. */
    @Query("""
            select count(a) > 0 from ConnectorAction a, Conversation c, DelegatedSubtask s
            where a.id = :actionId and s.id = :subtaskId and c.id = a.conversationId and s.conversationId <> a.conversationId
              and a.handoff.outcome = STOPPED and c.deletedAt <= a.handoff.closedAt
            """)
    boolean droppedWithOtherConversation(@Param("actionId") Long actionId, @Param("subtaskId") Long subtaskId);


    /** 닫을 줄({@link #LEFT_FOR_HUMAN})이 남은 지운 대화의 번호다. */
    @Query("select distinct a.conversationId from ConnectorAction a, Conversation c "
        + "where a.conversationId = c.id and c.deletedAt is not null and " + LEFT_FOR_HUMAN)
    List<Long> findDeletedConversationsWithLeft();


    /** 해당 차례에서 화면을 받은 뒤 만들었고 아직 끝나지 않은 승인 후보다. */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.createdAt >= :since and a.status in (PENDING, EXECUTING, WAITING)
              and exists (select e.id from AgentExecution e where e.userId = :userId and e.id = a.originExecutionId
                and ((:subtaskId is not null and e.subtaskId = :subtaskId)
                  or (e.subtaskId is null and (e.id = :rootId or e.rootExecutionId = :rootId))))
            """)
    List<ConnectorAction> findBrowserApprovalCandidates(@Param("userId") Long userId, @Param("subtaskId") Long subtaskId,
        @Param("rootId") Long rootId, @Param("since") Instant since);


    /** 그 하위 작업의 실행이 띄운 그 단계의 열린 넘기기가 있는가. 브라우저 차례 줄이 로그인을 기다리는 하위 작업의 차례를 쥘지 본다. */
    @Query("""
            select count(a) > 0 from ConnectorAction a
            where a.handoff.need = :need and a.handoff.closedAt is null
              and exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId)
            """)
    boolean existsOpenOfSubtask(@Param("subtaskId") Long subtaskId, @Param("need") HandoffNeed need);


    /** 그 루트 실행 트리의 하위 작업이 아닌 실행이 띄운 그 단계의 열린 넘기기가 있는가. 닫힌 turn 이 로그인을 기다리며 차례를 쥘지 본다. */
    @Query("""
            select count(a) > 0 from ConnectorAction a
            where a.handoff.need = :need and a.handoff.closedAt is null
              and exists (
                select e.id from AgentExecution e
                where e.id = a.originExecutionId and e.userId = a.userId and e.subtaskId is null
                  and (e.id = :rootId or e.rootExecutionId = :rootId)
              )
            """)
    boolean existsOpenInTree(@Param("rootId") Long rootId, @Param("need") HandoffNeed need);


    /** 같은 작업의 이전 시도와 현재 시도가 다시 위임한 실행을 구분한다. 부모는 자식보다 먼저 저장된다. */
    default boolean inCurrentAttempt(Long subtaskId, Long originId) {
        Long current = currentRun(subtaskId);
        if (current == null) {
            return false;
        }
        Long id = originId;
        while (id != null && id > current) {
            id = parentInSubtask(subtaskId, id);
        }
        return current.equals(id);
    }


    @Query("select s.currentExecutionId from DelegatedSubtask s where s.id = :subtaskId")
    Long currentRun(@Param("subtaskId") Long subtaskId);


    @Query("""
            select e.parentExecutionId from AgentExecution e, DelegatedSubtask s
            where e.id = :id and e.parentExecutionId < e.id and e.subtaskId = :subtaskId and s.id = :subtaskId
              and e.userId = s.userId and e.conversationId = s.conversationId
            """)
    Long parentInSubtask(@Param("subtaskId") Long subtaskId, @Param("id") Long id);


    /** 작업을 그만둘 때는 이 작업이 직접 연 카드만 정리한다. 다른 작업에서 빌려 온 로그인은 닫지 않는다. */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and (a.status is not null or a.handoff.need is not null)
              and exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId
                and e.userId = a.userId and e.conversationId = a.conversationId)
            order by a.id
            """)
    List<ConnectorAction> findOwnedBySubtask(@Param("userId") Long userId, @Param("subtaskId") Long subtaskId);


    /** 그 실행의 도구 호출이 바로 낸 열린 연결 카드다. 승인 줄에 적힌 넘기기는 사용자가 허락한 동작을 기다리므로 뺀다. */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.originExecutionId = :executionId and a.status is null
              and a.handoff.need = CONNECTION and a.handoff.closedAt is null
            order by a.id
            """)
    List<ConnectorAction> findOpenConnectionsOf(@Param("userId") Long userId, @Param("executionId") Long executionId);


    /** 그 하위 작업의 실행(하위 작업 자신과 그 안에서 맡긴 실행)이 만든 넘기기와 승인 줄이다. 번호 순이다. */
    @Query("""
            select a from ConnectorAction a
            where (a.status is not null or a.handoff.need is not null
                or (a.connectorId = 'fos-assistant' and a.toolName = 'site_change' and a.bodyErasedAt is null))
              and (exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId and e.userId = a.userId
                  and e.conversationId = a.conversationId)
                or exists (select s.id from DelegatedSubtask s where s.id = :subtaskId and s.userId = a.userId
                  and s.loginWaitHandoffId = a.publicId and s.loginWaitExecutionId = a.originExecutionId
                  and (s.status = PAUSED or (s.status in (WAITING, RUNNING) and a.handoff.closedAt is not null))))
            order by a.id
            """)
    List<ConnectorAction> findOfSubtask(@Param("subtaskId") Long subtaskId);


    /** 그 하위 작업의 실행이 만든 승인 줄의 공개 번호다. 엔티티를 읽지 않아, 뒤이어 잠그는 조회가 옛 값을 쓰지 않는다. */
    @Query("""
            select a.publicId from ConnectorAction a
            where a.status is not null and a.userId = :userId
              and exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId)
            """)
    List<UUID> findApprovalIdsOfSubtask(@Param("userId") Long userId, @Param("subtaskId") Long subtaskId);


    Optional<ConnectorAction> findByPublicId(UUID publicId);


    /** 그 사용자의 판정 줄 가운데 공개 번호가 든 것이다. */
    List<ConnectorAction> findByUserIdAndPublicIdIn(Long userId, Collection<UUID> publicIds);


    /** 그 단계의 닫히지 않은 넘기기다. 만든 순서대로다. */
    @Query("""
            select a from ConnectorAction a
            where a.handoff.need in :needs and a.handoff.closedAt is null
            order by a.id
            """)
    List<ConnectorAction> findOpenOfNeeds(@Param("needs") Collection<HandoffNeed> needs);


    /** 열린 결제 카드에 연결된 탭이다. 기동 점검이 사람이 쓰는 창을 닫지 않도록 한다. */
    @Query("""
            select distinct a.handoff.tab from ConnectorAction a
            where a.userId = :userId and a.handoff.need in :needs
              and a.handoff.closedAt is null and a.handoff.tab is not null
            """)
    Set<String> findOpenTabs(@Param("userId") Long userId, @Param("needs") Collection<HandoffNeed> needs);


    /** 대화에서 그 시각 전에 적혀 아직 닫히지 않은 그 단계의 넘기기다. 기동 뒤 점검이 알림이 빠진 넘기기를 고른다. */
    @Query("""
            select a from ConnectorAction a
            where a.handoff.need = :need and a.handoff.closedAt is null and a.handoff.at < :before
              and a.conversationId is not null
            order by a.id
            """)
    List<ConnectorAction> findOpenBefore(@Param("need") HandoffNeed need, @Param("before") Instant before);


    /** 그 사용자의 그 대화에서 그 플러그인의 닫히지 않은 넘기기다. 같은 플러그인의 다음 호출이 닫을 줄을 고른다. */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.conversationId = :conversationId and a.connectorId = :connectorId
              and a.handoff.need is not null and a.handoff.closedAt is null
            """)
    List<ConnectorAction> findOpenOfConnector(
        @Param("userId") Long userId, @Param("conversationId") Long conversationId, @Param("connectorId") String connectorId);


    /** 열린 줄에만 닫은 시각과 까닭을 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.handoff.closedAt = :now, a.handoff.outcome = :outcome, a.loginSiteDisplay = null
            where a.id in :ids and a.handoff.closedAt is null
            """)
    int close(@Param("ids") Collection<Long> ids, @Param("now") Instant now, @Param("outcome") HandoffOutcome outcome);


    /**
     * 도구 호출이 바로 낸 열린 연결 카드만 닫는다. 읽은 뒤 로그인 카드로 바뀌었으면({@link #switchNeed}) 닫지 않는다.
     *
     * @return 닫은 줄 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.handoff.closedAt = :now, a.handoff.outcome = :outcome, a.loginSiteDisplay = null
            where a.id = :id and a.status is null and a.handoff.need = CONNECTION and a.handoff.closedAt is null
            """)
    int closeConnection(@Param("id") Long id, @Param("now") Instant now, @Param("outcome") HandoffOutcome outcome);


    /**
     * {@code status} 이고 오류가 {@code errorCode} 인 줄에 열린 채 남은 넘기기를 {@code outcome} 으로 닫는다. {@code kept} 단계의 넘기기는 다른 경로가 닫으므로
     * 건드리지 않는다.
     *
     * @return 닫은 줄 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.handoff.closedAt = :now, a.handoff.outcome = :outcome, a.loginSiteDisplay = null
            where a.status = :status and a.errorCode = :errorCode
              and a.handoff.need is not null and a.handoff.need <> :kept and a.handoff.closedAt is null
            """)
    int closeLeftOfEnded(@Param("status") ActionStatus status, @Param("errorCode") String errorCode, @Param("kept") HandoffNeed kept,
        @Param("outcome") HandoffOutcome outcome, @Param("now") Instant now);


    /** 그 사용자의 그 대화에서 넘기기나 승인이 있었던 줄이다. 맡긴 일 카드가 읽는다. 본문 칸은 읽지 않는다. */
    @Query("select new com.bifos.assistant.connector.handoff.domain.TaskActionRow("
        + " a.publicId, a.originExecutionId, a.connectorId, a.status, a.handoff.need, a.handoff.at, a.handoff.closedAt,"
        + " a.handoff.outcome, a.errorCode, a.acknowledgedAt, a.executedAt, a.decidedAt, a.loginReplacementId, a.paymentRootId)"
        + " from ConnectorAction a"
        + " where a.userId = :userId and a.conversationId = :conversationId"
        + " and (a.handoff.need is not null or a.status is not null)"
        + " order by a.id")
    List<TaskActionRow> findTaskRows(@Param("userId") Long userId, @Param("conversationId") Long conversationId);


    /**
     * 그 사용자의 다른 대화에서 사람을 기다리는 줄이다. 답을 기다리는 승인 줄(주인이 확인한 줄은 빼고)이거나 닫히지 않은 넘기기다. 기본 대화의 옆 패널이 대화마다
     * 센다. 본문 칸은 읽지 않는다.
     */
    @Query("select new com.bifos.assistant.connector.handoff.domain.WaitingRow("
        + " a.conversationId, a.status, a.handoff.need, a.handoff.closedAt, a.acknowledgedAt)"
        + " from ConnectorAction a"
        + " where a.userId = :userId and a.conversationId is not null and a.conversationId <> :excluded"
        + " and ((a.status in :waiting and a.acknowledgedAt is null) or (a.handoff.need is not null and a.handoff.closedAt is null))")
    List<WaitingRow> findWaitingElsewhere(
        @Param("userId") Long userId, @Param("excluded") Long excluded, @Param("waiting") Collection<ActionStatus> waiting);


    /**
     * 그 대화에서 그 플러그인의 통과한 호출 가운데 판정 시각이 그 사이인 것의 실행 번호다. 판정 순이다. 같은 플러그인의 다른 호출이 닫은 넘기기의 카드에 그
     * 호출의 turn 을 묶으려고 읽는다.
     */
    @Query("""
            select a.originExecutionId from ConnectorAction a
            where a.userId = :userId and a.conversationId = :conversationId and a.connectorId = :connectorId
              and a.passed = true and a.createdAt > :after and a.createdAt <= :until
            order by a.createdAt, a.id
            """)
    List<Long> findCallOrigins(
        @Param("userId") Long userId, @Param("conversationId") Long conversationId, @Param("connectorId") String connectorId,
        @Param("after") Instant after, @Param("until") Instant until);


    /**
     * 그 사용자의 열린 넘기기 가운데 대화가 있고 {@code since} 뒤에 생긴 것이다. 조건은 {@code ConnectorActionRepository.existsOpenHandoffSince} 와 같다. 브라우저 넘기기 카드가
     * 사람 차지를 만드는지 볼 때 쓴다(docs/features/browser/browser-lock/design.md 의 「주인 판정」).
     */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.conversationId is not null
                and a.handoff.need is not null and a.handoff.closedAt is null and a.handoff.at >= :since
            order by a.handoff.at desc
            """)
    List<ConnectorAction> findOpenHandoffsSince(@Param("userId") Long userId, @Param("since") Instant since);


    /** 그 하위 작업의 실행이 띄운 열린 넘기기다. 브라우저 차례 줄이 멈춘 하위 작업의 자리를 정한다. */
    @Query("""
            select a from ConnectorAction a
            where a.handoff.need is not null and a.handoff.closedAt is null
              and exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId)
            """)
    List<ConnectorAction> findOpenOfSubtask(@Param("subtaskId") Long subtaskId);


    /** 그 루트 실행 트리의 하위 작업이 아닌 실행이 띄운 열린 넘기기다. 브라우저 차례 줄이 닫힌 turn 의 자리를 정한다. */
    @Query("""
            select a from ConnectorAction a
            where a.handoff.need is not null and a.handoff.closedAt is null
              and exists (
                select e.id from AgentExecution e
                where e.id = a.originExecutionId and e.userId = a.userId and e.subtaskId is null
                  and (e.id = :rootId or e.rootExecutionId = :rootId)
              )
            """)
    List<ConnectorAction> findOpenInTree(@Param("rootId") Long rootId);


    /** 성공 확인을 먼저 저장한 로그인은 만료나 교체가 닫지 못한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.loginDispatch = 'CONFIRMED'
        where a.publicId = :card and a.userId = :owner and a.handoff.need = LOGIN
        and a.handoff.closedAt is null and a.loginDispatch is null
        """)
    int confirmLogin(@Param("card") UUID card, @Param("owner") Long owner);


    @Modifying(clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.loginDispatch = :next where a.publicId = :card and a.userId = :owner
        and a.handoff.need = LOGIN and a.handoff.closedAt is null and a.loginDispatch = :expected
        """)
    int changeLoginDispatch(@Param("card") UUID card, @Param("owner") Long owner,
        @Param("expected") String expected, @Param("next") String next);


    @Modifying(clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.loginDispatch = 'CONFIRMED' where a.handoff.need = LOGIN
        and a.handoff.closedAt is null and a.loginDispatch = 'CLOSING'
        """)
    int recoverConfirmedLogins();


    @Query("""
        select a from ConnectorAction a where a.id > :afterId and a.handoff.need = LOGIN
        and a.handoff.closedAt is null order by a.id
        """)
    List<ConnectorAction> findOpenLoginsAfter(@Param("afterId") Long afterId, Pageable pageable);


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.loginActivityAt = :now
        where a.id = :id and a.userId = :userId and a.handoff.need = LOGIN and a.handoff.closedAt is null
        and coalesce(a.loginActivityAt, a.handoff.at) = :observedAt and :now >= :observedAt
        """)
    int touchLogin(@Param("id") Long id, @Param("userId") Long userId, @Param("observedAt") Instant observedAt, @Param("now") Instant now);


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.handoff.closedAt = :now, a.handoff.outcome = :outcome, a.loginReplacementId = :replacementId, a.loginSiteDisplay = null
        where a.id = :id and a.userId = :userId and a.handoff.need = LOGIN and a.handoff.closedAt is null
        and coalesce(a.loginActivityAt, a.handoff.at) = :observedAt
        and (a.status is null or a.status not in (EXECUTING, WAITING, PENDING))
        and a.loginDispatch is null
        """)
    int closeLogin(@Param("id") Long id, @Param("userId") Long userId, @Param("observedAt") Instant observedAt, @Param("now") Instant now,
        @Param("outcome") HandoffOutcome outcome, @Param("replacementId") UUID replacementId);


    /** 카드 자리에 결과 한 줄을 남길 닫힌 로그인이다. 카드 없이 같은 실행이 이어 간 다시 로그인({@code RELOGGED})은 넣지 않는다. */
    @Query("""
        select a from ConnectorAction a where a.userId = :userId and a.conversationId = :conversationId
        and a.handoff.need = LOGIN and a.handoff.closedAt is not null
        and (a.handoff.outcome in (LOGIN_EXPIRED, INVALID) or a.loginReplacementId is not null
            or (:includeLoginResults = true and a.handoff.outcome in (DONE, DONE_UNCONFIRMED, STOPPED)))
        order by a.id desc
        """)
    List<ConnectorAction> closedLogins(@Param("userId") Long userId, @Param("conversationId") Long conversationId,
        @Param("includeLoginResults") boolean includeLoginResults, Pageable pageable);
}
