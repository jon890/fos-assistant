package com.bifos.assistant.connector.handoff.infra;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** 맡긴 일 카드가 읽는 실행 줄이다. 쓰지 않는다. 칸의 뜻은 {@code backend/docs/data-schema.md} 의 「agent_execution」 이 갖는다. */
public interface TaskExecutionRepository extends Repository<AgentExecution, Long> {

    List<AgentExecution> findAllByIdIn(Collection<Long> ids);


    /** 그 사용자의 그 대화에서 맡겨 만든 실행이다. */
    List<AgentExecution> findByUserIdAndConversationIdAndDelegationKeyIsNotNullOrderByIdAsc(Long userId, Long conversationId);


    /** 그 사용자의 그 대화에서 그 시각 뒤에 시작한 turn 의 루트 실행이다. 시작 순이다. 「다 했어요」 로 이어 간 turn 을 찾는다. */
    List<AgentExecution> findByUserIdAndConversationIdAndParentExecutionIdIsNullAndStartedAtGreaterThanEqualOrderByStartedAtAscIdAsc(
        Long userId, Long conversationId, Instant since);


    /** 그 대화에서 그 시각까지 시작한 마지막 실행이다. 답이 없는 카드의 순서를 정한다. */
    Optional<AgentExecution> findFirstByConversationIdAndStartedAtLessThanEqualOrderByIdDesc(Long conversationId, Instant until);


    /** 그 사용자가 {@code [since, until)} 에 시작한 실행의 대화 번호다. 완료한 일이 카드를 계산할 대화를 고른다. 색인 {@code ix_execution_user_started} 를 탄다. */
    @Query("select distinct e.conversationId from AgentExecution e where e.userId = :userId and e.startedAt >= :since"
        + " and e.startedAt < :until and e.conversationId is not null")
    List<Long> findConversationIdsStartedBetween(@Param("userId") Long userId, @Param("since") Instant since,
        @Param("until") Instant until);


    /** 카드의 기준 실행 줄을 쓰기 잠금으로 읽는다. 쓰지 않고 잠그기만 한다. 같은 카드의 그만두기 둘이 여기서 줄을 선다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from AgentExecution e where e.id = :id")
    Optional<AgentExecution> lockById(@Param("id") Long id);
}
