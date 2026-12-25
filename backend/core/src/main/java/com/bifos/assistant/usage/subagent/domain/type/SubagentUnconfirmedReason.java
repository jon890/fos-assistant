package com.bifos.assistant.usage.subagent.domain.type;

/** native 자식의 사용량이나 금액을 확정하지 못한 까닭이다. 상수 이름이 {@code subagent_usage_job.unconfirmed_reason} 에 저장된다. */
public enum SubagentUnconfirmedReason {
    /** 기한까지 자식의 끝을 확인하지 못했다. */
    DEADLINE,
    /** 부모 실행의 에이전트가 없다. */
    AGENT_MISSING,
    /** 에이전트의 profile 이 부모 실행 때와 다르다. */
    PROFILE_CHANGED,
    /** 환산할 가격을 모른다. */
    PRICE_UNKNOWN,
    /** 자식의 provider 를 모른다. */
    PROVIDER_UNKNOWN,
    /** 토큰 수를 모른다. */
    USAGE_UNKNOWN
}
