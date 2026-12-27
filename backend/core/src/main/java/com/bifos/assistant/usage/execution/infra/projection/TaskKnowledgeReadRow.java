package com.bifos.assistant.usage.execution.infra.projection;

import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;

/** 작업 지식을 읽은 참조와 읽은 실행의 상태다. */
public record TaskKnowledgeReadRow(String ref, ExecutionStatus status) {

    /** 다음 답이 이어받은 읽기로 볼 수 있는가. 중지되거나 실패한 실행이 읽은 글은 다음 답이 이어받는지 알 수 없다. */
    public boolean carried() {
        return status != ExecutionStatus.CANCELLED && status != ExecutionStatus.FAILED;
    }
}
