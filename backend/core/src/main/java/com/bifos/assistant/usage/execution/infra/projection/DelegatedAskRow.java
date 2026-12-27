package com.bifos.assistant.usage.execution.infra.projection;

import com.bifos.assistant.usage.execution.infra.repository.DelegatedAskRepository;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.time.Instant;

/**
 * {@link DelegatedAskRepository} 가 읽는 질문을 올린 실행 하나다. {@code keyId} 가 있으면 {@code text} 는 암호문이다.
 *
 * <p>{@code parentSubtaskId} 는 부모 실행의 하위 작업이다. 부모가 없거나 부모가 다른 하위 작업(또는 하위 작업 밖)이면 그 하위 작업 자신의 실행이고, 같으면
 * 그 하위 작업 안에서 맡긴 실행(손자)이다.
 */
public interface DelegatedAskRow {

    Long getExecutionId();


    ExecutionStatus getExecutionStatus();


    Long getUserId();


    Long getConversationId();


    Long getSubtaskId();


    Long getParentSubtaskId();


    /** 물은 실행의 부모다. 손자 이어 가기가 이 실행을 부모로 둔다. */
    Long getParentExecutionId();


    Long getAgentId();


    /** 물은 실행의 session 이다. 손자 이어 가기가 이 session 으로 답을 보낸다. */
    String getHermesSessionId();


    /** 질문을 올린 실행이 끝나며 반환한 session 이다. 옛 기록은 비어 있다. */
    String getRuntimeSessionId();


    String getText();


    Long getKeyId();


    Instant getAskedAt();


    Instant getNotifiedAt();


    Instant getAnsweredAt();
}
