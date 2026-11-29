package com.bifos.assistant.connector.handoff.infra;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.repository.Repository;

/** 맡긴 일 카드가 읽는 실행 줄이다. 읽기만 한다. 칸의 뜻은 {@code backend/docs/data-schema.md} 의 「agent_execution」 이 갖는다. */
public interface TaskExecutionRepository extends Repository<AgentExecution, Long> {

    List<AgentExecution> findAllByIdIn(Collection<Long> ids);


    /** 그 사용자의 그 대화에서 맡겨 만든 실행이다. */
    List<AgentExecution> findByUserIdAndConversationIdAndDelegationKeyIsNotNullOrderByIdAsc(Long userId, Long conversationId);


    /** 그 사용자의 그 대화에서 그 시각 뒤에 시작한 turn 의 루트 실행이다. 시작 순이다. 「다 했어요」 로 이어 간 turn 을 찾는다. */
    List<AgentExecution> findByUserIdAndConversationIdAndParentExecutionIdIsNullAndStartedAtGreaterThanEqualOrderByStartedAtAscIdAsc(
        Long userId, Long conversationId, Instant since);
}
