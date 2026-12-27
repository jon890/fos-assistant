package com.bifos.assistant.worklog.infra.repository;

import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 작업 기록 저장소다(ADR-20261203 / work-log).
 *
 * <p>{@code JpaRepository} 를 넓히지 않고 쓸 메서드만 연다. 읽기는 키로 찾기와 완료한 일의 결과가 찬 줄 읽기, 실행 번호로 쓰기 줄 세기다. 줄을 바꾸는 길은 넣기, 결과 한 번 채우기, 대화의 원문 지우기, 사용자의 줄 지우기
 * 넷뿐이다. 다른 패키지는 이 저장소를 쓰지 못한다({@code WorkLogPlacementTest}).
 *
 * <p>갱신 질의는 영속성 컨텍스트를 비우지 않는다. 부르는 쪽 트랜잭션이 승인 줄 같은 다른 엔티티를 고치는 중이라, 비우면 그 변경이 분리돼
 * 저장되지 않는다. 작업 기록 엔티티는 바꾸는 메서드가 없어 컨텍스트에 남은 값이 낡아도 쓰는 곳이 없다.
 */
public interface WorkLogRepository extends Repository<WorkLog, Long> {

    /** 새 줄을 넣는다. 엔티티에 값을 바꾸는 메서드가 없어 이미 있는 줄은 바뀌지 않는다. */
    WorkLog saveAndFlush(WorkLog log);


    Optional<WorkLog> findByUserIdAndSourceKey(Long userId, String sourceKey);


    /** 그 사용자의 그 키들의 줄이다. */
    List<WorkLog> findByUserIdAndSourceKeyIn(Long userId, Collection<String> sourceKeys);


    /** 그 실행들이 남긴 그 종류의 줄 수다. */
    long countByExecutionIdInAndKindIn(Collection<Long> executionIds, Collection<WorkLogKind> kinds);


    /** 그 종류의 줄 가운데 {@code occurredFrom} 이후에 일어나 결과가 {@code [resultFrom, resultTo)} 에 찬 줄이다. 결과 시각 순이다. */
    @Query("SELECT w FROM WorkLog w WHERE w.userId = :userId AND w.kind IN :kinds AND w.occurredAt >= :occurredFrom "
        + "AND w.result IS NOT NULL AND w.resultAt >= :resultFrom AND w.resultAt < :resultTo ORDER BY w.resultAt, w.id")
    List<WorkLog> findSettled(@Param("userId") Long userId, @Param("kinds") Collection<WorkLogKind> kinds,
        @Param("occurredFrom") Instant occurredFrom, @Param("resultFrom") Instant resultFrom, @Param("resultTo") Instant resultTo);


    /** 결과가 빈 줄 하나를 채운다. 이미 채운 줄은 그대로 둔다(rule-68). */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE WorkLog w SET w.result = :result, w.resultAt = :at WHERE w.id = :id AND w.result IS NULL")
    int settle(@Param("id") Long id, @Param("result") WorkLogResult result, @Param("at") Instant at);


    /** 같은 사용자와 키의 빈 결과를 채운다. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE WorkLog w SET w.result = :result, w.resultAt = :at "
        + "WHERE w.userId = :userId AND w.sourceKey = :sourceKey AND w.result IS NULL")
    int settleBySource(@Param("userId") Long userId, @Param("sourceKey") String sourceKey, @Param("result") WorkLogResult result,
        @Param("at") Instant at);


    /**
     * 끝난 실행에서 결과를 실행 기록 hook 으로 받는 줄 가운데 빈 것을 채운다. 키가 {@code prefix} 로 시작하는 줄만 본다. 승인 카드와 화면 조작처럼
     * Control Plane 이 스스로 결과를 채우는 줄은 실행이 끝난 뒤에도 실행 중일 수 있어 건드리지 않는다.
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE WorkLog w SET w.result = :result, w.resultAt = :at "
        + "WHERE w.executionId = :executionId AND w.sourceKey LIKE CONCAT(:prefix, '%') AND w.result IS NULL")
    int settleExecution(@Param("executionId") Long executionId, @Param("prefix") String prefix, @Param("result") WorkLogResult result,
        @Param("at") Instant at);


    /** 지운 대화에서 생긴 줄의 원문만 지운다. 요약과 대상, 결과는 남는다. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE WorkLog w SET w.rawSealed = NULL, w.rawKeyId = NULL, w.rawErasedAt = :at "
        + "WHERE w.conversationPublicId = :conversation AND w.rawErasedAt IS NULL")
    int eraseRaw(@Param("conversation") UUID conversationPublicId, @Param("at") Instant at);


    /** 사용자 정리가 그 사용자의 줄을 지운다. */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM WorkLog w WHERE w.userId = :userId")
    int deleteByUser(@Param("userId") Long userId);
}
