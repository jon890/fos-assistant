package com.bifos.assistant.browser.infra.repository;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserBrowserRepository extends JpaRepository<UserBrowser, Long>, UserBrowserLookup {

    /** 그 사람의 첫 자리다. 자리를 나누기 전부터 쓰던 브라우저다. */
    default Optional<UserBrowser> findByUserId(Long userId) {
        return findByUserIdAndSeatNo(userId, UserBrowser.FIRST_SEAT);
    }


    /**
     * 주인이 평가 전용 사용자인 줄 가운데 돌고 있는 수다. 그룹과 상관없이 모두 센다. {@code counted} 는 {@code STARTING} 과 {@code RUNNING}, {@code failed} 는
     * 컨테이너가 남았을 때만 세는 {@code FAILED} 다.
     */
    @Query("""
            select count(b) from UserBrowser b
             where (b.status in :counted or (b.status = :failed and b.browserRef is not null))
               and exists (select u.id from AppUser u where u.id = b.userId and u.evaluation = true)
            """)
    long countRunningOfEvaluation(@Param("counted") Collection<UserBrowserStatus> counted, @Param("failed") UserBrowserStatus failed);


    /** 평가 몫이 아닌 줄 가운데 돌고 있는 수다. 주인 행이 없는 줄도 센다. 인자는 {@link #countRunningOfEvaluation} 과 같다. */
    @Query("""
            select count(b) from UserBrowser b
             where (b.status in :counted or (b.status = :failed and b.browserRef is not null))
               and not exists (select u.id from AppUser u where u.id = b.userId and u.evaluation = true)
            """)
    long countRunningOfFamily(@Param("counted") Collection<UserBrowserStatus> counted, @Param("failed") UserBrowserStatus failed);


    List<UserBrowser> findByUserIdOrderBySeatNoAsc(Long userId);


    Optional<UserBrowser> findByUserIdAndSeatNo(Long userId, int seatNo);


    /** 그 자리의 브라우저다. */
    default Optional<UserBrowser> findSeat(BrowserSeat seat) {
        return findByUserIdAndSeatNo(seat.userId(), seat.no());
    }


    /** 그 자리를 받은 일을 적는다. 아직 브라우저를 만들지 않은 자리면 바꾸는 줄이 없다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update UserBrowser b set b.workKey = :workKey, b.assignedAt = :assignedAt where b.userId = :userId and b.seatNo = :seatNo")
    int assignSeat(@Param("userId") Long userId, @Param("seatNo") int seatNo, @Param("workKey") String workKey, @Param("assignedAt") Instant assignedAt);


    /** 그 일이 앞서 쓰던 다른 자리에서 그 일의 열쇠를 지운다. 한 일이 두 자리에 적히지 않게 새 자리를 적기 전에 부른다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update UserBrowser b set b.workKey = null, b.assignedAt = null where b.userId = :userId and b.workKey = :workKey and b.seatNo <> :seatNo")
    int clearOtherSeats(@Param("userId") Long userId, @Param("seatNo") int seatNo, @Param("workKey") String workKey);


    /** 받은 일이 적힌 자리를 먼저 받은 순서로 돌려준다. 서버가 다시 뜰 때 읽는다. */
    List<UserBrowser> findByWorkKeyIsNotNullOrderByAssignedAtAscIdAsc();


    /** 그 사용자가 평가 전용 사용자인가. 켜기의 몫을 고를 때 읽는다. */
    @Query("select count(u) > 0 from AppUser u where u.id = :userId and u.evaluation = true")
    boolean ownerIsEvaluation(@Param("userId") Long userId);


    /** 자동 중지 후보다. {@code RUNNING} 과 유휴 기준 시각을 넘긴다. */
    List<UserBrowser> findByStatusAndLastActiveAtBefore(UserBrowserStatus status, Instant before);


    List<UserBrowser> findByStatusIn(Collection<UserBrowserStatus> statuses);


    /** 끄다 실패해 컨테이너가 남았을 수 있는 줄이다. 점검이 다시 끈다. */
    List<UserBrowser> findByStatusAndBrowserRefIsNotNull(UserBrowserStatus status);


    /** 관리자 목록과 상태 맞추기가 읽는다. 사용자 하나에 한 줄이라 가족 규모에서는 작다. */
    List<UserBrowser> findAllByOrderByIdAsc();


    /** 같은 브라우저가 켜진 동안 더 나중의 인계 시각만 반영한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update UserBrowser b set b.screenPassedAt = :passedAt
            where b.userId = :userId and b.seatNo = :seatNo and b.status = :running and b.startedAt = :startedAt
              and (b.screenPassedAt is null or b.screenPassedAt < :passedAt)
            """)
    int passScreen(@Param("userId") Long userId, @Param("seatNo") int seatNo, @Param("running") UserBrowserStatus running,
        @Param("startedAt") Instant startedAt, @Param("passedAt") Instant passedAt);


    /**
     * 모든 줄에서 다룰 수 있는 브라우저의 번호를 비운다. 서버 비밀값을 저장하지 못하는 설치에서 Control Plane 이 뜰 때 부른다. 버전은 올리지 않는다.
     *
     * @return 비운 줄 수
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update UserBrowser b set b.controlledRef = null where b.controlledRef is not null")
    int clearControlledRefs();
}
