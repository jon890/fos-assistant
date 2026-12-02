package com.bifos.assistant.connector.connection.infra;

import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.BriefingBinding;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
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
}
