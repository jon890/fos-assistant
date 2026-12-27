package com.bifos.assistant.usage.execution.infra.repository;

import com.bifos.assistant.usage.execution.domain.LoginJudgeMark;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 로그인 판단 실행의 표시({@code login_judge})와 지우기를 마친 때({@code judge_purged_at})를 다룬다. 실행 엔티티에 칸을 두지 않아 실행 줄 저장이 이
 * 값을 덮지 않는다({@link LoginJudgeMark}). 뜻은 {@code backend/docs/data-schema.md} 의 「agent_execution」 이 갖는다. 실행 저장소가 길어 따로 둔다.
 */
public interface LoginJudgeExecutionRepository extends Repository<LoginJudgeMark, Long> {

    /** 판단 실행으로 적는다. 트랜잭션은 부르는 쪽이 연다. */
    @Modifying
    @Query(value = "update agent_execution set login_judge = true where id = :id", nativeQuery = true)
    int markJudge(@Param("id") Long id);


    /** 판단 실행의 Hermes 기록을 지운 때를 적는다. 트랜잭션은 부르는 쪽이 연다. */
    @Modifying
    @Query(value = "update agent_execution set judge_purged_at = :at where id = :id and login_judge = true", nativeQuery = true)
    int markPurged(@Param("id") Long id, @Param("at") Instant at);


    /** 그 실행들 가운데 판단 실행의 번호다. 빈 목록으로 부르지 않는다. */
    @Query(value = "select id from agent_execution where id in (:ids) and login_judge = true", nativeQuery = true)
    List<Long> findJudgeIds(@Param("ids") Collection<Long> ids);


    /** session 이 고유한 판단 실행의 번호를 읽는다. 늦게 온 도구 기록도 같은 실행으로 해석한다. */
    @Query(value = """
        select id from agent_execution
        where hermes_session_id in (:rootSessionId, :sessionId) and profile_name = :profileName and login_judge = true
        """, nativeQuery = true)
    List<Long> findJudgeSessionIds(@Param("profileName") String profileName, @Param("rootSessionId") String rootSessionId,
        @Param("sessionId") String sessionId);


    /** 그 profile 에서 두 session 가운데 하나라도 판단 실행의 session 인가. 실행 줄의 상태는 보지 않는다. */
    @Query(value = """
        select count(*) from agent_execution
        where hermes_session_id in (:rootSessionId, :sessionId) and profile_name = :profileName and login_judge = true
        """, nativeQuery = true)
    long countJudgeSessions(
        @Param("profileName") String profileName, @Param("rootSessionId") String rootSessionId, @Param("sessionId") String sessionId);


    /** 어느 profile 이든 두 session 가운데 하나라도 판단 실행의 session 인가. profile 을 모를 때 쓴다. */
    @Query(value = """
        select count(*) from agent_execution
        where hermes_session_id in (:rootSessionId, :sessionId) and login_judge = true
        """, nativeQuery = true)
    long countJudgeSessionsInAnyProfile(@Param("rootSessionId") String rootSessionId, @Param("sessionId") String sessionId);


    /**
     * {@code before} 전에 끝났는데 Hermes 기록을 아직 지우지 못한 판단 실행이다. 오래된 차례로 {@code limit} 줄까지다. 막 멈춘 실행은 Hermes 가 아직
     * 기록을 쓸 수 있어 끝난 때로 제외한다.
     */
    @Query(value = """
        select id from agent_execution
        where login_judge = true and judge_purged_at is null and status <> 'RUNNING' and finished_at < :before
        order by id limit :limit
        """, nativeQuery = true)
    List<Long> findUnpurged(@Param("before") Instant before, @Param("limit") int limit);
}
