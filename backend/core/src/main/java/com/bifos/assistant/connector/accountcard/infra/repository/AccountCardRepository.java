package com.bifos.assistant.connector.accountcard.infra.repository;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 저장한 계좌 카드의 줄이다. 승인 상태를 만들지 않고 세 시각으로 나눈다. {@code expiresAt} 까지 답을 받고, {@code decidedAt} 이 있으면 답을 잡은 카드,
 * {@code executedAt} 이 있으면 끝난 카드다. {@code expiresAt} 이 {@link #HIDDEN} 이면 아직 보이지 않는 카드다. 바꾸기는 모두 조건부 갱신이라 한 카드의 답은 하나만 이긴다.
 */
public interface AccountCardRepository extends Repository<ConnectorAction, Long> {

    /** 숨긴 카드의 만료 시각이다. 칸을 비우지 않아야 {@code (status, expires_at)} 색인이 숨긴 줄만 읽는다. 보일 때 진짜 시각으로 바꾼다. */
    Instant HIDDEN = Instant.parse("9000-01-01T00:00:00Z");


    /** 보이는 카드다. 최근 것부터 준다. 저장한 줄은 만료 시각이 없다. */
    @Query("""
        select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null
        and a.userId = :userId and a.conversationId = :conversationId and a.storedResultText is not null
        and (a.expiresAt is null or a.expiresAt < :hidden) order by a.id desc
        """)
    List<ConnectorAction> shown(@Param("userId") Long userId, @Param("conversationId") Long conversationId, @Param("hidden") Instant hidden, Pageable limit);


    @Query("""
        select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null
        and a.publicId = :cardId and a.userId = :userId and a.conversationId = :conversationId
        and (a.expiresAt is null or a.expiresAt < :hidden)
        """)
    Optional<ConnectorAction> one(@Param("cardId") UUID cardId, @Param("userId") Long userId, @Param("conversationId") Long conversationId,
        @Param("hidden") Instant hidden);


    /** 그 사용자의 답을 기다리는 카드다. 숨긴 카드도 든다. */
    @Query("select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null and a.userId = :userId and a.decidedAt is null order by a.id")
    List<ConnectorAction> waiting(@Param("userId") Long userId);


    /** 번호를 갖고 끝나지 않은 그 사용자의 카드다. 숨긴 카드와 답을 처리하는 카드도 든다. */
    @Query("""
        select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null
        and a.userId = :userId and a.executedAt is null and a.storedArgsJson is not null order by a.id
        """)
    List<ConnectorAction> keepingNumber(@Param("userId") Long userId);


    /** 숨긴 카드다. {@link #HIDDEN} 을 준다. */
    @Query("""
        select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null
        and a.decidedAt is null and a.expiresAt = :hidden order by a.id
        """)
    List<ConnectorAction> hidden(@Param("hidden") Instant hidden);


    /** 그 대화의 숨긴 카드다. {@link #HIDDEN} 을 준다. */
    @Query("""
        select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null
        and a.conversationId = :conversationId and a.decidedAt is null and a.expiresAt = :hidden order by a.id
        """)
    List<ConnectorAction> hiddenIn(@Param("conversationId") Long conversationId, @Param("hidden") Instant hidden);


    /** 숨긴 카드를 보인다. 그사이 없앴으면 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.expiresAt = :until, a.storedResultText = :face, a.resultKeyId = :keyId
        where a.id = :id and a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null
        and a.decidedAt is null and a.expiresAt = :hidden
        """)
    int reveal(@Param("id") Long id, @Param("hidden") Instant hidden, @Param("until") Instant until, @Param("face") String face, @Param("keyId") Long keyId);


    /** 답 없이 시간이 지난 카드다. */
    @Query("""
        select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null
        and a.decidedAt is null and a.expiresAt <= :now order by a.id
        """)
    List<ConnectorAction> expired(@Param("now") Instant now, Pageable limit);


    /** 답을 잡고 끝내지 못한 카드다. 답을 받는 카드에는 늘 만료 시각이 있어 그것으로 읽는 줄을 좁힌다. */
    @Query("select a from ConnectorAction a where a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null and a.expiresAt is not null and a.decidedAt < :before and a.executedAt is null order by a.id")
    List<ConnectorAction> stuck(@Param("before") Instant before, Pageable limit);


    /** 사람의 답 하나를 잡는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.decidedAt = :now where a.id = :id and a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null
        and a.userId = :userId and a.conversationId = :conversationId and a.decidedAt is null and a.expiresAt > :now
        """)
    int claim(@Param("id") Long id, @Param("userId") Long userId, @Param("conversationId") Long conversationId, @Param("now") Instant now);


    /** 서버가 카드를 끝내려고 잡는다. 시간이 지난 카드도 잡는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ConnectorAction a set a.decidedAt = :now where a.id = :id and a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null and a.decidedAt is null")
    int take(@Param("id") Long id, @Param("now") Instant now);


    /** 하지 못한 답을 풀어 다시 누를 수 있게 한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ConnectorAction a set a.decidedAt = null where a.id = :id and a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null and a.decidedAt is not null and a.executedAt is null")
    int release(@Param("id") Long id);


    /** 끝내면서 봉인한 번호를 지운다. 본문이 null 이면 목록에서도 없앤다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update ConnectorAction a set a.executedAt = :now, a.storedResultText = :face, a.resultKeyId = :keyId, a.storedArgsJson = null, a.argsKeyId = null
        where a.id = :id and a.connectorId = 'fos-assistant' and a.toolName = 'account_card' and a.status is null and a.bodyErasedAt is null and a.decidedAt is not null and a.executedAt is null
        """)
    int finish(@Param("id") Long id, @Param("now") Instant now, @Param("face") String face, @Param("keyId") Long keyId);
}
