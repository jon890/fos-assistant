package com.bifos.assistant.followup.infra.repository;

import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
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

public interface FollowUpRepository extends JpaRepository<FollowUp, Long> {

    /** 주인의 할 일이다. 남의 줄과 없는 줄을 같은 빈 값으로 숨긴다. */
    Optional<FollowUp> findByPublicIdAndUserId(UUID publicId, Long userId);


    /** 그 사용자의 줄 가운데 그 공개 식별자들이다. 확인 카드가 가리키는 할 일을 한 번에 읽는다. */
    List<FollowUp> findByUserIdAndPublicIdIn(Long userId, Collection<UUID> publicIds);


    /**
     * 주인의 할 일을 상태나 칸을 바꾸기 전에 잠그고 읽는다. 남의 줄과 없는 줄을 같은 빈 값으로 숨긴다.
     *
     * <p>같은 줄의 전이와 고치기가 한 번에 하나씩 돈다. 뒤에 온 쪽은 앞선 쪽이 커밋한 상태를 읽고 판정하므로 앞선 쪽의 변경을 덮지 않는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from FollowUp f where f.publicId = :publicId and f.userId = :userId")
    Optional<FollowUp> findByPublicIdAndUserIdForUpdate(@Param("publicId") UUID publicId, @Param("userId") Long userId);


    /** 할 일을 번호로 잠그고 읽는다. 결제 할 일을 Control Plane 이 닫을 때 쓴다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from FollowUp f where f.id = :id")
    Optional<FollowUp> findByIdForUpdate(@Param("id") Long id);


    List<FollowUp> findByUserIdAndStatusInOrderByIdAsc(Long userId, Collection<FollowUpStatus> statuses);


    /** 그 상태의 줄 가운데 닫은 시각이 {@code [from, to)} 인 것이다. 색인 {@code idx_follow_up_user_status} 를 탄다. */
    List<FollowUp> findByUserIdAndStatusInAndClosedAtGreaterThanEqualAndClosedAtLessThan(Long userId, Collection<FollowUpStatus> statuses,
        Instant from, Instant to);


    /** 그 사용자의 가장 이른 할 일 생성 시각이다. 줄이 없으면 null 이다. 완료한 일이 더 거슬러 볼 기록이 있는지 본다. */
    @Query("select min(f.createdAt) from FollowUp f where f.userId = :userId")
    Instant findFirstCreatedAt(@Param("userId") Long userId);


    /** 같은 제목의 열린 줄이 있는가. 줄을 영속성 문맥에 올리지 않아, 뒤이어 잠가 읽으면 최신 값을 받는다. */
    boolean existsByUserIdAndTitleKeyAndOpenMarker(Long userId, String titleKey, Integer openMarker);


    /** 같은 제목의 열린 줄이다. {@code openMarker} 에 {@link FollowUp#OPEN_MARKER} 를 넘긴다. */
    Optional<FollowUp> findByUserIdAndTitleKeyAndOpenMarker(Long userId, String titleKey, Integer openMarker);


    /**
     * 같은 제목의 열린 줄을 쓰기 잠금으로 읽는다. 받아들이기 전에 부른다. 잠그지 않고 읽은 줄을 저장하면 그 사이 화면에서 커밋한
     * 기한 변경이나 거절을 옛 값으로 덮는다(rule-68).
     *
     * <p>{@link #existsByUserIdAndTitleKeyAndOpenMarker} 로 줄이 있는 것을 본 뒤에만 부른다. 없는 제목으로 부르면 MySQL 이 빈 자리를
     * 잠가 다른 사용자의 저장과 교착한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<FollowUp> findForUpdateByUserIdAndTitleKeyAndOpenMarker(Long userId, String titleKey, Integer openMarker);


    /** 그 대화에서 {@code closedAfter} 뒤에 그 상태로 끝난 같은 제목의 줄이 있는가. 거절한 제안을 다시 받지 않으려고 본다. */
    boolean existsByConversationIdAndTitleKeyAndStatusAndClosedAtAfter(
        Long conversationId, String titleKey, FollowUpStatus status, Instant closedAfter);


    /**
     * 그 대화의 실행이 낸 그 상태의 줄 수다. 살펴보기 제안은 기본 대화에 저장되지만 점검 자리의 실행이 냈으므로 세지 않는다. 점검 자리를 지운 뒤에도 가릴 수 있게 대화
     * 종류가 아니라 실행의 대화 번호로 본다. 만료돼 화면에서 빠진 제안도 세지 않는다.
     */
    @Query("""
            select count(f) from FollowUp f, AgentExecution e
             where f.conversationId = :conversationId and f.status = :status
               and e.id = f.proposedByExecutionId and e.conversationId = f.conversationId
               and (f.expiresAt is null or f.expiresAt > :now)
            """)
    long countProposedInConversation(
        @Param("conversationId") Long conversationId, @Param("status") FollowUpStatus status, @Param("now") Instant now);


    /** 점검 대화에서 제안 상한을 셀 때 최근 제안만 포함한다. */
    long countByConversationIdAndStatusAndCreatedAtGreaterThanEqual(
        Long conversationId, FollowUpStatus status, Instant createdAfter);


    /**
     * 그 실행이 바로 만들었거나 받아들였을 수 있는, 시작 글이 있는 줄이다. 끝난 줄도 낸다. 받아들인 줄에는 받아들인 실행이 따로 남지 않아 실행이 시작한 뒤 받아들인 줄을 모두
     * 낸다. 이 실행이 글을 붙였는지는 부르는 쪽이 글 안의 번호로 가린다.
     */
    @Query("""
            select f from FollowUp f, AgentExecution e
             where e.id = :executionId and f.userId = :userId and f.paymentActionId is null and f.detailJson is not null
               and (f.proposedByExecutionId = e.id or f.acceptedAt >= e.startedAt)
            """)
    List<FollowUp> findStartableTouchedBy(@Param("userId") Long userId, @Param("executionId") Long executionId);


    /** 그 실행이 제안했거나 바로 만든 줄의 수다. 끝난 줄도 센다. */
    long countByProposedByExecutionId(Long executionId);


    /** 그 실행들이 제안한 줄 가운데 그 상태인 것의 수다. 살펴보기 결과 메시지의 제안 줄이 센다. */
    long countByProposedByExecutionIdInAndStatus(Collection<Long> executionIds, FollowUpStatus status);


    /** 같은 실행의 같은 결과 항목으로 이미 만든 제안이다. 키는 서버가 계산한 SHA-256 16진수다. */
    Optional<FollowUp> findByUserIdAndDedupeKey(Long userId, String dedupeKey);


    /** 그 대화의 줄 가운데 제안일 수 있는 것이다. 중복 열쇠나 본문이 있다. 결제 할 일은 뺀다. 대화를 지울 때 제안의 줄과 본문을 지우려고 읽는다. */
    @Query("select f from FollowUp f where f.conversationId = :conversationId and f.paymentActionId is null"
        + " and (f.dedupeKey is not null or f.detailJson is not null)")
    List<FollowUp> findSuggestionCandidates(@Param("conversationId") Long conversationId);


    /**
     * 그 사용자의 줄 가운데 그 에이전트의 살펴보기 실행(점검 종류 대화의 실행)이 낸 것만 고르는 조건이다. 살펴보기 제안은 기본 대화에 저장해 대화
     * 번호로 가리지 못하므로 제안을 낸 실행으로 센다(docs/features/chat/history-removal/design.md 의 「살펴보기 제안의 자리(PR1)」).
     */
    String OF_CHECK_AGENT = """
             from FollowUp f, AgentExecution e, Conversation c
            where f.userId = :userId and e.id = f.proposedByExecutionId and e.agentId = :agentId
              and c.id = e.conversationId
              and c.purpose in :checkPurposes
            """;


    /** 그 사용자와 에이전트의 살펴보기가 {@code createdAfter} 뒤에 낸 그 상태의 줄 수. 살펴보기 제안의 상한을 센다. */
    @Query("select count(f)" + OF_CHECK_AGENT + " and f.status = :status and f.createdAt >= :createdAfter"
        + " and (f.expiresAt is null or f.expiresAt > :now)")
    long countOfCheckAgent(
        @Param("userId") Long userId,
        @Param("agentId") Long agentId,
        @Param("status") FollowUpStatus status,
        @Param("createdAfter") Instant createdAfter,
        @Param("now") Instant now,
        @Param("checkPurposes") Collection<ConversationPurpose> checkPurposes);


    default long countOfCheckAgent(Long userId, Long agentId, FollowUpStatus status, Instant createdAfter, Instant now) {
        return countOfCheckAgent(userId, agentId, status, createdAfter, now, ConversationPurpose.CHECKS);
    }


    /** 그 사용자와 에이전트의 살펴보기가 낸 같은 제목의 줄이 {@code closedAfter} 뒤에 그 상태로 끝났는가. 살펴보기 제안의 거절 쿨다운이다. */
    @Query("select case when count(f) > 0 then true else false end" + OF_CHECK_AGENT
        + " and f.titleKey = :titleKey and f.status = :status and f.closedAt > :closedAfter")
    boolean existsClosedOfCheckAgent(
        @Param("userId") Long userId,
        @Param("agentId") Long agentId,
        @Param("titleKey") String titleKey,
        @Param("status") FollowUpStatus status,
        @Param("closedAfter") Instant closedAfter,
        @Param("checkPurposes") Collection<ConversationPurpose> checkPurposes);


    default boolean existsClosedOfCheckAgent(
        Long userId, Long agentId, String titleKey, FollowUpStatus status, Instant closedAfter) {
        return existsClosedOfCheckAgent(userId, agentId, titleKey, status, closedAfter, ConversationPurpose.CHECKS);
    }


    /**
     * 그 사용자와 에이전트의 살펴보기가 {@code createdAfter} 뒤에 낸 줄을 최근 것부터 읽는다. 받아들이지 않은 채 만료한 줄({@code PROPOSED} 이고
     * 만료 시각이 {@code now} 이전)은 뺀다. 거절한 줄과 끝난 줄은 넣는다. 다음 살펴보기의 입력이 읽는다.
     */
    @Query("select f" + OF_CHECK_AGENT + """
               and f.createdAt > :createdAfter
               and (f.status <> :proposed or f.expiresAt is null or f.expiresAt > :now)
             order by f.id desc
            """)
    List<FollowUp> findRecentOfCheckAgent(
        @Param("userId") Long userId,
        @Param("agentId") Long agentId,
        @Param("createdAfter") Instant createdAfter,
        @Param("now") Instant now,
        @Param("proposed") FollowUpStatus proposed,
        @Param("checkPurposes") Collection<ConversationPurpose> checkPurposes,
        Pageable page);


    default List<FollowUp> findRecentOfCheckAgent(
        Long userId, Long agentId, Instant createdAfter, Instant now, FollowUpStatus proposed, Pageable page) {
        return findRecentOfCheckAgent(userId, agentId, createdAfter, now, proposed, ConversationPurpose.CHECKS, page);
    }


    /** 사용자 정리 때 그 사용자의 할 일을 모두 지운다(ADR-20261101 / user-purge). 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FollowUp f where f.userId = :userId")
    int deleteAllOfUser(@Param("userId") Long userId);


    /** 그 사용자의 한 대화에서 생긴 할 일을 지운다. 평가 문항이 만든 것을 지울 때 쓴다. 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FollowUp f where f.userId = :userId and f.conversationId = :conversationId")
    int deleteByUserIdAndConversationId(@Param("userId") Long userId, @Param("conversationId") Long conversationId);


    /** 그 사용자의 열린 할 일과 제안을 지운다. 끝난 줄은 남긴다. 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FollowUp f where f.userId = :userId and f.status in :statuses")
    int deleteByUserIdAndStatusIn(@Param("userId") Long userId, @Param("statuses") Collection<FollowUpStatus> statuses);
}
