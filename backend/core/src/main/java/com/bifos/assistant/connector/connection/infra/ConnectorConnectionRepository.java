package com.bifos.assistant.connector.connection.infra;

import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.BriefingBinding;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConnectorConnectionRepository extends JpaRepository<ConnectorConnection, Long> {

    Optional<ConnectorConnection> findByUserIdAndConnectorId(Long userId, String connectorId);


    List<ConnectorConnection> findByUserId(Long userId);


    List<ConnectorConnection> findByUserIdIn(List<Long> userIds);


    List<ConnectorConnection> findByUserIdAndStatus(Long userId, ConnectionStatus status);


    /** 두 상태의 연결과 붙은 에이전트 번호다. {@code status} 의 연결은 {@code bindingStatus} 인 바인딩만, {@code anyBinding} 의 연결은 모든 바인딩을 본다. */
    @Query("select new com.bifos.assistant.connector.connection.domain.BriefingBinding(c, b.agent.id)"
        + " from ConnectorConnection c left join ConnectorBinding b on b.connection = c"
        + " and (b.status = :bindingStatus or c.status = :anyBinding)"
        + " where c.userId = :userId and (c.status = :status or c.status = :anyBinding) order by c.id, b.id")
    List<BriefingBinding> findBriefingBindings(@Param("userId") long userId, @Param("status") ConnectionStatus status,
        @Param("bindingStatus") BindingStatus bindingStatus, @Param("anyBinding") ConnectionStatus anyBinding);


    @Modifying
    @Query("update ConnectorConnection c set c.briefingEnabled = :enabled where c.userId = :userId and c.connectorId = :connectorId")
    int updateBriefingEnabled(@Param("userId") Long userId, @Param("connectorId") String connectorId, @Param("enabled") boolean enabled);


    /** 그 상태의 연결이다. 단추 연결의 예약 갱신이 쓸 수 있는 연결을 훑을 때 쓴다. */
    List<ConnectorConnection> findByStatus(ConnectionStatus status);


    /** 사용자 정리 때 그 사용자의 연결 번호를 읽는다. 칸 값을 풀지 않으려고 엔티티를 읽지 않는다. */
    @Query("select c.id from ConnectorConnection c where c.userId = :userId order by c.id")
    List<Long> findIdsByUserId(@Param("userId") Long userId);


    /** 사용자 정리 때 바인딩을 모두 지운 연결 행 하나를 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ConnectorConnection c where c.id = :id")
    int deletePurged(@Param("id") Long id);


    /** 암호문 칸 둘이다. 엔티티를 읽지 않고 지금 값을 본다. 연결이 없으면 빈 값이다. */
    @Query("select c.secretsSealed as sealed, c.secretsKeyId as keyId from ConnectorConnection c where c.id = :id")
    Optional<SealedSecrets> readSecrets(@Param("id") Long id);


    /** 암호문을 쓴다. 부르는 쪽이 주인 행을 잠갔다. 엔티티 저장과 섞이지 않게 앞의 변경을 먼저 내보낸다. */
    @Modifying(flushAutomatically = true)
    @Query("update ConnectorConnection c set c.secretsSealed = :sealed, c.secretsKeyId = :keyId where c.id = :id")
    int writeSecrets(@Param("id") Long id, @Param("sealed") String sealed, @Param("keyId") Long keyId);


    /** 늦게 확인된 옛 결제나 해제했던 연결의 참조가 최신 값을 덮지 않게 한다. */
    @Modifying(flushAutomatically = true)
    @Query("""
        update ConnectorConnection c
        set c.lastPurchaseCard = :sealed, c.lastPurchaseCardKeyId = :keyId, c.lastPurchaseApprovedAt = :approvedAt
        where c.id = :id and c.userId = :owner and c.updatedAt = :revision
          and (c.lastPurchaseApprovedAt is null or c.lastPurchaseApprovedAt < :approvedAt)
        """)
    int writeLastPurchaseCard(@Param("id") Long id, @Param("owner") Long owner, @Param("revision") Instant revision,
        @Param("approvedAt") Instant approvedAt, @Param("sealed") String sealed, @Param("keyId") Long keyId);


    /**
     * 다른 계정의 값을 저장했다. 앞 계정의 마지막 사용 시각을 비우고 새 계정이 시작한 개정을 적는다. 부르는 쪽이 주인 행을 잠갔다.
     */
    @Modifying(flushAutomatically = true)
    @Query("update ConnectorConnection c set c.lastUsedAt = null, c.accountSince = :since where c.id = :id")
    int startAccount(@Param("id") Long id, @Param("since") Instant since);


    /**
     * 마지막 사용 시각만 쓴다. 앞 시각이 {@code before} 이전이거나 비어 있을 때만 바꿔 잦은 호출이 쓰기로 이어지지 않는다. 해제한 연결에는 쓰지 않는다.
     * 지금 계정이 {@code asOf} 뒤에 시작했으면 앞 계정의 늦은 성공이라 쓰지 않는다. {@code asOf} 를 모르면 계정의 시작을 모르는 연결에만 쓴다.
     * {@code updated_at} 은 바꾸지 않는다. 바꾼 줄 수를 돌려준다. 문자열 안의 전체 이름은 Checkstyle 의 {@code fullyQualifiedName} 대상이 아니다.
     */
    @Modifying
    @Query("update ConnectorConnection c set c.lastUsedAt = :usedAt"
        + " where c.id = :id and c.status <> com.bifos.assistant.connector.connection.domain.type.ConnectionStatus.DISCONNECTED"
        + " and (c.lastUsedAt is null or c.lastUsedAt <= :before)"
        + " and (c.accountSince is null or c.accountSince <= :asOf)")
    int recordUse(@Param("id") Long id, @Param("usedAt") Instant usedAt, @Param("before") Instant before, @Param("asOf") Instant asOf);


    /** 저장된 마지막 도구 목록의 글이다. 먼저 읽은 엔티티가 아니라 DB 의 값을 준다. */
    @Query("select c.relayTools from ConnectorConnection c where c.id = :id")
    Optional<String> findRelayTools(@Param("id") Long id);


    /** 마지막 도구 목록을 쓴다. 겹친 저장을 맞추는 {@code RelayToolStore} 만 부른다. 부르는 쪽이 주인 행을 잠갔다. */
    @Modifying(flushAutomatically = true)
    @Query("update ConnectorConnection c set c.relayTools = :tools where c.id = :id")
    int writeRelayTools(@Param("id") Long id, @Param("tools") String tools);


    /** 해제할 때 연결 값과 마지막 결제 카드의 암호문, 마지막 사용 시각, 마지막 도구 목록을 함께 비운다. */
    @Modifying(flushAutomatically = true)
    @Query("""
        update ConnectorConnection c
        set c.secretsSealed = null, c.secretsKeyId = null, c.lastPurchaseCard = null, c.lastPurchaseCardKeyId = null,
            c.lastPurchaseApprovedAt = null, c.lastUsedAt = null, c.relayTools = null
        where c.id = :id
        """)
    int clearSecrets(@Param("id") Long id);
}
