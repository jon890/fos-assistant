package com.bifos.assistant.proactive.seed.infra.repository;

import com.bifos.assistant.proactive.seed.domain.entity.KnowledgeSeed;
import com.bifos.assistant.proactive.seed.domain.type.KnowledgeSeedState;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 처음 채우기 줄을 읽고 바꾼다. 상태는 지금 상태가 기대한 값일 때만 바꾼다(rule-68). 바꾸는 쿼리는 부르는 쪽의 트랜잭션 안에서 부른다. */
public interface KnowledgeSeedRepository extends JpaRepository<KnowledgeSeed, Long> {

    /** 그 상태의 줄을 사용자 번호 순으로 읽는다. */
    List<KnowledgeSeed> findByStateOrderByUserIdAsc(KnowledgeSeedState state, Pageable page);


    /** 기다리는 줄을 도는 줄로 바꾸고 연 살펴보기를 적는다. 다른 차례가 먼저 바꿨으면 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update KnowledgeSeed s set s.state = :running, s.proactiveCheckId = :checkId, s.updatedAt = :now
        where s.userId = :userId and s.state = :pending""")
    int markRunning(
        @Param("userId") Long userId,
        @Param("checkId") Long checkId,
        @Param("now") Instant now,
        @Param("pending") KnowledgeSeedState pending,
        @Param("running") KnowledgeSeedState running);


    /** 기다리는 줄을 도는 줄로 바꾼다. */
    default int markRunning(Long userId, Long checkId, Instant now) {
        return markRunning(userId, checkId, now, KnowledgeSeedState.PENDING, KnowledgeSeedState.RUNNING);
    }


    /** 그 상태의 줄을 다른 상태로 바꾼다. 다른 차례가 먼저 바꿨으면 0 이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update KnowledgeSeed s set s.state = :to, s.updatedAt = :now
        where s.userId = :userId and s.state = :from""")
    int move(
        @Param("userId") Long userId,
        @Param("from") KnowledgeSeedState from,
        @Param("to") KnowledgeSeedState to,
        @Param("now") Instant now);


    /**
     * 시도 하나를 센다. 지금 상태가 {@code from} 인 줄의 시도 수를 올리고, 상한에 닿았으면 {@code last}, 아니면 {@code retry} 로 둔다. 다른 차례가 먼저
     * 바꿨으면 0 이다. MySQL 은 SET 의 대입을 왼쪽부터 평가해 앞에서 올린 값을 뒤가 읽으므로, 상태를 시도 수보다 먼저 정한다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update KnowledgeSeed s set s.state = case when s.attempts + 1 >= :maxAttempts then :last else :retry end,
            s.attempts = s.attempts + 1,
            s.updatedAt = :now
        where s.userId = :userId and s.state = :from""")
    int countAttempt(
        @Param("userId") Long userId,
        @Param("maxAttempts") int maxAttempts,
        @Param("now") Instant now,
        @Param("from") KnowledgeSeedState from,
        @Param("retry") KnowledgeSeedState retry,
        @Param("last") KnowledgeSeedState last);


    /** 도는 줄의 시도가 실패했다. 상한에 닿았으면 {@code FAILED}, 아니면 {@code PENDING} 이다. */
    default int failAttempt(Long userId, int maxAttempts, Instant now) {
        return countAttempt(userId, maxAttempts, now, KnowledgeSeedState.RUNNING, KnowledgeSeedState.PENDING, KnowledgeSeedState.FAILED);
    }


    /** 판정 plugin 이 없어 열지 못한 기다리는 줄의 시도를 센다. 상한에 닿았으면 {@code SKIPPED}, 아니면 {@code PENDING} 그대로다. */
    default int deferUnguarded(Long userId, int maxAttempts, Instant now) {
        return countAttempt(userId, maxAttempts, now, KnowledgeSeedState.PENDING, KnowledgeSeedState.PENDING, KnowledgeSeedState.SKIPPED);
    }
}
