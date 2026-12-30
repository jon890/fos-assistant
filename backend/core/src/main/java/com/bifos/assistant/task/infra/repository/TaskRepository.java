package com.bifos.assistant.task.infra.repository;

import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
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

public interface TaskRepository extends JpaRepository<Task, Long>, TaskWrites<Task> {

    /** 작업의 주인이다. 작업 줄보다 사용자 줄을 먼저 잠그려고 작업을 읽지 않고 번호만 얻는다. 주인은 바뀌지 않는다. */
    @Query("select t.ownerUserId from Task t where t.id = :id")
    Optional<Long> findOwnerUserIdById(@Param("id") Long id);


    /** 발화할 작업 번호를 예정 시각 순으로 읽는다. 실제 발화 전에는 작업을 잠그고 다시 읽는다. */
    @Query("select t.id from Task t where t.state = :state and t.nextFireAt <= :now order by t.nextFireAt, t.id")
    List<Long> findDueIds(@Param("now") Instant now, @Param("state") TaskState state);


    /** 그 사용자의 해당 종류 작업 가운데 그 상태가 아닌 것의 수다. */
    long countByOwnerUserIdAndKindAndStateNot(Long ownerUserId, TaskKind kind, TaskState state);


    /** 그 사용자의 그 종류들 가운데 그 상태가 아닌 것의 수다. */
    long countByOwnerUserIdAndKindInAndStateNot(Long ownerUserId, Collection<TaskKind> kinds, TaskState state);


    /** 하루 횟수를 셀 그 사용자의 켜진 되풀이 작업이다. */
    List<Task> findByOwnerUserIdAndTypeAndStateAndKindNot(Long ownerUserId, TriggerType type, TaskState state, TaskKind excluded);


    /** 그 사용자의 작업 한 줄이다. 남의 줄은 없는 줄과 같다. */
    Optional<Task> findByPublicIdAndOwnerUserIdAndKind(UUID publicId, Long ownerUserId, TaskKind kind);


    /** 그 사용자의 그 종류들 가운데 작업 한 줄이다. */
    Optional<Task> findByPublicIdAndOwnerUserIdAndKindIn(UUID publicId, Long ownerUserId, Collection<TaskKind> kinds);


    /** 상태를 바꾸기 전에 작업 줄을 잠그고 다시 읽는다. 잠그는 순서는 {@code task_run}, {@code app_user}, {@code task} 다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.id = :id")
    Optional<Task> findByIdForUpdate(@Param("id") Long id);


    /** 상태를 바꾸기 전에 주인의 작업 줄을 잠그고 다시 읽는다. 잠그는 순서는 {@code task_run}, {@code app_user}, {@code task} 다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.publicId = :publicId and t.ownerUserId = :ownerUserId and t.kind in :kinds")
    Optional<Task> findByPublicIdAndOwnerUserIdAndKindInForUpdate(
        @Param("publicId") UUID publicId, @Param("ownerUserId") Long ownerUserId, @Param("kinds") Collection<TaskKind> kinds);


    /** 평문으로 남은 작업의 번호를 번호 순으로 읽는다(ADR-20261008 / data-encryption). */
    @Query("select t.id from Task t where t.titleKeyId is null and length(t.storedTitle) > 0 and t.id > :after order by t.id")
    List<Long> findPlainIds(@Param("after") Long after, Pageable pageable);


    /** 암호문으로 저장된 작업의 번호를 번호 순으로 읽는다. 풀기 배치가 쓴다. */
    @Query("select t.id from Task t where t.titleKeyId is not null and t.id > :after order by t.id")
    List<Long> findSealedIds(@Param("after") Long after, Pageable pageable);


    @Query("select count(t) from Task t where t.titleKeyId is null and length(t.storedTitle) > 0")
    long countPlain();


    @Query("select count(t) from Task t where t.titleKeyId is not null")
    long countSealed();


    /** 그 사용자의 작업 가운데 그 상태가 아닌 것을 만든 순서의 역순으로 읽는다. */
    List<Task> findByOwnerUserIdAndKindAndStateNotOrderByIdDesc(Long ownerUserId, TaskKind kind, TaskState state);


    /** 그 사용자의 그 종류들 가운데 그 상태가 아닌 것을 만든 순서의 역순으로 읽는다. */
    List<Task> findByOwnerUserIdAndKindInAndStateNotOrderByIdDesc(Long ownerUserId, Collection<TaskKind> kinds, TaskState state);


    Optional<Task> findByOwnerUserIdAndAgentIdAndKind(Long ownerUserId, Long agentId, TaskKind kind);


    /** 위와 같은 한 줄이 있는지만 본다. */
    boolean existsByOwnerUserIdAndAgentIdAndKind(Long ownerUserId, Long agentId, TaskKind kind);


    /** 그 사용자의 그 종류 작업 하나다. 사용자마다 하나뿐인 아침 브리핑을 읽는다. */
    Optional<Task> findFirstByOwnerUserIdAndKind(Long ownerUserId, TaskKind kind);


    /** 그 사용자의 그 종류 작업 가운데 결과를 쌓을 대화가 그 대화인 줄이다. 보관한 줄도 든다. */
    List<Task> findByOwnerUserIdAndKindAndConversationId(Long ownerUserId, TaskKind kind, Long conversationId);


    /**
     * 사용자의 아침 브리핑 줄을 잠그고 다시 읽는다. 시각 바꾸기와 발화가 작업 줄 잠금으로 순서를 정한다. 줄을 만들 트랜잭션은 줄이 있는 것을
     * 본 뒤에만 부른다. 없는 줄로 부르면 MySQL 이 빈 자리를 잠가 다른 사용자의 저장과 교착한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.ownerUserId = :ownerUserId and t.kind = :kind")
    Optional<Task> findByOwnerUserIdAndKindForUpdate(@Param("ownerUserId") Long ownerUserId, @Param("kind") TaskKind kind);


    /** 품질 평가의 작업으로 표시한다. 엔티티 저장이 이 칸을 덮지 않으므로 이 쿼리로만 바꾼다. */
    @Modifying(flushAutomatically = true)
    @Query("update Task t set t.evaluation = true where t.id = :id")
    int markEvaluation(@Param("id") Long id);


    /** 아침 브리핑의 서비스 지침이나 보통 작업의 쓸 곳을 둔 칸만 적는다. 엔티티 저장이 이 칸을 덮지 않는다. 부르는 쪽이 그 줄을 잠갔거나 방금 만들었다. */
    @Modifying(flushAutomatically = true)
    @Query("update Task t set t.briefingItems = :items, t.briefingItemsKeyId = :keyId where t.id = :id")
    int writeBriefingItems(@Param("id") Long id, @Param("items") String items, @Param("keyId") Long keyId);


    /** 그 종류 작업을 가진 사용자 번호다. 기동 때 아침 브리핑이 없는 사용자를 찾는다. */
    @Query("select t.ownerUserId from Task t where t.kind = :kind")
    List<Long> findOwnerIdsByKind(@Param("kind") TaskKind kind);


    /**
     * 사용자와 에이전트의 그 종류 작업 한 줄을 잠그고 읽는다. {@link #existsByOwnerUserIdAndAgentIdAndKind} 로 줄이 있는 것을 본 뒤에만
     * 부른다. 없는 줄로 부르면 MySQL 이 빈 자리를 잠가 다른 사용자의 저장과 교착한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.ownerUserId = :ownerUserId and t.agentId = :agentId and t.kind = :kind")
    Optional<Task> findByOwnerUserIdAndAgentIdAndKindForUpdate(
        @Param("ownerUserId") Long ownerUserId, @Param("agentId") Long agentId, @Param("kind") TaskKind kind);


    /**
     * {@code SINGLE} 작업이 결과를 쌓을 대화와 고친 시각만 적는다. 잠그지 않고 읽은 엔티티를 저장하면 그 사이에 사용자가 커밋한 멈춤과
     * 수정을 읽은 때의 값으로 되돌린다. {@code at} 은 부르는 쪽이 마이크로초로 자른다.
     */
    @Modifying
    @Query("update Task t set t.conversationId = :conversationId, t.updatedAt = :at where t.id = :id")
    int useConversation(@Param("id") Long id, @Param("conversationId") Long conversationId, @Param("at") Instant at);


    /**
     * 그 사용자의 해당 종류 작업을 모두 쓰기 잠금으로 읽는다. 같은 사용자의 매일 루프 시도가 하루 상한을 함께 넘지 않게 한다. 잠그는
     * 순서는 번호 순이다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.ownerUserId = :ownerUserId and t.kind = :kind order by t.id")
    List<Task> findByOwnerUserIdAndKindOrderByIdAscForUpdate(
        @Param("ownerUserId") Long ownerUserId, @Param("kind") TaskKind kind);


    /** 그 사용자가 그 플러그인 선언으로 만든 작업 한 줄이다. 지운 줄도 읽는다. */
    @Query("select t from Task t where t.ownerUserId = :ownerUserId and t.connectorOrigin.connectorId = :connectorId"
        + " and t.connectorOrigin.taskKey = :taskKey")
    Optional<Task> findByConnectorTask(
        @Param("ownerUserId") Long ownerUserId, @Param("connectorId") String connectorId, @Param("taskKey") String taskKey);


    /** 위와 같은 한 줄이 있는지만 본다. 엔티티를 읽어 두지 않아, 뒤이어 잠그고 읽을 때 옛 값이 남지 않는다. */
    @Query("select count(t) > 0 from Task t where t.ownerUserId = :ownerUserId and t.connectorOrigin.connectorId = :connectorId"
        + " and t.connectorOrigin.taskKey = :taskKey")
    boolean existsByConnectorTask(
        @Param("ownerUserId") Long ownerUserId, @Param("connectorId") String connectorId, @Param("taskKey") String taskKey);


    /**
     * 위와 같은 한 줄을 잠그고 읽는다. 다시 연결이 켜기 전에 사람의 지움과 고침이 먼저 커밋되면 그 값을 본다(rule-68).
     *
     * <p>{@link #existsByConnectorTask} 로 줄이 있는 것을 본 뒤에만 부른다. 없는 줄로 부르면 MySQL 이 빈 자리를 잠가 다른 사용자의 저장과
     * 교착한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.ownerUserId = :ownerUserId and t.connectorOrigin.connectorId = :connectorId"
        + " and t.connectorOrigin.taskKey = :taskKey")
    Optional<Task> findByConnectorTaskForUpdate(
        @Param("ownerUserId") Long ownerUserId, @Param("connectorId") String connectorId, @Param("taskKey") String taskKey);


    /** 그 사용자가 그 플러그인 선언으로 만든 작업을 번호 순으로 잠그고 읽는다. 연결 해제가 멈춘다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Task t where t.ownerUserId = :ownerUserId and t.connectorOrigin.connectorId = :connectorId order by t.id")
    List<Task> findByConnectorForUpdate(@Param("ownerUserId") Long ownerUserId, @Param("connectorId") String connectorId);


    /** 사용자 정리 때 그 사용자의 예약 작업을 모두 지운다. 실행 이력을 먼저 지운 뒤 부른다. 지운 행 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Task t where t.ownerUserId = :userId")
    int deleteAllOfOwner(@Param("userId") Long userId);
}
