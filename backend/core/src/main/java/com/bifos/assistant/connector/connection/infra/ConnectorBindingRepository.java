package com.bifos.assistant.connector.connection.infra;

import com.bifos.assistant.connector.connection.domain.BoundConnector;
import com.bifos.assistant.connector.connection.domain.BoundUse;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.DetachTarget;
import com.bifos.assistant.connector.connection.domain.DueBinding;
import com.bifos.assistant.connector.connection.domain.EventWatchTarget;
import com.bifos.assistant.connector.connection.domain.ReadyBinding;
import com.bifos.assistant.connector.connection.domain.RestartWaiting;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.BindingOrigin;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConnectorBindingRepository extends JpaRepository<ConnectorBinding, Long> {

    /** 도구 호출 판정이 트랜잭션 밖에서 연결 상태와 에이전트의 profile 을 읽으므로 둘을 한 번에 읽는다. */
    @EntityGraph(attributePaths = {"agent", "connection"})
    List<ConnectorBinding> findByAgentId(Long agentId);


    List<ConnectorBinding> findByConnectionId(Long connectionId);


    /** 그 연결들 가운데 에이전트에 붙은 줄이 있는 연결의 번호다. 트랜잭션 밖에서도 읽도록 번호만 준다. */
    @Query("select b.connection.id from ConnectorBinding b where b.connection.id in :connectionIds")
    Set<Long> findBoundConnectionIds(@Param("connectionIds") Collection<Long> connectionIds);


    /** 그 profile 의 에이전트에 붙은 그 플러그인의 연결이다. 실행 밖 호출의 본문에 넣을 값을 찾는다. 하나보다 많으면 고르지 않는다. */
    @Query("select b.connection from ConnectorBinding b where b.agent.hermesProfile = :profile and b.agent.deletedAt is null"
        + " and b.connection.connectorId = :connectorId")
    List<ConnectorConnection> findBoundConnections(@Param("profile") String profile, @Param("connectorId") String connectorId);


    /** 그 profile 의 에이전트에 붙은 연결들과 마지막 사용 시각이다. 생성자 식을 문자열로 두는 까닭은 {@link #findApplyDue} 와 같다. */
    @Query("select new com.bifos.assistant.connector.connection.domain.BoundUse(b.connection.id, b.connection.connectorId, b.mcpServer,"
        + " b.connection.lastUsedAt)"
        + " from ConnectorBinding b where b.agent.hermesProfile = :profile and b.agent.deletedAt is null")
    List<BoundUse> findUsesByProfile(@Param("profile") String profile);


    Optional<ConnectorBinding> findByAgentIdAndConnectionId(Long agentId, Long connectionId);


    boolean existsByAgentId(Long agentId);


    /** 에이전트 목록이 준비하는 중인 연결을 한 번에 읽는다. 트랜잭션 밖에서 에이전트와 연결을 읽으므로 함께 가져온다. */
    @EntityGraph(attributePaths = {"agent", "connection"})
    List<ConnectorBinding> findByAgentIdInAndStatusAndConnectionStatus(
        Collection<Long> agentIds, BindingStatus status, ConnectionStatus connectionStatus);


    /** 관리자 목록이 같은 그룹 사용자의 바인딩을 한 번에 읽는다. */
    List<ConnectorBinding> findByConnectionUserIdIn(Collection<Long> userIds);


    @EntityGraph(attributePaths = {"agent", "connection"})
    List<ConnectorBinding> findByConnectionUserIdAndOrigin(Long userId, BindingOrigin origin);


    @Query("select distinct b.connection.userId from ConnectorBinding b where b.origin = :origin")
    List<Long> findUserIdsByOrigin(@Param("origin") BindingOrigin origin);


    /**
     * 반영 예정 시각이 지났고 재시작 대기가 아닌 바인딩의 번호들이다(ADR-20261204 / connector-apply).
     *
     * <p>재시작 대기 바인딩은 재시작 감지({@link #findRestartWaiting})가 맡는다. JPQL 생성자 식이 전체 이름을 요구하므로 텍스트 블록 대신 문자열로 둔다.
     * 문자열 안의 전체 이름은 Checkstyle 의 {@code fullyQualifiedName} 대상이 아니다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.DueBinding(b.id, b.agent.id, b.connection.userId)"
        + " from ConnectorBinding b"
        + " where b.applyDueAt <= :now and b.restartRequired = false and b.cyclePhase is null"
        + " order by b.applyDueAt")
    List<DueBinding> findApplyDue(@Param("now") Instant now);


    /**
     * 껐다 켜기 단계이고 실패 표시가 없는 바인딩의 번호들이다(ADR-20261204 / connector-apply). 생성자 식을 문자열로 두는
     * 까닭은 {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.DueBinding(b.id, b.agent.id, b.connection.userId)"
        + " from ConnectorBinding b"
        + " where b.cyclePhase is not null and b.applyFailedAt is null"
        + " order by b.id")
    List<DueBinding> findCycling();


    /**
     * 재시작 감지가 맡는 재시작 대기 바인딩의 번호들이다(ADR-20261204 / connector-apply). 실패 표시가 있거나 껐다 켜기 단계거나
     * 반영 예정 시각이 아직 오지 않은 바인딩과 대기 시각이 빈 옛 바인딩은 뺀다. 꺼진 동안 {@code plugin_updated} 를 받은 바인딩은 켠 뒤 반영 예정 시각이 남는데,
     * 반영 예정 확인은 재시작 대기를 건너뛰므로 시각이 지나면 여기서 맡는다. 생성자 식을 문자열로 두는 까닭은 {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.DueBinding(b.id, b.agent.id, b.connection.userId)"
        + " from ConnectorBinding b"
        + " where b.restartRequired = true and b.restartRequiredSince is not null and b.applyFailedAt is null"
        + " and b.cyclePhase is null and (b.applyDueAt is null or b.applyDueAt <= :now)"
        + " order by b.id")
    List<DueBinding> findRestartWaiting(@Param("now") Instant now);


    /**
     * {@link #findRestartWaiting} 가운데 대기 시각이 {@code before} 보다 앞선 바인딩의 번호들이다. 재시작 감지가 기동 시각을 읽은 뒤
     * 반영 맞출 대상이 있을 때만 카탈로그를 읽으려고 쓴다. 생성자 식을 문자열로 두는 까닭은 {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.DueBinding(b.id, b.agent.id, b.connection.userId)"
        + " from ConnectorBinding b"
        + " where b.restartRequired = true and b.restartRequiredSince < :before and b.applyFailedAt is null"
        + " and b.cyclePhase is null and (b.applyDueAt is null or b.applyDueAt <= :now)"
        + " order by b.id")
    List<DueBinding> findRestartWaitingBefore(@Param("now") Instant now, @Param("before") Instant before);


    /**
     * 공유 gateway 재시작으로 풀릴 재시작 대기 바인딩의 연결 사용자와 대기 시각이다(ADR-20261204 / connector-apply). 운영 정기
     * 작업이 재시작할지 정할 때 읽는다. 재시작 감지({@link #findRestartWaiting})처럼 실패 표시가 있거나 껐다 켜기 단계거나 대기 시각이 빈 옛
     * 바인딩은 뺀다. 재시작으로 풀리지 않아 세면 운영 작업이 재시작을 되풀이한다. 반영 예정 시각이 남은 바인딩도 재시작을 기다리므로 센다.
     * 생성자 식을 문자열로 두는 까닭은 {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.RestartWaiting(b.connection.userId, b.restartRequiredSince)"
        + " from ConnectorBinding b"
        + " where b.restartRequired = true and b.restartRequiredSince is not null and b.applyFailedAt is null"
        + " and b.cyclePhase is null")
    List<RestartWaiting> findRestartWaitingOwners();


    /**
     * 관리자 알림을 보낼 바인딩의 번호들이다(ADR-20261204 / connector-apply). 이 대기에 아직 알리지 않은 {@code PENDING} 바인딩
     * 가운데 자동 반영이 실패했거나 대기 시각이 {@code before} 이전인 것이다. 없앤 플러그인({@code removed})의 바인딩은 다시 확인해도
     * 반영할 수 없어 뺀다. 생성자 식을 문자열로 두는 까닭은 {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.DueBinding(b.id, b.agent.id, b.connection.userId)"
        + " from ConnectorBinding b"
        + " where b.adminNotifiedAt is null and b.connection.connectorId not in :removed"
        + " and b.status = com.bifos.assistant.connector.connection.domain.type.BindingStatus.PENDING"
        + " and (b.applyFailedAt is not null or b.waitingSince <= :before)"
        + " order by b.id")
    List<DueBinding> findAdminAlertDue(@Param("before") Instant before, @Param("removed") Collection<String> removed);


    /**
     * 그 에이전트들에 붙어 바인딩과 연결이 모두 그 상태인 줄이다. 에이전트 목록의 할 수 있는 일이 쓴다. 생성자 식을 문자열로 두는
     * 까닭은 {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.ReadyBinding(b.id, b.agent.id, b.connection.userId,"
        + " b.agent.hermesProfile, b.connection.connectorId, b.updatedAt)"
        + " from ConnectorBinding b"
        + " where b.agent.id in :agentIds and b.status = :status and b.connection.status = :connectionStatus"
        + " order by b.id")
    List<ReadyBinding> findUsableByAgentIds(
        @Param("agentIds") Collection<Long> agentIds,
        @Param("status") BindingStatus status,
        @Param("connectionStatus") ConnectionStatus connectionStatus);


    /**
     * 그 에이전트들에 붙은 모든 바인딩의 플러그인 id 다. 바인딩과 연결의 상태는 보지 않는다. 플러그인이 카탈로그에서 빠진 에이전트를
     * 찾는 데 쓴다. 생성자 식을 문자열로 두는 까닭은 {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.BoundConnector(b.agent.id, b.connection.connectorId)"
        + " from ConnectorBinding b"
        + " where b.agent.id in :agentIds"
        + " order by b.id")
    List<BoundConnector> findBoundConnectorsByAgentIds(@Param("agentIds") Collection<Long> agentIds);


    /**
     * 그 상태이고 번호가 {@code after} 보다 큰 바인딩을 번호 순으로 읽는다(ADR-20261009 / connector-install-drift).
     *
     * <p>정의 어긋남 점검이 {@code READY} 바인딩을 한 주기에 {@code page} 크기만큼 읽고 다음 주기는 그 뒤부터 읽는다. 생성자 식을
     * 문자열로 두는 까닭은 {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.ReadyBinding(b.id, b.agent.id, b.connection.userId,"
        + " b.agent.hermesProfile, b.connection.connectorId, b.updatedAt)"
        + " from ConnectorBinding b"
        + " where b.status = :status and b.id > :after"
        + " order by b.id")
    List<ReadyBinding> findReadyAfter(@Param("status") BindingStatus status, @Param("after") Long after, Pageable page);


    /**
     * 사건 감지를 켠 바인딩을 번호 순으로 읽는다(ADR-20261105 / event-watch). 생성자 식을 문자열로 두는 까닭은
     * {@link #findApplyDue} 와 같다.
     */
    @Query("select new com.bifos.assistant.connector.connection.domain.EventWatchTarget(b.id, b.agent.id, b.agent.code,"
        + " b.connection.userId, b.agent.hermesProfile, b.connection.connectorId, b.status, b.desiredEnabled,"
        + " b.connection.status, b.eventWatchState)"
        + " from ConnectorBinding b where b.eventWatchEnabled = true order by b.id")
    List<EventWatchTarget> findEventWatchTargets();


    /** 그 연결의 바인딩 줄을 모두 잠근다. 같은 연결에 사건 감지를 둘 켜지 않게 한다. 잠그는 순서는 번호 순이다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from ConnectorBinding b where b.connection.id = :connectionId order by b.id")
    List<ConnectorBinding> lockByConnectionId(@Param("connectionId") Long connectionId);


    /** 바인딩 줄을 잠그고 사건 감지 상태만 다시 읽는다. 먼저 읽어 둔 엔티티는 잠가도 옛 값이라 칸을 고른다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b.eventWatchState from ConnectorBinding b where b.id = :id and b.eventWatchEnabled = true")
    Optional<String> lockEventWatchState(@Param("id") Long id);


    /** 사건 감지 상태만 덮어쓴다. 켜져 있는 줄만 바꾸고 {@code updated_at} 은 바꾸지 않는다. 바꾼 줄 수를 돌려준다. */
    @Modifying
    @Query("update ConnectorBinding b set b.eventWatchState = :state where b.id = :id and b.eventWatchEnabled = true")
    int writeEventWatchState(@Param("id") Long id, @Param("state") String state);


    /**
     * 공유 gateway 가 새 설정으로 붙은 것을 봤을 때 반영 예정 시각을 지금으로 당긴다. {@code updated_at} 은 바꾸지 않는다. 바꾼 줄 수를 돌려준다.
     *
     * @param latest 이보다 늦은 예정은 그 연결 뒤에 보낸 설치의 것이라 두는 시각
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ConnectorBinding b set b.applyDueAt = :now"
        + " where b.id = :id and b.status = com.bifos.assistant.connector.connection.domain.type.BindingStatus.PENDING"
        + " and b.restartRequired = false and b.cyclePhase is null and b.applyDueAt > :now and b.applyDueAt <= :latest")
    int advanceApplyDue(@Param("id") Long id, @Param("now") Instant now, @Param("latest") Instant latest);


    /** 사건 감지를 켜거나 끈다. 끌 때는 상태도 비운다. {@code updated_at} 은 바꾸지 않는다. 바꾼 줄 수를 돌려준다. */
    @Modifying
    @Query("update ConnectorBinding b set b.eventWatchEnabled = :enabled, b.eventWatchState = :state where b.id = :id")
    int switchEventWatch(@Param("id") Long id, @Param("enabled") boolean enabled, @Param("state") String state);


    /** 지운 에이전트를 정리할 때 그 에이전트의 바인딩을 모두 지운다. 에이전트를 지울 때 이미 떼서 보통 없다. 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ConnectorBinding b where b.agent.id = :agentId")
    int deleteAllOfAgent(@Param("agentId") Long agentId);


    /** 사용자 정리 때 그 연결의 바인딩마다 뗄 값을 읽는다. 연결의 칸 값은 읽지 않는다. JPQL 생성자 식이라 문자열로 둔다. */
    @Query("select new com.bifos.assistant.connector.connection.domain.DetachTarget("
        + "b.id, b.agent.hermesProfile, b.connection.connectorId, b.agent.id, b.agent.ownerUserId)"
        + " from ConnectorBinding b where b.connection.id = :connectionId order by b.id")
    List<DetachTarget> findDetachTargets(@Param("connectionId") Long connectionId);


    /** 사용자 정리 때 profile 에서 뗀 바인딩 행 하나를 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ConnectorBinding b where b.id = :id")
    int deleteDetached(@Param("id") Long id);
}
