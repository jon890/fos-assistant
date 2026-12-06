package com.bifos.assistant.agent.infra;

import com.bifos.assistant.agent.domain.Agent;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface AgentRepository extends JpaRepository<Agent, Long> {
    Optional<Agent> findByCode(String code);


    List<Agent> findByEnabledTrueOrderByCodeAsc();


    List<Agent> findByDeletedAtIsNullOrderByCodeAsc();


    /**
     * 에이전트 한 줄을 쓰기 잠금으로 읽는다.
     *
     * <p>그 에이전트에 딸린 줄을 지우고 다시 넣는 쓰기를 한 번에 하나씩 돌리려고 쓴다. 트랜잭션이 끝날 때까지
     * 같은 에이전트를 잠그려는 다른 요청은 잠금이 풀릴 때까지 기다린다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Agent a where a.id = :id")
    Optional<Agent> findByIdForUpdate(@Param("id") Long id);


    /**
     * 번호로 에이전트의 id 만 읽는다. 행을 영속성 문맥에 올리지 않는다.
     *
     * <p>{@link #findByIdForUpdate} 로 잠금을 기다려 처음 읽어야 할 때 쓴다. 엔티티를 먼저 읽어 두면 잠금을 기다린 뒤에도
     * 그 앞에 읽은 값이 남아 다른 요청이 커밋한 값을 보지 못한다.
     */
    @Query("select a.id from Agent a where a.code = :code")
    Optional<Long> findIdByCode(@Param("code") String code);


    /**
     * 도구와 기본 모델 변경, 관리자의 에이전트 수정은 경합하면 {@code AGENT_BUSY} 로 곧바로 거절해 오래 기다리지 않는다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "0"))
    @Query("select a from Agent a where a.code = :code")
    Optional<Agent> findByCodeForUpdate(@Param("code") String code);


    /**
     * 그 profile 을 이미 가리키는 에이전트가 있는가.
     *
     * <p>사람을 더할 때 profile 이름이 비는지 보는 자리가 둘이고 이것이 그 하나다. 두 사람이 같은
     * profile 을 쓰면 격리가 깨진다.
     */
    boolean existsByHermesProfile(String hermesProfile);


    /** 그 profile 을 가리키는 지우지 않은 에이전트다. profile 은 에이전트마다 유일하다. */
    Optional<Agent> findByHermesProfileAndDeletedAtIsNull(String hermesProfile);


    /**
     * 그 사용자가 주인인 지우지 않은 에이전트 수다. 사용자당 상한을 이 수로 센다.
     */
    long countByOwnerUserIdAndDeletedAtIsNull(Long ownerUserId);


    /** 그 사용자가 주인인 지우지 않은 에이전트다. 잠그지 않는다. 개인 구독 토큰 반영이 쓴다. */
    List<Agent> findByOwnerUserIdAndDeletedAtIsNullOrderByIdAsc(Long ownerUserId);


    /**
     * cutoff 이전에 지운 에이전트의 번호를 먼저 지운 것부터 읽는다(ADR-20261009 / agent-purge).
     *
     * <p>{@code skipped} 는 기다리는 간격 안의 번호다. 비면 질의가 깨지므로 부르는 쪽이 없는 번호 하나를 넘긴다.
     */
    @Query("""
        select a.id from Agent a
         where a.deletedAt is not null and a.deletedAt <= :cutoff and a.id not in :skipped
         order by a.deletedAt asc, a.id asc
        """)
    List<Long> findPurgeCandidates(
        @Param("cutoff") Instant cutoff, @Param("skipped") Collection<Long> skipped, Pageable page);


    /**
     * 정리 기한이 지난 지운 에이전트의 행을 지운다(ADR-20261009 / agent-purge). 지운 행 수를 돌려준다.
     *
     * <p>{@code AgentPurgeWriter} 가 행을 잠그고 딸린 줄을 모두 지우거나 비운 뒤에만 부른다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Agent a where a.id = :id")
    int deletePurged(@Param("id") Long id);


    /**
     * 그 사용자가 주인인 지우지 않은 에이전트를 번호 순으로 잠가 읽는다(ADR-20261101 / user-purge).
     *
     * <p>사용자 정리가 그룹 공개 에이전트를 넘기고 비공개 에이전트를 지운 것으로 적을 때 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Agent a where a.ownerUserId = :ownerUserId and a.deletedAt is null order by a.id asc")
    List<Agent> findOwnedForUpdate(@Param("ownerUserId") Long ownerUserId);


    /**
     * 기다리는 기본 도구를 적거나 비운다(ADR-20261119 / image-gen-defaults). 엔티티 저장은 이 칸을 쓰지 않는다.
     *
     * @param names 쉼표로 이은 도구 이름. 비우려면 null
     * @return 바꾼 줄 수
     */
    @Modifying
    @Query(value = "update agent set pending_default_toolsets = :names where id = :id", nativeQuery = true)
    int writePendingDefaultToolsets(@Param("id") Long id, @Param("names") String names);


    /** 기다리는 기본 도구가 있는 지우지 않은 에이전트 가운데 {@code afterId} 보다 큰 번호를 번호 순으로 읽는다. */
    @Query(
        value = "select id from agent where pending_default_toolsets is not null and deleted_at is null and id > :afterId"
            + " order by id",
        nativeQuery = true)
    List<Long> findIdsWithPendingDefaultToolsets(@Param("afterId") long afterId, Pageable pageable);


    /** local 셸 점검을 끝낸 에이전트의 표시를 지운다(ADR-20261120 / no-local-shell). */
    @Modifying
    @Query(value = "update agent set sandbox_check_pending = false where id = :id", nativeQuery = true)
    int clearSandboxCheckPending(@Param("id") Long id);


    /** 지우지 않은 에이전트 가운데 {@code afterId} 보다 큰 번호를 번호 순으로 읽는다. 기동 때 실행 공간 도구를 다시 저장하는 작업이 쓴다. */
    @Query(value = "select id from agent where deleted_at is null and id > :afterId order by id", nativeQuery = true)
    List<Long> findLiveIdsAfter(@Param("afterId") long afterId, Pageable pageable);
}
