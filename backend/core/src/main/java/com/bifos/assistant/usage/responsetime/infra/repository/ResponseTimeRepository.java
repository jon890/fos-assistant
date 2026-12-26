package com.bifos.assistant.usage.responsetime.infra.repository;

import com.bifos.assistant.usage.responsetime.domain.ResponseTimeRecord;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 실행 줄의 응답 시간 칸을 쓰는 조건부 UPDATE 다. 칸마다 비어 있을 때만 한 번 적는다.
 *
 * <p>실행 엔티티 저장이 이 칸을 덮지 않게 엔티티에 두지 않고({@link ResponseTimeRecord}) 여기 native SQL 로만 쓴다. 트랜잭션은 부르는 쪽이 연다.
 */
public interface ResponseTimeRepository extends Repository<ResponseTimeRecord, Long> {

    /** 관리자 실행 상세가 실행 하나의 응답 시간 칸을 읽는다. */
    Optional<ResponseTimeRecord> findById(Long id);


    /** 측정을 연다. 평가 전용 사용자면 {@code EVAL}, 아니면 {@code CHAT} 이다. 이미 열렸으면 0 이다. */
    @Modifying
    @Query(
        value = """
                update agent_execution
                   set response_scope = case when exists (
                           select 1 from app_user u where u.id = agent_execution.user_id and u.evaluation = true)
                       then 'EVAL' else 'CHAT' end,
                       response_time_version = :version,
                       response_started_at = :startedAt
                 where id = :id and response_scope is null
                """,
        nativeQuery = true)
    int open(@Param("id") Long id, @Param("version") int version, @Param("startedAt") Instant startedAt);


    /** 평가 전용 사용자의 실행일 때만 측정을 연다. 예약 turn 처럼 사람의 실행은 재지 않는 경로가 쓴다. */
    @Modifying
    @Query(
        value = """
                update agent_execution
                   set response_scope = 'EVAL', response_time_version = :version, response_started_at = :startedAt
                 where id = :id and response_scope is null
                   and exists (select 1 from app_user u where u.id = agent_execution.user_id and u.evaluation = true)
                """,
        nativeQuery = true)
    int openEvaluation(@Param("id") Long id, @Param("version") int version, @Param("startedAt") Instant startedAt);


    @Modifying
    @Query(
        value = """
                update agent_execution set response_first_display_at = :at
                 where id = :id and response_scope is not null and response_first_display_at is null
                """,
        nativeQuery = true)
    int markFirstDisplay(@Param("id") Long id, @Param("at") Instant at);


    @Modifying
    @Query(
        value = """
                update agent_execution set response_first_answer_at = :at
                 where id = :id and response_scope is not null and response_first_answer_at is null
                """,
        nativeQuery = true)
    int markFirstAnswer(@Param("id") Long id, @Param("at") Instant at);


    @Modifying
    @Query(
        value = """
                update agent_execution set response_answered_at = :at
                 where id = :id and response_scope is not null and response_answered_at is null
                """,
        nativeQuery = true)
    int markAnswered(@Param("id") Long id, @Param("at") Instant at);


    @Modifying
    @Query(
        value = """
                update agent_execution set response_prep_json = :json
                 where id = :id and response_scope is not null and response_prep_json is null
                """,
        nativeQuery = true)
    int recordPrep(@Param("id") Long id, @Param("json") String json);


    /** 그 실행을 맡긴 부모 실행의 번호다. 맡긴 일 카드의 첫 공개를 부모의 첫 표시로 적을 때 쓴다. */
    @Query(value = "select parent_execution_id from agent_execution where id = :id", nativeQuery = true)
    Optional<Long> findParentId(@Param("id") Long id);
}
