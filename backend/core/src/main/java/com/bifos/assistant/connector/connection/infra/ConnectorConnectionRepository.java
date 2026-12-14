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

    List<ConnectorConnection> findByConnectorId(String connectorId);


    Optional<ConnectorConnection> findByUserIdAndConnectorId(Long userId, String connectorId);


    List<ConnectorConnection> findByUserId(Long userId);


    List<ConnectorConnection> findByUserIdIn(List<Long> userIds);


    List<ConnectorConnection> findByUserIdAndStatus(Long userId, ConnectionStatus status);


    @Query("select new com.bifos.assistant.connector.connection.domain.BriefingBinding(c, b.agent.id)"
        + " from ConnectorConnection c left join ConnectorBinding b on b.connection = c and b.status = :bindingStatus"
        + " where c.userId = :userId and c.status = :status order by c.id, b.id")
    List<BriefingBinding> findBriefingBindings(@Param("userId") long userId, @Param("status") ConnectionStatus status,
        @Param("bindingStatus") BindingStatus bindingStatus);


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


    /**
     * 연결 값 옮기기의 후보다. 해제하지 않았고, Hermes 쪽에 값이 남았을 수 있거나 암호문이 없는 연결이다. 카탈로그에 있는지는 부르는 쪽이
     * 고른다(docs/features/platform/user-secret-store/design.md 의 「배포 때 옮기기」).
     */
    @Query("select c.id from ConnectorConnection c where c.status <> :disconnected"
        + " and (c.vaultStored = true or c.secretsSealed is null) order by c.id")
    List<Long> findMigrationCandidates(@Param("disconnected") ConnectionStatus disconnected);


    /**
     * 원격 옮기기를 다시 여는 후보다. 해제하지 않았고 마지막 목록({@code relay_tools})이 빈 연결이다. 로컬 연결도 담기므로 부르는 쪽이 카탈로그로
     * 칸 있는 원격 플러그인만 고른다(docs/features/platform/user-secret-store/design.md 의 「배포 때 옮기기」).
     */
    @Query("select c.id from ConnectorConnection c where c.status <> :disconnected and c.relayTools is null order by c.id")
    List<Long> findRelayCandidates(@Param("disconnected") ConnectionStatus disconnected);


    /** 암호문 칸 둘이다. 엔티티를 읽지 않고 지금 값을 본다. 연결이 없으면 빈 값이다. */
    @Query(value = "select secrets_sealed as sealed, secrets_key_id as keyId from connector_connection where id = :id", nativeQuery = true)
    Optional<SealedSecrets> readSecrets(@Param("id") Long id);


    /** 암호문을 쓴다. 부르는 쪽이 주인 행을 잠갔다. 엔티티 저장과 섞이지 않게 앞의 변경을 먼저 내보낸다. */
    @Modifying(flushAutomatically = true)
    @Query(value = "update connector_connection set secrets_sealed = :sealed, secrets_key_id = :keyId where id = :id", nativeQuery = true)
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


    /** 해제할 때 연결 값과 마지막 결제 카드의 암호문을 함께 비운다. */
    @Modifying(flushAutomatically = true)
    @Query(value = "update connector_connection set secrets_sealed = null, secrets_key_id = null, last_purchase_card = null, last_purchase_card_key_id = null, last_purchase_approved_at = null where id = :id", nativeQuery = true)
    int clearSecrets(@Param("id") Long id);
}
