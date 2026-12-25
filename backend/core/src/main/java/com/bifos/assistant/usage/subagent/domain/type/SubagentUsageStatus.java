package com.bifos.assistant.usage.subagent.domain.type;

/** native 자식의 사용량을 조회하는 작업의 상태다. 상수 이름이 {@code subagent_usage_job.status} 에 저장된다. */
public enum SubagentUsageStatus {
    /** 자식이 끝나기를 기다리며 다시 조회한다. */
    WAITING,
    /** 사용량을 적었다. */
    DONE,
    /** 더 조회하지 않는다. */
    EXPIRED
}
