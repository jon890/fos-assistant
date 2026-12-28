package com.bifos.assistant.connector.offer.infra;

import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.domain.type.OfferStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductOfferRepository extends JpaRepository<ProductOffer, Long> {

    boolean existsByUserIdAndSealedCheckoutDraftIsNotNull(Long userId);


    List<ProductOffer> findByUserIdAndSealedCheckoutDraftIsNotNullOrderByIdDesc(Long userId);


    /** 결제 차례 판정에는 승인이 이미 연결됐거나 취소된 카드의 주문서를 읽지 않는다. */
    @Query("select o from ProductOffer o where o.userId = :userId and o.status = :status and o.actionId is null and o.sealedCheckoutDraft is not null")
    List<ProductOffer> findWaitingDrafts(@Param("userId") Long userId, @Param("status") OfferStatus status);


    /** 그 상태의 구매 선택 카드다. 인증이 만료돼 다시 준비하는 카드는 승인 줄이 붙은 채 사람을 기다리므로 {@link #findWaitingDrafts} 와 달리 함께 읽는다. */
    @Query("select o from ProductOffer o where o.userId = :userId and o.status = :status and o.lastChoice = true and o.sealedCheckoutDraft is not null")
    List<ProductOffer> findLastChoices(@Param("userId") Long userId, @Param("status") OfferStatus status);


    /** 그 시각 뒤에 띄운 그 상태의 수명 안 카드가 있는가. 브라우저 자동 중지가 사람을 기다리는지 볼 때 쓴다. */
    boolean existsByUserIdAndStatusAndExpiresAtAfterAndCreatedAtGreaterThanEqual(Long userId, OfferStatus status, Instant now, Instant since);


    Optional<ProductOffer> findByDedupeKey(String dedupeKey);


    Optional<ProductOffer> findByPublicIdAndUserId(UUID publicId, Long userId);


    /**
     * 잠그기 전에 대화 번호만 읽는다. 카드 엔티티를 먼저 올리면 이어지는 잠금 읽기가 잠금 전 상태를 그대로 쓴다.
     */
    @Query("select o.conversationId from ProductOffer o where o.publicId = :publicId and o.userId = :userId")
    Optional<Long> findConversationIdByPublicIdAndUserId(@Param("publicId") UUID publicId, @Param("userId") Long userId);


    /** 그 대화의 그 상태이고 승인 줄이 없는 수명 안의 카드를 최근 것부터 읽는다. */
    List<ProductOffer> findByUserIdAndConversationIdAndStatusAndActionIdIsNullAndExpiresAtAfterOrderByIdDesc(
        Long userId, Long conversationId, OfferStatus status, Instant now);


    /** 그 시각 뒤에 만든 그 상태의 카드다. 구매 일 판정이 고른 카드를 일로 찾는다. */
    List<ProductOffer> findByStatusAndCreatedAtGreaterThanEqualOrderByIdAsc(OfferStatus status, Instant from);


    /** 그 승인 줄들을 낳은 카드다. 카드에서 열린 승인 줄을 카드 없는 일과 구분한다. */
    List<ProductOffer> findByActionIdIn(Collection<Long> actionIds);


    /**
     * 그 하위 작업의 실행(하위 작업 자신과 그 안에서 맡긴 실행)이 띄운 카드를 만든 차례로 읽는다. 하위 작업의 기다림과 정리가 쓴다
     * (docs/features/connectors/purchase-flow/design.md 의 「PR6 카드 한 장(서버)」). 실행의 하위 작업 인덱스에서 시작하는 join 이다.
     */
    @Query("""
            select o from AgentExecution e, ProductOffer o
            where e.subtaskId = :subtaskId and o.originExecutionId = e.id
            order by o.id
            """)
    List<ProductOffer> findOfSubtask(@Param("subtaskId") Long subtaskId);


    /** 그 하위 작업의 가장 새 카드를 잠그기 전에 공개 번호만 읽는다. 카드 엔티티를 먼저 올리면 이어지는 잠금 읽기가 잠금 전 상태를 그대로 쓴다. */
    @Query("""
            select o.publicId from ProductOffer o
            where o.id = (select max(p.id) from AgentExecution e, ProductOffer p where e.subtaskId = :subtaskId and p.originExecutionId = e.id)
            """)
    Optional<UUID> findNewestPublicIdOfSubtask(@Param("subtaskId") Long subtaskId);


    /** 그 하위 작업들이 띄운 카드와 그 하위 작업 번호를 만든 차례로 읽는다. 일 카드 응답이 줄마다 카드를 모은다. */
    @Query("""
            select o as offer, e.subtaskId as subtaskId
            from AgentExecution e, ProductOffer o
            where e.subtaskId in :subtaskIds and o.originExecutionId = e.id
            order by o.id
            """)
    List<SubtaskOfferRow> findOfSubtasks(@Param("subtaskIds") Collection<Long> subtaskIds);


    /** 카드 사건을 받은 쪽이 그 카드의 주인과 카드를 띄운 실행만 읽는다. 엔티티를 올리지 않는다. */
    @Query("select o.userId as userId, o.originExecutionId as originExecutionId from ProductOffer o where o.publicId = :publicId")
    Optional<OfferOriginRow> findOwnerAndOriginByPublicId(@Param("publicId") UUID publicId);


    /** 그 대화의 카드를 만든 차례로 읽는다. */
    List<ProductOffer> findByConversationIdAndUserIdOrderByIdAsc(Long conversationId, Long userId);


    /** 그 대화에서 그 시각 뒤에 만든 구매 선택 카드를 최근 것부터 읽는다. 새로 맡긴 일의 카드가 앞서 고른 회차를 찾는다. */
    List<ProductOffer> findByConversationIdAndUserIdAndLastChoiceTrueAndCreatedAtGreaterThanEqualOrderByIdDesc(Long conversationId, Long userId, Instant since);


    /**
     * 그 대화의 열린 카드를 번호 순으로 잠근다. 새 카드를 넣기 전에 앞 카드를 접을 때 쓴다. 대화 줄을 잠근 뒤에 부른다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select o from ProductOffer o
             where o.conversationId = :conversationId
               and o.userId = :userId
               and o.status = :status
             order by o.id
            """)
    List<ProductOffer> lockOpenOfConversation(
        @Param("conversationId") Long conversationId, @Param("userId") Long userId, @Param("status") OfferStatus status);


    /** 카드 상태를 바꾸기 전에 잠그고 읽는다. 같은 카드의 고르기와 취소가 차례로 처리된다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from ProductOffer o where o.publicId = :publicId and o.userId = :userId")
    Optional<ProductOffer> findByPublicIdAndUserIdForUpdate(@Param("publicId") UUID publicId, @Param("userId") Long userId);


    /** 사용자 정리가 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ProductOffer o where o.userId = :userId")
    int deleteAllOfUser(@Param("userId") Long userId);


    /** 대화 정리가 지운다. 카드 원문에 지난 구매가가 있어 감사 기록으로 남기지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ProductOffer o where o.conversationId = :conversationId")
    int deleteAllOfConversation(@Param("conversationId") Long conversationId);
}
