package com.bifos.assistant.usage.execution.infra.projection;

import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;

/** 작업 지식을 읽은 참조와 읽은 실행의 상태다. */
public record TaskKnowledgeReadRow(String ref, ExecutionStatus status) {
}
