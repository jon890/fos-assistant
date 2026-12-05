package com.bifos.assistant.usage.execution.infra;

import java.time.Instant;

/**
 * {@link DelegatedAskRepository} 가 읽는 질문을 올린 실행 하나다. {@code keyId} 가 있으면 {@code text} 는 암호문이다.
 *
 * <p>{@code parentSubtaskId} 는 부모 실행의 하위 작업이다. 부모가 없거나 부모가 다른 하위 작업(또는 하위 작업 밖)이면 그 하위 작업 자신의 실행이고, 같으면
 * 그 하위 작업 안에서 맡긴 실행(손자)이다.
 */
public interface DelegatedAskRow {

    Long getExecutionId();


    Long getUserId();


    Long getConversationId();


    Long getSubtaskId();


    Long getParentSubtaskId();


    Long getAgentId();


    String getText();


    Long getKeyId();


    Instant getAskedAt();


    Instant getAnsweredAt();
}
