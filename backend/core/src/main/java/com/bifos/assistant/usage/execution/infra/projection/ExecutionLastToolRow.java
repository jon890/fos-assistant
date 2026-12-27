package com.bifos.assistant.usage.execution.infra.projection;

import com.bifos.assistant.usage.execution.infra.repository.ExecutionProgressRepository;
/** {@link ExecutionProgressRepository#findLastTools} 가 읽는 실행 하나의 마지막 도구 이름이다. */
public interface ExecutionLastToolRow {

    Long getExecutionId();


    String getToolName();
}
