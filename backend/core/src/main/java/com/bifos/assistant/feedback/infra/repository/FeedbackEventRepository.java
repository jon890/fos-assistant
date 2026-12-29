package com.bifos.assistant.feedback.infra.repository;

import com.bifos.assistant.feedback.domain.entity.FeedbackEvent;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FeedbackEventRepository extends JpaRepository<FeedbackEvent, Long> {

    /** 그 사용자가 그때 뒤로 남긴 사건을 일어난 순서로 낸다. */
    List<FeedbackEvent> findByUserIdAndOccurredAtGreaterThanEqualOrderByOccurredAtAscIdAsc(Long userId, Instant since);


    /** 그 사용자의 그 제안들에 남은 사건이다. */
    List<FeedbackEvent> findByUserIdAndSubjectKeyInOrderByOccurredAtAscIdAsc(
        Long userId, Collection<String> subjectKeys);


    /**
     * 그 대화에 묶인 사건의 제안 열쇠다. 대화를 지울 때 그 제안의 사건을 함께 지우려고 읽는다.
     *
     * <p>「참고한 기억」 단추 사건은 그 대화의 답에 대한 반응이지 기억을 제안한 흐름이 아니다. 그 사건은 대화와 함께 지우되, 그 기억의 다른
     * 대화 사건까지 지우지 않게 열쇠를 넓히는 데서 뺀다.
     */
    @Query("select distinct e.subjectKey from FeedbackEvent e where e.userId = :userId and e.conversationId = :conversationId"
        + " and e.eventType not in (com.bifos.assistant.feedback.domain.type.FeedbackEventType.MARKED_IRRELEVANT,"
        + " com.bifos.assistant.feedback.domain.type.FeedbackEventType.MARKED_WRONG,"
        + " com.bifos.assistant.feedback.domain.type.FeedbackEventType.MAINTENANCE_PROPOSED,"
        + " com.bifos.assistant.feedback.domain.type.FeedbackEventType.MAINTENANCE_CONFIRMED,"
        + " com.bifos.assistant.feedback.domain.type.FeedbackEventType.MAINTENANCE_DENIED,"
        + " com.bifos.assistant.feedback.domain.type.FeedbackEventType.MAINTENANCE_APPLIED)")
    List<String> findSubjectKeysOfConversation(
        @Param("userId") Long userId, @Param("conversationId") Long conversationId);


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FeedbackEvent e where e.userId = :userId and e.conversationId = :conversationId")
    int deleteOfConversation(@Param("userId") Long userId, @Param("conversationId") Long conversationId);


    /**
     * 대화를 지울 때 그 대화의 제안과 같은 열쇠의 다른 사건을 지우되 정비 사건은 남긴다. 정비 사건은 대화에 묶이지 않은 규칙의 기록이라,
     * 지우면 확인한 후보가 같은 revision 으로 다시 열리고 정밀도 표본이 사라진다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FeedbackEvent e where e.userId = :userId and e.subjectKey in :subjectKeys"
        + " and e.eventType not in (com.bifos.assistant.feedback.domain.type.FeedbackEventType.MAINTENANCE_PROPOSED,"
        + " com.bifos.assistant.feedback.domain.type.FeedbackEventType.MAINTENANCE_CONFIRMED,"
        + " com.bifos.assistant.feedback.domain.type.FeedbackEventType.MAINTENANCE_DENIED,"
        + " com.bifos.assistant.feedback.domain.type.FeedbackEventType.MAINTENANCE_APPLIED)")
    int deleteOfSubjectsKeepingMaintenance(
        @Param("userId") Long userId, @Param("subjectKeys") Collection<String> subjectKeys);


    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FeedbackEvent e where e.userId = :userId and e.subjectKey in :subjectKeys")
    int deleteOfSubjects(@Param("userId") Long userId, @Param("subjectKeys") Collection<String> subjectKeys);


    /** {@link #deleteOfSubjects} 와 같되 {@code keepIds} 의 줄은 남긴다. 보관 기간이 지나도 지우지 않을 제어 사건을 가리는 데 쓴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from FeedbackEvent e where e.userId = :userId and e.subjectKey in :subjectKeys and e.id not in :keepIds")
    int deleteOfSubjectsExcept(
        @Param("userId") Long userId,
        @Param("subjectKeys") Collection<String> subjectKeys,
        @Param("keepIds") Collection<Long> keepIds);


    /** 그 사용자의 그 카드에서 그 종류의 항목마다 마지막 제어 사건이다(숨김, 미루기, 복원). 번호가 가장 큰 사건이 가장 나중에 넣은 사건이다. */
    @Query("select e from FeedbackEvent e where e.id in (select max(x.id) from FeedbackEvent x"
        + " where x.userId = :userId and x.cardKey = :cardKey and x.subjectType = :subjectType and x.eventType in :types"
        + " group by x.subjectKey)")
    List<FeedbackEvent> findCurrentControlsOfCard(
        @Param("userId") Long userId,
        @Param("cardKey") String cardKey,
        @Param("subjectType") FeedbackSubjectType subjectType,
        @Param("types") Collection<FeedbackEventType> types);


    /** 그 사용자가 그때 뒤로 남긴 그 종류와 그 사건의 줄이다. */
    List<FeedbackEvent> findByUserIdAndSubjectTypeAndEventTypeAndOccurredAtGreaterThanEqual(
        Long userId, FeedbackSubjectType subjectType, FeedbackEventType eventType, Instant since);


    /** 그 사용자의 그 제안 열쇠들 가운데 카드마다 항목마다 마지막 제어 사건의 번호다. 보관 기간 정리가 남길 줄을 가리려고 읽는다. */
    @Query("select max(e.id) from FeedbackEvent e where e.userId = :userId and e.subjectKey in :subjectKeys"
        + " and e.cardKey is not null and e.eventType in :types group by e.cardKey, e.subjectKey")
    List<Long> findCurrentControlIds(
        @Param("userId") Long userId,
        @Param("subjectKeys") Collection<String> subjectKeys,
        @Param("types") Collection<FeedbackEventType> types);


    Optional<FeedbackEvent> findFirstByUserIdAndSubjectTypeAndSubjectKeyEndingWithOrderByIdDesc(
        Long userId, FeedbackSubjectType subjectType, String suffix);


    boolean existsByUserIdAndEventKey(Long userId, String eventKey);


    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<FeedbackEvent> findLockedByUserIdAndEventKey(Long userId, String eventKey);


    Optional<FeedbackEvent> findByUserIdAndEventKey(Long userId, String eventKey);


    /** 그 사용자의 그 대화에 묶인 그 종류의 사건을 넣은 순서로 낸다. */
    List<FeedbackEvent> findByUserIdAndConversationIdAndSubjectTypeOrderByIdAsc(
        Long userId, Long conversationId, FeedbackSubjectType subjectType);


    /** 그 사용자의 그 종류 사건을 일어난 순서로 낸다. */
    List<FeedbackEvent> findByUserIdAndEventTypeOrderByOccurredAtAscIdAsc(Long userId, FeedbackEventType eventType);


    /** 그 사용자의 그때 뒤 그 종류 사건 수다. 그날 정비 작업이 보관한 수를 하루 정리 알림이 센다. */
    long countByUserIdAndEventTypeAndOccurredAtGreaterThanEqual(Long userId, FeedbackEventType eventType, Instant since);


    /** 그 종류 사건이 있는 열쇠와 사건 수다. 정비 규칙이 부정 신호가 쌓인 항목을 찾으려고 읽는다. */
    @Query("select e.subjectKey, count(e) from FeedbackEvent e where e.eventType in :eventTypes group by e.subjectKey")
    List<Object[]> countSubjectKeysOfTypes(@Param("eventTypes") Collection<FeedbackEventType> eventTypes);


    /**
     * 마지막 사건이 그때보다 앞선 제안의 사용자와 열쇠다. 보관 기간 정리가 제안 단위로 지우려고 읽는다. 할 일 끝내기 확인 카드
     * ({@code FOLLOW_UP_CONFIRM})는 대화에 계속 남아야 해서 고르지 않는다. 그 사건은 대화나 사용자를 지울 때 지운다.
     */
    @Query("select e.userId, e.subjectKey from FeedbackEvent e"
        + " where e.subjectType <> com.bifos.assistant.feedback.domain.type.FeedbackSubjectType.FOLLOW_UP_CONFIRM"
        + " group by e.userId, e.subjectKey having max(e.occurredAt) < :before")
    List<Object[]> findSubjectsLastOccurredBefore(@Param("before") Instant before);
}
