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


    Optional<ProductOffer> findByDedupeKey(String dedupeKey);


    Optional<ProductOffer> findByPublicIdAndUserId(UUID publicId, Long userId);


    /**
     * 잠그기 전에 대화 번호만 읽는다. 카드 엔티티를 먼저 올리면 이어지는 잠금 읽기가 잠금 전 상태를 그대로 쓴다.
     */
    @Query("select o.conversationId from ProductOffer o where o.publicId = :publicId and o.userId = :userId")
    Optional<Long> findConversationIdByPublicIdAndUserId(@Param("publicId") UUID publicId, @Param("userId") Long userId);


    Optional<ProductOffer> findFirstByUserIdAndConversationIdAndStatusAndActionIdIsNullAndExpiresAtAfterOrderByIdDesc(
        Long userId, Long conversationId, OfferStatus status, Instant now);


    /** 그 시각 뒤에 만든 그 상태의 카드다. 구매 일 판정이 고른 카드를 일로 찾는다. */
    List<ProductOffer> findByStatusAndCreatedAtGreaterThanEqualOrderByIdAsc(OfferStatus status, Instant from);


    /** 그 승인 줄들을 낳은 카드다. 카드에서 열린 승인 줄을 카드 없는 일과 구분한다. */
    List<ProductOffer> findByActionIdIn(Collection<Long> actionIds);


    /** 그 대화의 카드를 만든 차례로 읽는다. */
    List<ProductOffer> findByConversationIdAndUserIdOrderByIdAsc(Long conversationId, Long userId);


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
