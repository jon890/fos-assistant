package com.bifos.assistant.connector.action.infra;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConnectorActionRepository extends JpaRepository<ConnectorAction, Long> {

    /**
     * 사람이 결정했거나 기한이 지나 끝난 그 상태의 줄 가운데 실행 시각, 확인 시각, 넘기기를 닫은 시각, 결정 시각 가운데 하나라도 {@code [from, to)} 인 줄이다.
     * 끝난 시각(넷 가운데 가장 늦은 것)으로 고르는 일은 부르는 쪽이 한다. 사람이 8일째에 확인하거나 넘기기를 닫아도 고르려고 만든 시각으로 자르지 않고
     * 사용자 색인({@code idx_connector_action_user_created} 의 앞쪽)으로 그 사용자의 판정 줄을 읽는다. {@code GREATEST} 는 MySQL 에서 칸 하나만 비어도
     * null 이라 칸마다 {@code OR} 로 쓴다. 줄 번호 순이다.
     */
    @Query("""
        select a from ConnectorAction a
        where a.userId = :userId and a.decidedAt is not null and a.status in :statuses
          and ((a.executedAt >= :from and a.executedAt < :to)
            or (a.acknowledgedAt >= :from and a.acknowledgedAt < :to)
            or (a.handoff.closedAt >= :from and a.handoff.closedAt < :to)
            or (a.decidedAt >= :from and a.decidedAt < :to))
        order by a.id
        """)
    List<ConnectorAction> findDecidedEnded(@Param("userId") Long userId, @Param("statuses") Collection<ActionStatus> statuses,
        @Param("from") Instant from, @Param("to") Instant to);


    /** 그 상태의 줄 수다. 배포가 실행 중인 승인한 호출을 셀 때 쓴다. */
    long countByStatus(ActionStatus status);


    Optional<ConnectorAction> findByDedupeKey(String dedupeKey);


    Optional<ConnectorAction> findByPublicId(UUID publicId);


    /** 그 실행이 카드 없이 허용받은 쓰기 줄이다. 부른 순이다. 예약 작업이 한 일을 만들 때 쓴다. */
    @Query("""
            select a from ConnectorAction a
            where a.originExecutionId = :executionId and a.userId = :userId and a.passed = true and a.risk <> READ
            order by a.id
            """)
    List<ConnectorAction> findPassedWrites(@Param("userId") Long userId, @Param("executionId") Long executionId);


    /** 그 사용자가 그 플러그인의 그 도구로 실행을 보낸 줄이다. 카드 없이 허용한 줄과 승인한 줄이다. 되살린 대상을 찾을 때 쓴다. */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.connectorId = :connectorId and a.hermesTool = :hermesTool
              and (a.passed = true or a.decidedAt is not null)
            order by a.id
            """)
    List<ConnectorAction> findSentCalls(
        @Param("userId") Long userId, @Param("connectorId") String connectorId, @Param("hermesTool") String hermesTool);


    /** 그 대화에서 그 도구의 가장 최근 줄이다. 평가가 로그인 카드의 상태를 볼 때 쓴다. */
    Optional<ConnectorAction> findFirstByUserIdAndConversationIdAndConnectorIdAndToolNameOrderByIdDesc(
        Long userId, Long conversationId, String connectorId, String toolName);


    /** 호출 허용에 앞서 저장한 판정 줄로 자식과 형제를 포함한 트리의 커넥터 호출 이력을 확인한다. */
    @Query("""
            select case when count(a) > 0 then true else false end
            from ConnectorAction a, AgentExecution e
            where a.originExecutionId = e.id and a.userId = e.userId
                and (e.id = :rootId or e.rootExecutionId = :rootId)
                and a.createdAt <= :at
            """)
    boolean existsCallInTreeBefore(@Param("rootId") Long rootId, @Param("at") Instant at);


    /**
     * 그 사용자의 열린 화면 넘기기가 {@code since} 뒤에 생긴 것이 있는가. 브라우저 자동 중지가 사람을 기다리는지 볼 때 쓴다.
     *
     * <p>대화가 없는 넘기기는 닫을 카드가 없어 영영 열려 있으므로 세지 않는다. 조건은 {@code ConnectorHandoffRepository} 의
     * 열린 넘기기와 같다.
     */
    @Query("""
            select case when count(a) > 0 then true else false end
            from ConnectorAction a
            where a.userId = :userId and a.conversationId is not null
                and a.handoff.need is not null and a.handoff.closedAt is null and a.handoff.at >= :since
            """)
    boolean existsOpenHandoffSince(@Param("userId") Long userId, @Param("since") Instant since);


    /**
     * 그 사용자의 결제 묶음 첫 줄 모두다. 브라우저 자동 중지가 끝나지 않은 결제가 있는지 볼 때 쓴다. 끝났는지와 마지막으로 제출한 시각은 봉인한 상태에만 있어 여기서
     * 좁히지 않는다.
     */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.paymentRootId = a.id and a.paymentFlow is not null
            """)
    List<ConnectorAction> findPaymentRootsOfUser(@Param("userId") Long userId);


    /** 그 결제 묶음에서 {@code since} 뒤에 사람에게 넘긴 화면이 있는가. 닫힌 넘기기도 센다. */
    @Query("""
            select case when count(a) > 0 then true else false end
            from ConnectorAction a
            where a.paymentRootId = :rootId and a.handoff.at >= :since
            """)
    boolean existsPaymentHandoffSince(@Param("rootId") Long rootId, @Param("since") Instant since);


    /**
     * 그 사용자의 살아 있는 사람 기다림 승인이 {@code since} 뒤에 처음 멈춘 것이 있는가. 브라우저 자동 중지가 사람을 기다리는지 볼 때
     * 쓴다(browser-cowork spec REQ1). 그 전에 멈춘 줄의 탭은 다시 켜진 브라우저에 없다.
     */
    @Query("""
            select case when count(a) > 0 then true else false end
            from ConnectorAction a
            where a.userId = :userId and a.status = :waiting and a.expiresAt > :now and a.waiting.since >= :since
            """)
    boolean existsWaitingSince(@Param("userId") Long userId, @Param("since") Instant since, @Param("now") Instant now,
        @Param("waiting") ActionStatus waiting);


    /**
     * 그 대화에서 그 사용자의 그 상태인 승인 줄을 늦은 것부터 준다. {@code subtaskId} 가 있으면 그 하위 작업 실행이 만든 줄만, 없으면 하위 작업 밖의 줄만
     * 고른다. 이어 가기가 사람 기다림 줄을 고른다.
     */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.conversationId = :conversationId and a.status = :status
              and ((:subtaskId is null and not exists (
                      select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId is not null))
                or exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId))
            order by a.id desc
            """)
    List<ConnectorAction> findLatestInScope(@Param("userId") Long userId, @Param("conversationId") Long conversationId,
        @Param("status") ActionStatus status, @Param("subtaskId") Long subtaskId);


    /** 그 상태의 승인 줄이다. 사람 기다림을 끝낼 줄을 고른다. 기다리는 줄은 사용자마다 몇 줄뿐이다. */
    List<ConnectorAction> findByStatus(ActionStatus status);


    /** 그 사용자의 기다리는 승인 줄이 가리키는 플러그인이다. 기다리는 시간이 지난 줄은 뺀다. */
    @Query("""
            select distinct a.connectorId from ConnectorAction a
            where a.userId = :userId and a.status = :status and a.expiresAt > :now
            """)
    List<String> findUnexpiredConnectorIdsByStatus(
        @Param("userId") Long userId, @Param("status") ActionStatus status, @Param("now") Instant now);


    List<ConnectorAction> findByUserIdAndStatusAndRiskIn(Long userId, ActionStatus status, Collection<ToolRisk> risks);


    /** 그 사용자의 그 상태이고 위험도가 주어진 것 가운데 하나인 승인 줄이 가리키는 플러그인이다. 사람의 브라우저 회수가 묻는다. */
    @Query("""
            select distinct a.connectorId from ConnectorAction a
            where a.userId = :userId and a.status = :status and a.risk in :risks
            """)
    List<String> findConnectorIdsByStatusAndRiskIn(
        @Param("userId") Long userId, @Param("status") ActionStatus status, @Param("risks") Collection<ToolRisk> risks);


    /**
     * 승인 줄의 상태를 바꾸기 전에 그 줄을 잠그고 읽는다.
     *
     * <p>같은 줄의 승인과 거절과 만료와 연결 해제가 순서대로 처리된다. 뒤에 온 쪽은 앞선 쪽이 커밋한 상태를 읽는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ConnectorAction a where a.publicId = :publicId")
    Optional<ConnectorAction> findByPublicIdForUpdate(@Param("publicId") UUID publicId);


    /** 줄의 사용자 번호만 읽는다. 엔티티를 영속성 문맥에 올리지 않아, 뒤이은 {@link #findByIdForUpdate(Long)} 가 잠근 뒤의 최신 칸을 읽는다. */
    @Query("select a.userId from ConnectorAction a where a.id = :id")
    Optional<Long> findUserIdById(@Param("id") Long id);


    /** 결제 묶음 첫 줄처럼 번호로 아는 줄을 잠그고 읽는다. 사용자 줄을 먼저 잠근 뒤 부른다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ConnectorAction a where a.id = :id")
    Optional<ConnectorAction> findByIdForUpdate(@Param("id") Long id);


    /**
     * 그 사용자가 그 대화에서 연 결제 묶음 첫 줄을 최근 것부터 모두 읽는다. 묶음 상태가 지워진 줄은 고르지 않는다. 끝난 묶음도 상태를 남기므로 개수로 자르면 다른 결제가 처리할 묶음을
     * 밀어낸다. 그래서 대화로 좁히고 자르지 않는다. 대화가 없으면 대화 없는 묶음을 읽는다.
     */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.paymentRootId = a.id and a.paymentFlow is not null
                and (a.conversationId = :conversationId or (:conversationId is null and a.conversationId is null))
            order by a.id desc
            """)
    List<ConnectorAction> findPaymentRoots(@Param("userId") Long userId, @Param("conversationId") Long conversationId);


    /**
     * 그 하위 작업이 넘겼거나 그 탭에서 누구든 넘긴 화면 가운데 결제 묶음이 없는 것이다(로그인, 본인 인증, 모르는 화면, 결제로 표시되지 않은 단추 등). 닫힌 것도 읽는다. 종류로 거르지 않는다. 사람이
     * 화면을 받았으면 거기서 무엇을 했는지 종류로는 알 수 없다. 대화가 없는 넘기기는 돌려줄 카드가 없어 영영 열려 있으므로 세지 않는다.
     */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.conversationId is not null and a.paymentRootId is null and a.handoff.need is not null
              and (a.handoff.tab in :tabs
                or exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId))
            order by a.id
            """)
    List<ConnectorAction> findPlainHandoffs(@Param("userId") Long userId, @Param("subtaskId") Long subtaskId, @Param("tabs") Collection<String> tabs);


    /**
     * 그때부터 사람이 받은 화면이 있었을 수 있는가. 어느 일이 어떤 종류로 넘겼든 아직 열려 있거나 그때부터 닫힌 카드가 있으면 참이다. 대화가 없는 넘기기는 사람에게 보이는
     * 카드가 없어 세지 않는다.
     *
     * <p>그 묶음의 카드는 그 뒤에 다시 열거나 단추로 닫으면 내역부터 다시 읽는다. 그래서 열려 있는 것과, 그 전에 넘긴 카드가 일을 그만둘 때 함께 닫힌 것은 세지 않는다.
     */
    @Query("""
            select count(a) > 0 from ConnectorAction a
            where a.userId = :userId and a.conversationId is not null and a.handoff.need is not null
              and (a.handoff.closedAt >= :since or a.handoff.closedAt is null)
              and (a.paymentRootId is null or a.paymentRootId <> :rootId
                or a.handoff.closedAt is not null and (a.handoff.at >= :since or a.handoff.outcome is null or a.handoff.outcome <> STOPPED))
            """)
    boolean mayHaveHandedSince(@Param("userId") Long userId, @Param("rootId") Long rootId, @Param("since") Instant since);


    /** 그 탭에서 넘긴 결제 묶음의 첫 줄 번호다. 어느 대화나 하위 작업이 넘겼는지 가리지 않는다. */
    @Query("select distinct a.paymentRootId from ConnectorAction a where a.userId = :userId and a.paymentRootId is not null and a.handoff.tab in :tabs")
    List<Long> findPaymentRootIdsOnTabs(@Param("userId") Long userId, @Param("tabs") Collection<String> tabs);


    /**
     * 그 실행들이 구매 일을 시작한 뒤 화면 조작으로 넘긴 주문서 카드다. 번호 순이다. 같은 종류의 다른 넘기기(게시, 전송 앞의 멈춤)는 결제 묶음이 없어 빠진다. 일을 시작한 실행이 하위
     * 작업이면 같은 하위 작업이 넘긴 것만 읽어, 한 답이 함께 맡긴 다른 구매의 주문서와 섞이지 않게 한다.
     */
    @Query("""
            select a from ConnectorAction a
            where a.originExecutionId in :executionIds and a.handoff.need = HUMAN_STEP and a.paymentRootId is not null
              and a.handoff.at >= :since
              and exists (select e.id from AgentExecution e, AgentExecution o
                where e.id = a.originExecutionId and o.id = :startedBy and (o.subtaskId is null or e.subtaskId = o.subtaskId))
            order by a.id
            """)
    List<ConnectorAction> findHandedSheets(@Param("executionIds") Collection<Long> executionIds, @Param("startedBy") Long startedBy,
        @Param("since") Instant since);


    /** 결제 묶음에 든 줄을 번호 순으로 읽는다. 승인값을 모으고 지금 넘기기를 찾는 데 쓴다. */
    List<ConnectorAction> findByPaymentRootIdOrderByIdAsc(Long paymentRootId);


    /** 하위 작업이 연 최근 결제 묶음의 첫 줄을 읽는다. 종료와 재개 판정에는 쓰지 않는다. */
    @Query(value = """
            select a.* from connector_action a
            where a.payment_root_id = a.id and a.payment_flow is not null
              and a.origin_execution_id in (select e.id from agent_execution e where e.subtask_id = :subtaskId)
            order by a.id desc
            limit 20
            """, nativeQuery = true)
    List<ConnectorAction> findPaymentRootsOfSubtask(@Param("subtaskId") Long subtaskId);


    /** 입력 수집은 기다림 시각이 있는 묶음만 읽는다. 닫힌 결과 모름까지 보는 종료 판정과 구분한다. */
    @Query("""
            select a from ConnectorAction a
            where a.paymentWaitSince is not null and a.paymentRootId = a.id and a.paymentFlow is not null
              and a.originExecutionId in (select e.id from AgentExecution e where e.subtaskId = :subtaskId)
            order by a.id desc
            """)
    List<ConnectorAction> findWaitingPaymentRootsOfSubtask(@Param("subtaskId") Long subtaskId);


    /** 작업 종료와 재개 때는 오래된 결제도 빠뜨리지 않는다. */
    @Query("""
            select a from ConnectorAction a
            where a.paymentRootId = a.id and a.paymentFlow is not null
              and a.originExecutionId in (select e.id from AgentExecution e where e.subtaskId = :subtaskId)
            """)
    List<ConnectorAction> findPaymentRootsForSettlement(@Param("subtaskId") Long subtaskId);


    /** 그 사용자의 결제 묶음 가운데 서버나 비서를 기다리는 첫 줄이다. 묶음 상태는 암호문이라 부르는 쪽이 열어 본다. */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.paymentRootId = a.id and a.paymentFlow is not null and a.paymentWaitSince is not null
            order by a.id
            """)
    List<ConnectorAction> findWaitingPaymentRootsByUser(@Param("userId") Long userId);


    /**
     * 지금 결제 단추를 누르고 있는 승인 줄의 번호다. 승인한 결제는 {@code EXECUTING} 이고, 인증 뒤 확정 단추를 누른 줄은 {@code WAITING} 인 채
     * {@code confirm_claimed_at} 이 {@code pressedAfter} 뒤이고 {@code confirm_finished_at} 이 비었다. 주문서만 채우는 승인은 상품 카드가 없어 고르지 않는다.
     */
    @Query("""
            select a.id from ConnectorAction a
            where a.userId = :userId and a.risk = PURCHASE
                and a.productOfferId is not null
                and (a.status = EXECUTING
                    or a.status = WAITING
                        and exists (select e.actionId from ConnectorActionExecution e
                            where e.actionId = a.id and e.confirmClaimedAt > :pressedAfter and e.confirmFinishedAt is null))
            """)
    List<Long> findSubmittingPurchases(@Param("userId") Long userId, @Param("pressedAfter") Instant pressedAfter);


    /** 기다림 시각이 {@code before} 보다 앞선 결제 묶음 첫 줄의 번호다. 시간 제한 일정이 쓴다. */
    @Query("""
            select a.id from ConnectorAction a
            where a.paymentWaitSince < :before and a.paymentRootId = a.id and a.paymentFlow is not null
            order by a.id
            """)
    List<Long> findPaymentRootsWaitingBefore(@Param("before") Instant before);


    /** 다시 알림 시계가 도는 결제 묶음 첫 줄의 번호다. 다시 알림 일정이 쓴다. */
    @Query("""
            select a.id from ConnectorAction a
            where a.paymentClockFrom is not null and a.paymentRootId = a.id and a.paymentFlow is not null
            order by a.id
            """)
    List<Long> findPaymentRootsWithClock();


    /** 기다리거나 할 일로 내린 결제 묶음 첫 줄의 번호다. 기동 정리가 쓴다. */
    @Query("""
            select a.id from ConnectorAction a
            where a.paymentWaitSince is not null and a.paymentRootId = a.id and a.paymentFlow is not null
            order by a.id
            """)
    List<Long> findWaitingPaymentRoots();


    /** 그 사용자의 줄 여럿을 번호 순으로 잠그고 읽는다. 맡긴 일 카드의 그만두기가 그 카드의 승인 줄을 닫을 때 쓴다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ConnectorAction a where a.userId = :userId and a.publicId in :publicIds order by a.id")
    List<ConnectorAction> findByUserIdAndPublicIdInForUpdate(
        @Param("userId") Long userId, @Param("publicIds") Collection<UUID> publicIds);


    /** 연결을 해제하거나 값을 다시 등록할 때 그 연결의 답을 기다리는 줄을 잠그고 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.connectorId = :connectorId and a.status = :status
            order by a.id
            """)
    List<ConnectorAction> findByUserIdAndConnectorIdAndStatusForUpdate(
        @Param("userId") Long userId,
        @Param("connectorId") String connectorId,
        @Param("status") ActionStatus status);


    /** 앞 카드를 닫는 도구의 새 승인 줄을 만들 때 그 사용자의 그 플러그인, 그 도구의 그 상태 줄을 번호 순으로 잠그고 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.connectorId = :connectorId and a.toolName = :toolName and a.status = :status
            order by a.id
            """)
    List<ConnectorAction> findByUserIdAndConnectorIdAndToolNameAndStatusForUpdate(
        @Param("userId") Long userId,
        @Param("connectorId") String connectorId,
        @Param("toolName") String toolName,
        @Param("status") ActionStatus status);


    /** 같은 실행이 같은 도구를 같은 인자로 다시 불렀는지 본다. */
    Optional<ConnectorAction> findFirstByOriginExecutionIdAndHermesToolAndArgsSha256AndStatusOrderByIdAsc(
        Long originExecutionId, String hermesTool, String argsSha256, ActionStatus status);


    List<ConnectorAction> findByConversationIdAndUserIdAndStatusOrderByIdAsc(
        Long conversationId, Long userId, ActionStatus status);


    /** 그 대화에 만든 승인 줄의 수다. 상태는 승인 줄에만 있어, 승인 없이 지나가거나 막힌 호출의 줄은 세지 않는다. */
    long countByConversationIdAndUserIdAndStatusIsNotNull(Long conversationId, Long userId);


    /** 그 대화에서 그 상태이고 주인이 아직 확인하지 않은 줄이다. 확인하지 않은 {@code UNKNOWN} 을 늘 카드로 그리려고 읽는다. */
    List<ConnectorAction> findByConversationIdAndUserIdAndStatusAndAcknowledgedAtIsNullOrderByIdAsc(
        Long conversationId, Long userId, ActionStatus status);


    /** 그 상태가 아닌 승인 줄이다. 승인 줄이 아닌 판정 줄은 상태가 비어 있어 걸리지 않는다. */
    List<ConnectorAction> findTop20ByConversationIdAndUserIdAndStatusNotOrderByIdDesc(
        Long conversationId, Long userId, ActionStatus status);


    List<ConnectorAction> findByStatusAndExpiresAtBefore(ActionStatus status, Instant now);


    /** 그 사용자가 그 커넥터의 그 도구로 남긴, 결과 글이 있는 줄이다. 재시도 식별자를 남긴 UNKNOWN 줄을 찾는다. */
    List<ConnectorAction> findByUserIdAndConnectorIdAndHermesToolAndStatusAndStoredResultTextIsNotNull(
        Long userId, String connectorId, String hermesTool, ActionStatus status);


    /** 그 사용자의 그 상태인 줄이다. 만든 순이다. */
    List<ConnectorAction> findByUserIdAndStatusOrderByIdAsc(Long userId, ActionStatus status);


    /** 살펴보기 트리의 실행이 만든 승인 대기 카드만 보고에 싣는다. */
    @Query("""
            select a.publicId from ConnectorAction a
            where a.status = :status and exists (
                select e.id from AgentExecution e
                where e.id = a.originExecutionId and e.userId = a.userId
                  and (e.id = :rootId or e.rootExecutionId = :rootId)
            )
            order by a.id
            """)
    List<UUID> findPublicIdsForTree(@Param("rootId") Long rootId, @Param("status") ActionStatus status);


    /** 살펴보기 트리의 실행이 만든 승인 줄 가운데 사람의 답을 기다리는 것의 수다. 주인이 확인한 줄은 세지 않는다. */
    @Query("""
            select count(a) from ConnectorAction a
            where a.status in :statuses and a.acknowledgedAt is null and exists (select e.id from AgentExecution e
                where e.id = a.originExecutionId and e.userId = a.userId and (e.id = :rootId or e.rootExecutionId = :rootId))
            """)
    long countWaitingForTree(@Param("rootId") Long rootId, @Param("statuses") Collection<ActionStatus> statuses);


    /** 일반 정리 대상인 실행 줄이다. 원고 job 링크가 있는 줄은 job 정리가 끝내므로 뺀다. */
    @Query("""
            select a from ConnectorAction a
            where a.status = :status
              and not exists (select s.id from ContentDraftSnapshot s where s.job.actionId = a.id)
            """)
    List<ConnectorAction> findByStatusWithoutContentJob(@Param("status") ActionStatus status);


    /** 오래 실행 중인 줄이다. 이어 간 시각을 쓰고, 판매처 선택으로 먼저 승인한 줄은 실제로 만든 시각부터 센다. */
    @Query("""
            select a from ConnectorAction a
            where a.status = :status
              and coalesce(a.waiting.resumedAt, case
                when a.risk = PURCHASE
                  and a.decidedAt < a.createdAt then a.createdAt
                else a.decidedAt end) < :before
              and not exists (select s.id from ContentDraftSnapshot s where s.job.actionId = a.id)
            """)
    List<ConnectorAction> findByStatusWithoutContentJobDecidedBefore(
        @Param("status") ActionStatus status, @Param("before") Instant before);


    /** 그 대화에서 아직 전하지 않은 끝난 승인 줄이다. 만든 순이다. */
    List<ConnectorAction> findByConversationIdAndStatusInAndResultDeliveredAtIsNullOrderByIdAsc(
        Long conversationId, Collection<ActionStatus> statuses);


    /** 그 대화와 그 사용자의 승인 줄 가운데 그 번호들이다. 순서는 정하지 않는다. */
    List<ConnectorAction> findByConversationIdAndUserIdAndPublicIdIn(
        Long conversationId, Long userId, Collection<UUID> publicIds);


    /**
     * 그 대화에 열린 승인, 다음 turn 으로 아직 전하지 않은 끝난 승인, 닫지 않은 넘기기가 있는가. 정리기가 점검 자리를 지울지 본다
     * (ADR-20261203 / check-run-spot).
     */
    @Query("""
            select case when count(a) > 0 then true else false end from ConnectorAction a
            where a.conversationId = :conversationId
              and (a.status in :open
                   or (a.status in :delivered and a.resultDeliveredAt is null)
                   or (a.handoff.need is not null and a.handoff.closedAt is null))
            """)
    boolean holdsConversation(
        @Param("conversationId") Long conversationId,
        @Param("open") Collection<ActionStatus> open,
        @Param("delivered") Collection<ActionStatus> delivered);


    /** 그 가운데 하위 작업 실행이 만든 줄의 공개 번호다. 그 결과는 자동 turn 이 아니라 하위 작업의 다시 실행이 받는다. */
    @Query("""
            select a.publicId from ConnectorAction a
            where a.publicId in :publicIds
              and exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId is not null)
            """)
    List<UUID> findPublicIdsInSubtasks(@Param("publicIds") Collection<UUID> publicIds);


    /** 전하지 않은 끝난 승인 줄이 있는 대화들이다. 대화 없이 돈 실행의 줄과 하위 작업 실행의 줄(그 하위 작업이 받는다)은 뺀다. */
    @Query("""
            select distinct a.conversationId from ConnectorAction a
            where a.status in :statuses and a.resultDeliveredAt is null and a.conversationId is not null
              and not exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId is not null)
            """)
    List<Long> findConversationsWithUndelivered(@Param("statuses") Collection<ActionStatus> statuses);


    /**
     * 아직 전하지 않은 줄에만 전한 시각을 적는다.
     *
     * @return 적은 줄 수. 이미 전한 줄은 세지 않는다
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.resultDeliveredAt = :now
            where a.publicId in :publicIds and a.resultDeliveredAt is null
            """)
    int markDelivered(@Param("publicIds") Collection<UUID> publicIds, @Param("now") Instant now);


    /**
     * Control Plane 이 다시 로그인한 기다림의 열린 넘기기를 닫고, 새 결과를 자동 turn 으로 전하게 전한 표시를 비운다(docs/features/browser/in-chat-login/design.md
     * 의 「PR3 승인한 주문서 채우기」). 이어 가면 {@code RELOGGED}, 끝내면 {@code UNAVAILABLE} 로 닫는다. 같은 행 잠금 아래에서 엔티티를 바꾼 뒤 부른다.
     *
     * @return 닫은 줄 수. 그사이 닫혔으면 0
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.handoff.closedAt = :now, a.handoff.outcome = :outcome, a.resultDeliveredAt = null, a.loginSiteDisplay = null
            where a.id = :id and a.handoff.need is not null and a.handoff.closedAt is null
            """)
    int closeAndRedeliver(@Param("id") Long id, @Param("now") Instant now, @Param("outcome") HandoffOutcome outcome);


    /**
     * 결과를 다시 자동 turn 으로 전하게 전한 표시를 비운다. 다시 로그인하는 동안 기다림을 전하지 않으려고 둔 표시를 카드로 넘기거나 기다림을 끝낼 때 쓴다
     * (docs/features/browser/in-chat-login/design.md 의 「PR3 승인한 주문서 채우기」). 부르는 쪽의 트랜잭션 안에서 엔티티를 바꾼 뒤에 부른다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ConnectorAction a set a.resultDeliveredAt = null where a.id = :id")
    int reopenDelivery(@Param("id") Long id);


    /**
     * 결과를 모르는 줄이나 실행하지 못하고 닫은 줄에 주인이 확인한 시각을 적는다. 상태는 그대로다(docs/features/connectors/connector-policy/spec.md 의
     * DECISION2). 이미 적힌 시각은 덮지 않는다. 어느 줄을 받는지는 부르는 쪽이 잠근 줄로 정하고, 여기서는 그 사이 상태가 바뀌지 않았는지만 본다.
     *
     * @param status 부르는 쪽이 본 상태
     * @return 적은 줄 수. 이미 확인했거나 상태가 바뀌었으면 0
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.acknowledgedAt = :now
            where a.id = :id and a.status = :status and a.acknowledgedAt is null
            """)
    int acknowledge(@Param("id") Long id, @Param("status") ActionStatus status, @Param("now") Instant now);


    /** 지운 에이전트를 정리할 때 그 에이전트를 가리키는 줄의 에이전트를 비운다. 승인 이력이므로 줄은 남긴다. 바뀐 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ConnectorAction a set a.agentId = null where a.agentId = :agentId")
    int clearAgentOf(@Param("agentId") Long agentId);


    /**
     * 사용자·대화 잠금 안에서 개인 본문과 key 참조만 지운다. 감사와 중복 방지 칸은 바꾸지 않는다. 결제 묶음 상태를 지우면 일정이 그 줄을 풀지 못하므로
     * 기다림 시각도 함께 비운다. 묶음 번호는 남긴다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ConnectorAction a
            set a.storedArgsJson = null, a.argsKeyId = null, a.storedResultText = null, a.resultKeyId = null,
                a.handoff.note = null, a.handoff.noteKeyId = null,
                a.handoff.guide = null, a.handoff.guideKeyId = null, a.loginSiteDisplay = null, a.loginSite = null,
                a.paymentFlow = null, a.paymentFlowKeyId = null, a.paymentWaitSince = null, a.bodyErasedAt = :now
            where a.id in :ids and a.bodyErasedAt is null
            """)
    int eraseBodiesOf(@Param("ids") Collection<Long> ids, @Param("now") Instant now);


    /** 같은 열린 카드에 경쟁하는 요청이 먼저 고른 공개 표시를 덮지 않는다. */
    @Modifying(clearAutomatically = true)
    @Query("""
            update ConnectorAction a set a.loginSiteDisplay = :display
            where a.id = :id and a.userId = :userId and a.handoff.need = :need and a.handoff.at = :openedAt
                and a.handoff.closedAt is null and a.bodyErasedAt is null
                and (a.loginSiteDisplay = :previous or (a.loginSiteDisplay is null and :previous is null))
            """)
    int rememberLoginSiteDisplay(@Param("id") Long id, @Param("userId") Long userId, @Param("need") HandoffNeed need,
        @Param("openedAt") Instant openedAt, @Param("previous") String previous, @Param("display") String display);


    /** 실행과 복구에 필요한 열린 줄의 본문을 남긴다. */
    @Query("""
            select a.id from ConnectorAction a
            where a.conversationId = :conversationId and a.bodyErasedAt is null
                and (a.status is null or a.status not in :open)
            order by a.id
            """)
    List<Long> findErasableBodyIds(@Param("conversationId") Long conversationId,
        @Param("open") Collection<ActionStatus> open);


    /** 본문 삭제 도입 전에 purge한 대화에서 아직 지우지 않은 승인 본문을 찾는다. */
    @Query("""
            select distinct a.conversationId from ConnectorAction a, Conversation c
            where a.conversationId = c.id and c.deletedAt is not null and c.purgedAt is not null
                and a.bodyErasedAt is null and a.conversationId not in :skipped
                and (a.status is null or a.status not in :open)
            order by a.conversationId
            """)
    List<Long> findPurgedConversationsWithBodies(@Param("skipped") List<Long> skipped,
        @Param("open") Collection<ActionStatus> open, Pageable pageable);


    /** 그 연결에 그 상태의 승인 줄이 있는가. */
    boolean existsByUserIdAndConnectorIdAndStatus(Long userId, String connectorId, ActionStatus status);


    /** 그 시각 뒤에 만든 그 위험도의 승인 줄이다. 구매 일 판정이 일을 찾는다(task-knowledge 설계 「구매 일 판정(PR1)」). */
    List<ConnectorAction> findByRiskAndStatusIsNotNullAndCreatedAtGreaterThanEqualOrderByIdAsc(ToolRisk risk, Instant from);


    /** 그 대화에서 그 플러그인 도구를 판정한 줄이다. 구매 일 판정이 일의 turn 을 고른다. */
    List<ConnectorAction> findByConversationIdAndConnectorIdOrderByIdAsc(Long conversationId, String connectorId);


    /** 그 연결에서 그 에이전트의 실행이 판정한 줄 가운데 그 상태인 것이다. 연결을 에이전트에서 뗄 때 고른다. */
    List<ConnectorAction> findByUserIdAndConnectorIdAndAgentIdAndStatus(
        Long userId, String connectorId, Long agentId, ActionStatus status);


    /** 그 대화의 수동 결제 넘기기를 최근순으로 찾는다. 더 최근의 최종 결제 시도가 있으면 이전 줄을 빼고 반환한다. */
    @Query("""
            select a from ConnectorAction a
            where a.conversationId = :conversationId and a.userId = :userId and a.connectorId = :connectorId
              and a.handoff.need = :need and a.status = :status
              and not exists (select newer.id from ConnectorAction newer where newer.conversationId = a.conversationId
                and newer.userId = a.userId and newer.connectorId = a.connectorId and newer.toolName = :finalTool
                and newer.status is not null and newer.id > a.id)
            order by a.handoff.at desc, a.id desc
            """)
    List<ConnectorAction> findHandedOff(
        @Param("conversationId") Long conversationId,
        @Param("userId") Long userId,
        @Param("connectorId") String connectorId,
        @Param("need") HandoffNeed need,
        @Param("status") ActionStatus status,
        @Param("finalTool") String finalTool,
        Pageable page);


    /**
     * 사용자 정리 때 그 사용자의 승인 줄을 모두 지운다(ADR-20261101 / user-purge). 실행 줄은 외래 키의 {@code ON DELETE CASCADE} 로
     * 함께 지워진다. 지운 행 수를 돌려준다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ConnectorAction a where a.userId = :userId")
    int deleteAllOfUser(@Param("userId") Long userId);


    /** 그 하위 작업의 실행(그 안에서 맡긴 실행 포함)이 띄운 로그인 카드가 아직 열려 있는가. 승인한 실행이 로그인에서 멈춘 줄은 세지 않는다. */
    @Query("""
            select count(a) > 0 from ConnectorAction a
            where a.userId = :userId and a.status is null and a.handoff.need = LOGIN and a.handoff.closedAt is null
              and exists (select e.id from AgentExecution e where e.id = a.originExecutionId and e.subtaskId = :subtaskId)
            """)
    boolean existsOpenLoginOfSubtask(@Param("userId") Long userId, @Param("subtaskId") Long subtaskId);


    /**
     * 그 사용자의 Control Plane 동작 가운데 그 도구의 열린 넘기기 줄이다. 대화에서 부탁한 사이트 연결이 같은 사이트의 열린 카드를 찾는다
     * (chat-service-connection 설계 「PR2 연결 도구」 의 4). 오래된 것부터다.
     */
    @Query("""
            select a from ConnectorAction a
            where a.userId = :userId and a.connectorId = :connectorId and a.toolName = :toolName
              and a.handoff.need is not null and a.handoff.closedAt is null
            order by a.id
            """)
    List<ConnectorAction> findOpenHandoffsOfTool(
        @Param("userId") Long userId, @Param("connectorId") String connectorId, @Param("toolName") String toolName);


    /** 그 대화와 탭에 그 종류로 {@code since} 뒤에 연 Control Plane 넘기기 줄의 수다. 인자 해시가 같은 줄만 센다. 비서가 같은 화면을 넘긴 횟수 상한에 쓴다. */
    @Query("""
            select count(a) from ConnectorAction a
            where a.userId = :userId and a.conversationId = :conversationId and a.connectorId = :connectorId and a.toolName = :toolName
              and a.handoff.tab = :tab and a.handoff.need = :need and a.argsSha256 = :argsSha256 and a.createdAt >= :since
            """)
    long countScreenHandoffs(@Param("userId") Long userId, @Param("conversationId") Long conversationId, @Param("connectorId") String connectorId,
        @Param("toolName") String toolName, @Param("tab") String tab, @Param("need") HandoffNeed need, @Param("argsSha256") String argsSha256,
        @Param("since") Instant since);


    /** 그 사용자의 그 탭에 열린 넘기기가 있는가. 종류와 넘긴 쪽(플러그인, Control Plane)을 가리지 않는다. 사람에게 화면을 넘기기 전에 본다. */
    @Query("""
            select count(a) > 0 from ConnectorAction a
            where a.userId = :userId and a.handoff.tab = :tab and a.handoff.need is not null and a.handoff.closedAt is null
            """)
    boolean existsOpenHandoffOnTab(@Param("userId") Long userId, @Param("tab") String tab);


    /** 열린 넘기기의 시각을 새로 적는다. 다시 부탁한 연결 카드를 웹이 새로 펼칠 카드로 알아본다. 닫힌 줄은 바꾸지 않는다. */
    @Modifying(flushAutomatically = true)
    @Query("update ConnectorAction a set a.handoff.at = :at where a.id = :id and a.handoff.closedAt is null")
    int touchHandoff(@Param("id") Long id, @Param("at") Instant at);
}
