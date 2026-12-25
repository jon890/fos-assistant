package com.bifos.assistant.notification.infra;

import com.bifos.assistant.notification.domain.Notification;
import com.bifos.assistant.notification.domain.type.NotificationKind;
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

public interface NotificationRepository extends JpaRepository<Notification, Long>, NotificationWrites<Notification> {

    /** 그 사용자의 알림 한 줄이다. 남의 줄은 없는 줄과 같다. */
    Optional<Notification> findByPublicIdAndUserId(UUID publicId, Long userId);


    /** 그 사용자의 알림을 최근 것부터 첫 쪽만큼 읽는다. 같은 시각이면 번호가 큰 쪽이 앞이다. 개수는 {@code pageable} 이 정한다. */
    @Query("""
            select n from Notification n
             where n.userId = :userId and n.deliverAfter is null
             order by n.createdAt desc, n.id desc
            """)
    List<Notification> findByUserIdOrderByCreatedAtDescIdDesc(@Param("userId") Long userId, Pageable pageable);


    /** {@code (createdAt, id)} 로 정한 자리 바로 다음 줄부터 읽는다. 정렬은 첫 쪽과 같다. */
    @Query("""
            select n from Notification n
             where n.userId = :userId and n.deliverAfter is null
               and (n.createdAt < :createdAt or (n.createdAt = :createdAt and n.id < :id))
             order by n.createdAt desc, n.id desc
            """)
    List<Notification> findPageAfter(
        @Param("userId") Long userId,
        @Param("createdAt") Instant createdAt,
        @Param("id") Long id,
        Pageable pageable);


    /** 미룬 알림도 센다. 사용자에게 보이는 수는 {@link #countByUserIdAndReadAtIsNullAndDeliverAfterIsNull} 이다. */
    long countByUserIdAndReadAtIsNull(Long userId);


    /** 미룬 알림은 세지 않는다. */
    long countByUserIdAndReadAtIsNullAndDeliverAfterIsNull(Long userId);


    /** 미룬 알림이 있는 사용자의 번호를 읽는다. */
    @Query("select distinct n.userId from Notification n where n.deliverAfter is not null order by n.userId")
    List<Long> findUserIdsWithDeferred();


    /** 그 사용자의 미룬 알림의 번호를 오래된 것부터 읽는다. */
    @Query("select n.id from Notification n where n.userId = :userId and n.deliverAfter is not null order by n.id")
    List<Long> findDeferredIds(@Param("userId") Long userId, Pageable pageable);


    /** 그 사용자에게 그 원인의 그 종류 알림이 읽었는지와 상관없이 이미 있는가. */
    boolean existsByUserIdAndKindAndSourcePublicId(Long userId, NotificationKind kind, UUID sourcePublicId);


    /** 그 사용자에게 그 원인의 그 종류 알림이 그 시각부터 만들어졌는가. 같은 원인이 여러 번 생길 때 지금 회차의 알림만 본다. */
    boolean existsByUserIdAndKindAndSourcePublicIdAndCreatedAtGreaterThanEqual(Long userId, NotificationKind kind, UUID sourcePublicId,
        Instant since);


    /** 그 사용자에게 그 원인의 그 종류 알림이 읽지 않은 채로 있는가. */
    boolean existsByUserIdAndKindAndSourcePublicIdAndReadAtIsNull(Long userId, NotificationKind kind, UUID sourcePublicId);


    /** 그 원인의 그 종류 알림 가운데 읽지 않은 줄이다. 받는 사람을 가리지 않는다. */
    List<Notification> findByKindAndSourcePublicIdAndReadAtIsNull(NotificationKind kind, UUID sourcePublicId);


    /**
     * 그 사용자의 읽지 않은 줄을 모두 읽음으로 바꾼다. 이미 읽은 줄의 시각은 그대로 둔다.
     *
     * @return 바꾼 줄 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Notification n set n.readAt = :now where n.userId = :userId and n.readAt is null and n.deliverAfter is null")
    int markAllRead(@Param("userId") Long userId, @Param("now") Instant now);


    /**
     * 그 사용자의 그 종류 읽지 않은 줄 가운데 그 원인이 만든 것을 읽음으로 바꾼다.
     *
     * @return 바꾼 줄 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Notification n set n.readAt = :now
             where n.userId = :userId and n.kind = :kind
               and n.sourcePublicId = :sourcePublicId and n.readAt is null
            """)
    int markReadBySource(
        @Param("userId") Long userId,
        @Param("kind") NotificationKind kind,
        @Param("sourcePublicId") UUID sourcePublicId,
        @Param("now") Instant now);


    /**
     * 그 사용자의 그 종류 읽은 줄 가운데 그 원인이 만든 것을 읽지 않음으로 되돌린다.
     *
     * @return 바꾼 줄 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Notification n set n.readAt = null
             where n.userId = :userId and n.kind = :kind
               and n.sourcePublicId = :sourcePublicId and n.readAt is not null
            """)
    int markUnreadBySource(@Param("userId") Long userId, @Param("kind") NotificationKind kind, @Param("sourcePublicId") UUID sourcePublicId);


    /**
     * {@code before} 보다 먼저 만든 줄을 읽었는지와 상관없이 지운다.
     *
     * @return 지운 줄 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Notification n where n.createdAt < :before")
    int deleteByCreatedAtBefore(@Param("before") Instant before);


    /** 그 사용자의 알림 가운데 그 루트 실행을 가리키는 줄이다. 미룬 줄도 든다. */
    List<Notification> findByUserIdAndTargetExecutionIdOrderByIdAsc(Long userId, Long targetExecutionId);


    /** 그 사용자의 알림 가운데 그 루트 실행들을 가리키는 줄을 지운다. 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Notification n where n.userId = :userId and n.targetExecutionId in :executionIds")
    int deleteByUserIdAndTargetExecutionIdIn(@Param("userId") Long userId, @Param("executionIds") Collection<Long> executionIds);


    /** 사용자 정리 때 그 사용자의 알림을 모두 지운다(ADR-20261101 / user-purge). 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Notification n where n.userId = :userId")
    int deleteAllOfUser(@Param("userId") Long userId);


    /** 옛 줄 배치가 한 줄을 고치기 전에 그 줄을 잠그고 다시 읽는다(ADR-20261008 / data-encryption). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Notification n where n.id = :id")
    Optional<Notification> findByIdForUpdate(@Param("id") Long id);


    /** 평문으로 남은 알림의 번호를 번호 순으로 읽는다. 빈 제목과 빈 본문도 대상이다. */
    @Query("select n.id from Notification n where n.contentKeyId is null and n.id > :after order by n.id")
    List<Long> findPlainIds(@Param("after") Long after, Pageable pageable);


    /** 암호문으로 저장된 알림의 번호를 번호 순으로 읽는다. 풀기 배치가 쓴다. */
    @Query("select n.id from Notification n where n.contentKeyId is not null and n.id > :after order by n.id")
    List<Long> findSealedIds(@Param("after") Long after, Pageable pageable);


    @Query("select count(n) from Notification n where n.contentKeyId is null")
    long countPlain();


    @Query("select count(n) from Notification n where n.contentKeyId is not null")
    long countSealed();
}
