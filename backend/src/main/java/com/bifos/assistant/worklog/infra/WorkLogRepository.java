package com.bifos.assistant.worklog.infra;

import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 작업 기록 저장소다(ADR-20261203 / work-log).
 *
 * <p>{@code JpaRepository} 를 넓히지 않고 쓸 메서드만 연다. 줄을 바꾸는 길은 넣기, 결과 한 번 채우기, 대화의 원문 지우기, 사용자의 줄 지우기
 * 넷뿐이다. 다른 패키지는 이 저장소를 쓰지 못한다({@code WorkLogPlacementTest}).
 */
public interface WorkLogRepository extends Repository<WorkLog, Long> {

    /** 새 줄을 넣는다. 엔티티에 값을 바꾸는 메서드가 없어 이미 있는 줄은 바뀌지 않는다. */
    WorkLog saveAndFlush(WorkLog log);


    Optional<WorkLog> findByUserIdAndSourceKey(Long userId, String sourceKey);


    /** 결과가 빈 줄 하나를 채운다. 이미 채운 줄은 그대로 둔다(rule-68). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WorkLog w SET w.result = :result, w.resultAt = :at WHERE w.id = :id AND w.result IS NULL")
    int settle(@Param("id") Long id, @Param("result") WorkLogResult result, @Param("at") Instant at);


    /** 같은 키의 빈 결과를 채운다. 실행 기록 hook 이 보낸 도구 호출의 끝이 쓴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WorkLog w SET w.result = :result, w.resultAt = :at WHERE w.sourceKey = :sourceKey AND w.result IS NULL")
    int settleBySource(@Param("sourceKey") String sourceKey, @Param("result") WorkLogResult result, @Param("at") Instant at);


    /** 끝난 실행의 빈 결과를 모두 채운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WorkLog w SET w.result = :result, w.resultAt = :at WHERE w.executionId = :executionId AND w.result IS NULL")
    int settleExecution(@Param("executionId") Long executionId, @Param("result") WorkLogResult result, @Param("at") Instant at);


    /** 지운 대화에서 생긴 줄의 원문만 지운다. 요약과 대상, 결과는 남는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE WorkLog w SET w.rawSealed = NULL, w.rawKeyId = NULL, w.rawErasedAt = :at "
        + "WHERE w.conversationPublicId = :conversation AND w.rawErasedAt IS NULL")
    int eraseRaw(@Param("conversation") UUID conversationPublicId, @Param("at") Instant at);


    /** 사용자 정리가 그 사용자의 줄을 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM WorkLog w WHERE w.userId = :userId")
    int deleteByUser(@Param("userId") Long userId);
}
