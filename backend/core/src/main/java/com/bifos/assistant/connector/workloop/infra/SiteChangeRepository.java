package com.bifos.assistant.connector.workloop.infra;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface SiteChangeRepository extends Repository<ConnectorAction, Long> {
    @Query("""
        select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'site_change'
        and a.status is null and a.userId = :userId and a.conversationId = :conversationId and a.bodyErasedAt is null
        order by a.id
        """)
    List<ConnectorAction> cards(@Param("userId") Long userId, @Param("conversationId") Long conversationId);


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.decidedAt = :now, a.storedResultText = :result, a.resultKeyId = :keyId, a.loginDispatch = :dispatch
        where a.id = :id and a.userId = :userId and a.conversationId = :conversationId
        and a.connectorId = 'fos-assistant' and a.toolName = 'site_change' and a.status is null
        and a.decidedAt is null and a.expiresAt > :now and a.bodyErasedAt is null
        """)
    int answer(@Param("id") Long id, @Param("userId") Long userId, @Param("conversationId") Long conversationId,
        @Param("now") Instant now, @Param("result") String result, @Param("keyId") Long keyId, @Param("dispatch") String dispatch);


    @Query("""
        select a from ConnectorAction a where a.loginDispatch = :state and a.id > :afterId
        and a.connectorId = 'fos-assistant' and a.toolName = 'site_change' and a.status is null
        and a.decidedAt is not null and a.bodyErasedAt is null order by a.id
        """)
    List<ConnectorAction> dispatches(@Param("state") String state, @Param("afterId") Long afterId, Pageable pageable);


    @Modifying(clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.loginDispatch = :next where a.id = :id and a.userId = :userId
        and a.loginDispatch = :expected and a.connectorId = 'fos-assistant' and a.toolName = 'site_change'
        and a.status is null and a.decidedAt is not null and a.bodyErasedAt is null
        """)
    int transition(@Param("id") Long id, @Param("userId") Long userId, @Param("expected") String expected, @Param("next") String next);
}
