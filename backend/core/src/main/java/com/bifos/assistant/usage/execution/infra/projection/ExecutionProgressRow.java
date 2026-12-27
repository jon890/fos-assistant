package com.bifos.assistant.usage.execution.infra.projection;

import com.bifos.assistant.usage.execution.infra.repository.ExecutionProgressRepository;
/** {@link ExecutionProgressRepository#findLines} 가 읽는 실행 하나의 중간 안내다. {@code keyId} 가 있으면 {@code line} 은 암호문이다. */
public interface ExecutionProgressRow {

    Long getExecutionId();


    String getLine();


    Long getKeyId();
}
